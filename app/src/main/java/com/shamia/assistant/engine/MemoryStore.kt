package com.shamia.assistant.engine

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.shamia.assistant.model.MemoryEntry
import org.json.JSONArray
import org.json.JSONObject

/**
 * Tier-2 persistent memory backed by local Android SQLite (`shamia_memory.db`).
 * Supports CRUD, parameterized keyword search, JSON export, and full wipe.
 * Zero extra dependencies; works identically on Android devices and Robolectric JVM tests.
 */
class MemoryStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    companion object {
        const val DB_NAME = "shamia_memory.db"
        private const val DB_VERSION = 1
        private const val TABLE_MEMORIES = "memories"
        private const val COL_ID = "id"
        private const val COL_CATEGORY = "category"
        private const val COL_CONTENT = "content"
        private const val COL_CREATED = "created_at"
        private const val COL_UPDATED = "updated_at"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_MEMORIES (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_CATEGORY TEXT NOT NULL,
                $COL_CONTENT TEXT NOT NULL,
                $COL_CREATED INTEGER NOT NULL,
                $COL_UPDATED INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_memories_category ON $TABLE_MEMORIES($COL_CATEGORY)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Keep user data intact on future schema bumps
    }

    fun addMemory(content: String, category: String = "General"): Long {
        val cleanContent = content.trim()
        if (cleanContent.isEmpty()) return -1L
        val cleanCat = category.trim().ifEmpty { "General" }.take(40)
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put(COL_CATEGORY, cleanCat)
            put(COL_CONTENT, cleanContent.take(2000))
            put(COL_CREATED, now)
            put(COL_UPDATED, now)
        }
        return writableDatabase.insert(TABLE_MEMORIES, null, cv)
    }

    fun updateMemory(id: Long, content: String, category: String = "General"): Boolean {
        val cleanContent = content.trim()
        if (id <= 0L || cleanContent.isEmpty()) return false
        val cleanCat = category.trim().ifEmpty { "General" }.take(40)
        val cv = ContentValues().apply {
            put(COL_CATEGORY, cleanCat)
            put(COL_CONTENT, cleanContent.take(2000))
            put(COL_UPDATED, System.currentTimeMillis())
        }
        val rows = writableDatabase.update(
            TABLE_MEMORIES,
            cv,
            "$COL_ID = ?",
            arrayOf(id.toString())
        )
        return rows > 0
    }

    fun deleteMemory(id: Long): Boolean {
        if (id <= 0L) return false
        val rows = writableDatabase.delete(
            TABLE_MEMORIES,
            "$COL_ID = ?",
            arrayOf(id.toString())
        )
        return rows > 0
    }

    fun listMemories(limit: Int = 200): List<MemoryEntry> {
        val out = mutableListOf<MemoryEntry>()
        val safeLimit = limit.coerceIn(1, 500)
        readableDatabase.query(
            TABLE_MEMORIES,
            arrayOf(COL_ID, COL_CATEGORY, COL_CONTENT, COL_CREATED, COL_UPDATED),
            null,
            null,
            null,
            null,
            "$COL_UPDATED DESC",
            safeLimit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                out.add(
                    MemoryEntry(
                        id = cursor.getLong(0),
                        category = cursor.getString(1),
                        content = cursor.getString(2),
                        createdAtMs = cursor.getLong(3),
                        updatedAtMs = cursor.getLong(4)
                    )
                )
            }
        }
        return out
    }

    fun searchMemories(keyword: String, limit: Int = 50): List<MemoryEntry> {
        val query = keyword.trim()
        if (query.isEmpty()) return listMemories(limit)
        val escaped = query
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        val likeArg = "%$escaped%"
        val out = mutableListOf<MemoryEntry>()
        readableDatabase.query(
            TABLE_MEMORIES,
            arrayOf(COL_ID, COL_CATEGORY, COL_CONTENT, COL_CREATED, COL_UPDATED),
            "$COL_CONTENT LIKE ? ESCAPE '\\' OR $COL_CATEGORY LIKE ? ESCAPE '\\'",
            arrayOf(likeArg, likeArg),
            null,
            null,
            "$COL_UPDATED DESC",
            limit.coerceIn(1, 200).toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                out.add(
                    MemoryEntry(
                        id = cursor.getLong(0),
                        category = cursor.getString(1),
                        content = cursor.getString(2),
                        createdAtMs = cursor.getLong(3),
                        updatedAtMs = cursor.getLong(4)
                    )
                )
            }
        }
        return out
    }

    fun exportAsJson(): String {
        val arr = JSONArray()
        listMemories(limit = 500).forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("category", m.category)
                    .put("content", m.content)
                    .put("createdAtMs", m.createdAtMs)
                    .put("updatedAtMs", m.updatedAtMs)
            )
        }
        return arr.toString(2)
    }

    fun clearAll() {
        writableDatabase.delete(TABLE_MEMORIES, null, null)
    }
}
