package com.shamia.assistant

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.shamia.assistant.engine.MemoryStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MemoryStoreTest {

    private lateinit var store: MemoryStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        store = MemoryStore(context)
        store.clearAll()
    }

    @After
    fun tearDown() {
        store.clearAll()
        store.close()
    }

    @Test
    fun crudSearchExportAndClearAllWorkProperly() {
        val id1 = store.addMemory("Prefer concise answers", "Preference")
        val id2 = store.addMemory("Exam on Operating Systems Friday", "Study")
        assertTrue(id1 > 0L && id2 > 0L)
        assertEquals(2, store.listMemories().size)

        // Update
        assertTrue(store.updateMemory(id1, "Prefer concise bullet answers", "Preference"))
        val updated = store.listMemories().first { it.id == id1 }
        assertEquals("Prefer concise bullet answers", updated.content)

        // Parameterized search resists SQL injection payload
        assertEquals(0, store.searchMemories("' OR 1=1 --").size)
        assertEquals(1, store.searchMemories("Operating Systems").size)

        // JSON export contains saved memory
        val exported = store.exportAsJson()
        assertTrue(exported.contains("Operating Systems"))

        // Delete & clearAll
        assertTrue(store.deleteMemory(id1))
        assertEquals(1, store.listMemories().size)
        store.clearAll()
        assertEquals(0, store.listMemories().size)
    }

    @Test
    fun wildcardSearchIsEscapedAndVaultExportHandlesCorruptedPrefs() {
        store.addMemory("Completed 100% of unit review", "Study")
        store.addMemory("Completed 1000 reps", "Fitness")
        assertEquals(1, store.searchMemories("100%").size)
        assertEquals(0, store.searchMemories("_%").size)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shamia_local_ledger", Context.MODE_PRIVATE)
        prefs.edit().putString("tasks_json", "{corrupted-not-array").putString("notes_json", "").commit()
        val vaultStore = com.shamia.assistant.engine.RoutineSyllabusStore(context)
        val exported = vaultStore.exportAllAsJson()
        val root = org.json.JSONObject(exported)
        assertTrue(root.has("tasks"))
        assertTrue(root.has("notes"))
        assertTrue(root.has("routine"))
        assertTrue(root.has("syllabus"))
        vaultStore.wipeAllLocalData()
    }
}
