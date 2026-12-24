package com.shamia.assistant.ui.tabs

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.net.Uri
import com.shamia.assistant.model.MemoryEntry
import com.shamia.assistant.ui.theme.CardBorder
import com.shamia.assistant.ui.theme.CardSlate
import com.shamia.assistant.ui.theme.ErrorContainerTone
import com.shamia.assistant.ui.theme.GraphiteSurface
import com.shamia.assistant.ui.theme.ObsidianVoid
import com.shamia.assistant.ui.theme.RoseDeny
import com.shamia.assistant.ui.theme.SapphireBright
import com.shamia.assistant.ui.theme.SapphireContainer
import com.shamia.assistant.ui.theme.SapphirePulse
import com.shamia.assistant.ui.theme.TextPrimary
import com.shamia.assistant.ui.theme.TextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MemorySectionContent(
    entries: List<MemoryEntry>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onAddMemory: (content: String, category: String) -> Unit,
    onUpdateMemory: (id: Long, content: String, category: String) -> Unit,
    onDeleteMemory: (id: Long) -> Unit
) {
    var draftContent by remember { mutableStateOf("") }
    var draftCategory by remember { mutableStateOf("General") }
    var editingEntry by remember { mutableStateOf<MemoryEntry?>(null) }
    var editText by remember { mutableStateOf("") }
    var editCat by remember { mutableStateOf("General") }

    editingEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { editingEntry = null },
            containerColor = CardSlate,
            title = { Text("Edit Memory", color = TextPrimary, style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editCat,
                        onValueChange = { editCat = it },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editText,
                        onValueChange = { editText = it },
                        label = { Text("Memory Content") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateMemory(entry.id, editText, editCat)
                        editingEntry = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SapphirePulse, contentColor = ObsidianVoid),
                    modifier = Modifier.testTag("memory_save_edit_button")
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingEntry = null }) { Text("Cancel", color = TextSecondary) }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CardSlate,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Add Persistent Memory",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                    Text(
                        text = "Stored strictly on-device in SQLite (shamia_memory.db). View, edit, export, or wipe anytime.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    OutlinedTextField(
                        value = draftCategory,
                        onValueChange = { draftCategory = it },
                        label = { Text("Category (e.g. Preference, Study, Goal)") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = GraphiteSurface,
                            unfocusedContainerColor = GraphiteSurface,
                            focusedBorderColor = SapphirePulse,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("memory_category_input")
                    )
                    OutlinedTextField(
                        value = draftContent,
                        onValueChange = { draftContent = it },
                        label = { Text("Fact or preference to remember") },
                        minLines = 2,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = GraphiteSurface,
                            unfocusedContainerColor = GraphiteSurface,
                            focusedBorderColor = SapphirePulse,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("memory_content_input")
                    )
                    Button(
                        onClick = {
                            if (draftContent.isNotBlank()) {
                                onAddMemory(draftContent, draftCategory)
                                draftContent = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = SapphirePulse, contentColor = ObsidianVoid),
                        modifier = Modifier.fillMaxWidth().testTag("memory_add_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Save Memory")
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search memories", tint = TextSecondary) },
                placeholder = { Text("Search stored memories...", color = TextSecondary) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = CardSlate,
                    unfocusedContainerColor = CardSlate,
                    focusedBorderColor = SapphirePulse,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.fillMaxWidth().testTag("memory_search_input")
            )
        }

        if (entries.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = GraphiteSurface,
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Memory, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(28.dp))
                        Text(
                            text = if (searchQuery.isBlank()) "No memories saved yet." else "No matching memories found.",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                        Text(
                            text = "Add a fact above or say \"Remember that...\" in chat.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }
        } else {
            items(entries, key = { it.id }) { entry ->
                val timeStr = remember(entry.updatedAtMs) {
                    SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()).format(Date(entry.updatedAtMs))
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CardSlate,
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = SapphireContainer,
                                border = BorderStroke(1.dp, SapphirePulse.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = entry.category.uppercase(Locale.US),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SapphireBright,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Text(
                                text = timeStr,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = entry.content,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            IconButton(
                                onClick = {
                                    editText = entry.content
                                    editCat = entry.category
                                    editingEntry = entry
                                },
                                modifier = Modifier.testTag("memory_edit_${entry.id}")
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = "Edit memory", tint = SapphireBright)
                            }
                            IconButton(
                                onClick = { onDeleteMemory(entry.id) },
                                modifier = Modifier.testTag("memory_delete_${entry.id}")
                            ) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete memory", tint = RoseDeny)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DataControlsSectionContent(
    memoryCount: Int,
    taskCount: Int,
    noteCount: Int,
    onExportZip: (Uri) -> Unit,
    onWipeAllData: () -> Unit
) {
    var confirmWipeOpen by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) onExportZip(uri)
    }

    if (confirmWipeOpen) {
        AlertDialog(
            onDismissRequest = { confirmWipeOpen = false },
            containerColor = CardSlate,
            icon = { Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = RoseDeny) },
            title = { Text("Wipe All Local Data?", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "This permanently deletes all saved memories ($memoryCount), tasks ($taskCount), notes ($noteCount), routine items, syllabus entries, and resets permissions to ASK. Downloaded model files in filesDir/models/ are untouched.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmWipeOpen = false
                        onWipeAllData()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RoseDeny, contentColor = ObsidianVoid),
                    modifier = Modifier.testTag("confirm_wipe_all_button")
                ) { Text("Wipe Everything") }
            },
            dismissButton = {
                TextButton(onClick = { confirmWipeOpen = false }) { Text("Cancel", color = TextSecondary) }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CardSlate,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Local Storage Summary", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text(
                        text = "MEMORIES: $memoryCount   TASKS: $taskCount   NOTES: $noteCount",
                        style = MaterialTheme.typography.labelMedium,
                        color = SapphireBright
                    )
                    Text(
                        text = "Paths: filesDir/models/<id>/ (weights), databases/shamia_memory.db (SQLite), shared_prefs/shamia_private_vault_v1.xml (settings).",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CardSlate,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Export Local Backup (ZIP)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text(
                        text = "Creates a local archive containing memories.json and vault_data.json using Android's system document picker. No data leaves your device unless you choose a cloud destination.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    OutlinedButton(
                        onClick = { exportLauncher.launch("shamia_backup.zip") },
                        border = BorderStroke(1.dp, SapphirePulse),
                        modifier = Modifier.fillMaxWidth().testTag("export_zip_button")
                    ) {
                        Icon(Icons.Filled.Archive, contentDescription = null, tint = SapphireBright, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Export ZIP Backup", color = SapphireBright)
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ErrorContainerTone,
                border = BorderStroke(1.dp, RoseDeny.copy(alpha = 0.7f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Danger Zone · Wipe All Data", style = MaterialTheme.typography.titleSmall, color = RoseDeny)
                    Text(
                        text = "Permanently clears SQLite memory, tasks, notes, routine, syllabus, and identity preferences from this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary
                    )
                    Button(
                        onClick = { confirmWipeOpen = true },
                        colors = ButtonDefaults.buttonColors(containerColor = RoseDeny, contentColor = ObsidianVoid),
                        modifier = Modifier.fillMaxWidth().testTag("wipe_all_data_button")
                    ) {
                        Icon(Icons.Filled.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Wipe All Local Data")
                    }
                }
            }
        }
    }
}
