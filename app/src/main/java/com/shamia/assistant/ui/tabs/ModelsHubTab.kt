package com.shamia.assistant.ui.tabs

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.shamia.assistant.engine.ModelCatalog
import com.shamia.assistant.model.AppThemeMode
import com.shamia.assistant.model.BatteryImpactTier
import com.shamia.assistant.model.VoiceGender
import com.shamia.assistant.ui.ShamiaUiState
import com.shamia.assistant.ui.theme.AmberWarn
import com.shamia.assistant.ui.theme.CardBorder
import com.shamia.assistant.ui.theme.CardSlate
import com.shamia.assistant.ui.theme.EmeraldOk
import com.shamia.assistant.ui.theme.GraphiteSurface
import com.shamia.assistant.ui.theme.ObsidianVoid
import com.shamia.assistant.ui.theme.RoseDeny
import com.shamia.assistant.ui.theme.SapphireBright
import com.shamia.assistant.ui.theme.SapphireContainer
import com.shamia.assistant.ui.theme.SapphirePulse
import com.shamia.assistant.ui.theme.SurfaceVariantTone
import com.shamia.assistant.ui.theme.TextPrimary
import com.shamia.assistant.ui.theme.TextSecondary
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ModelsHubTab(
    state: ShamiaUiState,
    onSelectModel: (String) -> Unit,
    onNewChatWithModel: (String) -> Unit,
    onToggleInstallModel: (String) -> Unit,
    onPauseModelDownload: (String) -> Unit,
    onClearPartialDownload: (String) -> Unit,
    onPreloadModel: (String) -> Unit,
    onImportLocalModel: (String, Uri) -> Unit,
    onToggleInstallVoice: (String) -> Unit,
    onSelectVoiceGender: (VoiceGender) -> Unit,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onToggleInteractionSound: () -> Unit,
    onToggleResearch: () -> Unit,
    onToggleEnsemble: () -> Unit,
    onToggleEnsembleMember: (String) -> Unit,
    onToggleShowAllModels: () -> Unit,
    onAddCustomModel: (name: String, repoOrTag: String, minRamGb: Int) -> Unit,
    onSaveEndpointsAndTest: (ollamaUrl: String, serverUrl: String) -> Unit,
    onStartNewChatWithActiveModel: () -> Unit
) {
    val activeSpec = state.selectedModel
    val context = LocalContext.current
    var pendingImportModelId by remember { mutableStateOf<String?>(null) }
    var pendingDownloadModelId by remember { mutableStateOf<String?>(null) }
    var pendingDeleteModelId by remember { mutableStateOf<String?>(null) }
    var hwExpanded by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        val modelId = pendingDownloadModelId
        pendingDownloadModelId = null
        if (modelId != null) onToggleInstallModel(modelId)
    }

    val startDownloadWithBgNotification: (String) -> Unit = { modelId ->
        val isInstalledNow = state.installedModelIds.contains(modelId)
        if (!isInstalledNow && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) onToggleInstallModel(modelId)
            else {
                pendingDownloadModelId = modelId
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            onToggleInstallModel(modelId)
        }
    }

    val importTaskLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val targetId = pendingImportModelId
        pendingImportModelId = null
        if (uri != null && targetId != null) onImportLocalModel(targetId, uri)
    }

    val freeGb = String.format(Locale.US, "%.1f", state.hardware.availRamMb / 1024.0)
    val totalGb = String.format(Locale.US, "%.1f", state.hardware.ramGb.toDouble())
    val orderedCatalog = remember(state.displayedModels, state.installedModelIds, state.loadedInRamModelId) {
        state.displayedModels.sortedBy { spec ->
            when {
                state.loadedInRamModelId == spec.id -> 0
                state.installedModelIds.contains(spec.id) && !spec.isBuiltInOffline -> 1
                spec.isBuiltInOffline -> 2
                spec.isPrimaryVerified -> 3
                else -> 4
            }
        }
    }

    pendingDeleteModelId?.let { deleteId ->
        val targetName = state.allModels.find { it.id == deleteId }?.shortName ?: deleteId
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingDeleteModelId = null },
            containerColor = CardSlate,
            title = { Text("Remove local model?", color = TextPrimary) },
            text = { Text("Delete downloaded weights for $targetName from this device?", color = TextSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteModelId = null
                        onToggleInstallModel(deleteId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RoseDeny, contentColor = ObsidianVoid),
                    modifier = Modifier.testTag("confirm_remove_model_button")
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteModelId = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Compact Hardware Summary Strip (structured key-value rows, collapsible details)
        item {
            Surface(
                onClick = { hwExpanded = !hwExpanded },
                shape = RoundedCornerShape(16.dp),
                color = CardSlate,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.PhoneAndroid, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Hardware", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (hwExpanded) "Hide" else "Details",
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary
                            )
                            Icon(
                                imageVector = if (hwExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = if (hwExpanded) "Collapse hardware details" else "Expand hardware details",
                                tint = TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    // Key-value compact summary (consistent GB units, monospace numbers only)
                    KeyValueRow("Memory", "$freeGb GB free / $totalGb GB")
                    KeyValueRow("Profile", state.hardware.recommendedTier)

                    if (hwExpanded) {
                        HorizontalDivider(color = CardBorder)
                        KeyValueRow("Device", state.hardware.deviceLabel)
                        KeyValueRow("CPU", "${state.hardware.cpuCores} cores")
                        KeyValueRow(
                            "In RAM",
                            state.loadedInRamModelId?.let { id ->
                                val nm = state.allModels.find { it.id == id }?.shortName ?: id
                                "$nm (${state.loadedBackendLabel.ifBlank { "CPU" }})"
                            } ?: "None"
                        )
                        KeyValueRow("Downloads", "Resumable chunked HTTP")
                    }
                }
            }
        }

        // 2. Active Model Card (say 0 MB once, clean CTA "New Chat")
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CardSlate,
                border = BorderStroke(1.dp, SapphirePulse.copy(alpha = 0.6f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "ACTIVE MODEL",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )
                    Text(
                        text = activeSpec.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    Text(
                        text = if (activeSpec.isBuiltInOffline) {
                            "Built-in · 0 MB · Min RAM 1 GB · Deterministic rules engine"
                        } else {
                            "${activeSpec.params} · ${activeSpec.sizeBadge} · Min RAM ${activeSpec.minRamGb} GB"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = onStartNewChatWithActiveModel,
                        border = BorderStroke(1.dp, SapphirePulse),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("models_start_new_chat_button")
                    ) {
                        Text("New Chat", color = SapphireBright, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 3. Compatible Models Section Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (state.showAllModels) "All Models (${state.allModels.size})"
                    else "Compatible Models (${state.compatibleModels.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                TextButton(
                    onClick = onToggleShowAllModels,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("toggle_show_all_models")
                ) {
                    Text(
                        text = if (state.showAllModels) "Compatible Only" else "Show All (${state.allModels.size})",
                        color = SapphirePulse
                    )
                }
            }
        }

        // Model Catalog Cards
        items(orderedCatalog, key = { it.id }) { spec ->
            val isActive = spec.id == state.selectedModelId
            val isInstalled = state.installedModelIds.contains(spec.id)
            val inEnsemble = state.ensembleModelIds.contains(spec.id)
            val safe = state.isModelSafeForDevice(spec)
            val batColor = when (spec.batteryImpact) {
                BatteryImpactTier.SMALL -> EmeraldOk
                BatteryImpactTier.MEDIUM -> AmberWarn
                BatteryImpactTier.LARGE -> RoseDeny
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CardSlate,
                border = BorderStroke(1.dp, if (isActive) SapphirePulse else CardBorder)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Memory, contentDescription = null, tint = if (isActive) SapphirePulse else TextSecondary, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = spec.shortName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "${spec.sizeBadge} · ${spec.params} · Min ${spec.minRamGb} GB RAM",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (safe) TextSecondary else RoseDeny
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                StatusBadge(
                                    text = when {
                                        spec.isBuiltInOffline -> "Rules Engine"
                                        spec.isPrimaryVerified -> "Verified Target"
                                        else -> "Experimental"
                                    },
                                    color = if (spec.isPrimaryVerified && !spec.isBuiltInOffline) EmeraldOk else AmberWarn
                                )
                                StatusBadge(
                                    text = "Battery: ${spec.batteryImpact.label}",
                                    color = batColor
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))
                        if (isActive) {
                            val isReady = spec.isBuiltInOffline || isInstalled
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (isReady) SapphireContainer else SurfaceVariantTone,
                                border = BorderStroke(1.dp, if (isReady) SapphirePulse else AmberWarn),
                                modifier = Modifier.heightIn(min = 40.dp)
                            ) {
                                Text(
                                    text = if (isReady) "Active" else "Selected",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isReady) SapphireBright else AmberWarn,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onSelectModel(spec.id) },
                                enabled = safe || spec.isBuiltInOffline || isInstalled,
                                border = BorderStroke(1.dp, if (safe || isInstalled) CardBorder else CardBorder.copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("select_model_${spec.id}")
                            ) {
                                Text(
                                    text = if (safe || isInstalled) "Use" else "Needs ${spec.minRamGb} GB",
                                    color = if (safe || isInstalled) TextPrimary else TextSecondary
                                )
                            }
                        }
                    }

                    if (spec.summary.isNotBlank()) {
                        Text(
                            text = spec.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }

                    if (spec.supportsOfflineInstall) {
                        val downloadInfo = state.modelDownloadProgress[spec.id]
                        val partialPct = state.partialDownloadPercents[spec.id]
                        val isLoadedInRam = state.loadedInRamModelId == spec.id
                        val isLoadingInRam = state.loadingInRamModelId == spec.id

                        if (!isInstalled && downloadInfo == null && partialPct == null && !state.ensembleEnabled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { if (safe) startDownloadWithBgNotification(spec.id) },
                                    enabled = safe,
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    border = BorderStroke(1.dp, if (safe) CardBorder else CardBorder.copy(alpha = 0.5f)),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("install_offline_${spec.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Download,
                                        contentDescription = null,
                                        tint = if (safe) TextPrimary else TextSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (!safe) "Needs ${spec.minRamGb} GB" else "Download",
                                        color = if (safe) TextPrimary else TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        pendingImportModelId = spec.id
                                        importTaskLauncher.launch(arrayOf("*/*"))
                                    },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    border = BorderStroke(1.dp, CardBorder),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("import_local_${spec.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.FolderOpen,
                                        contentDescription = null,
                                        tint = TextSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Import .task",
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        when {
                                            downloadInfo != null -> Unit
                                            isInstalled -> pendingDeleteModelId = spec.id
                                            safe -> startDownloadWithBgNotification(spec.id)
                                        }
                                    },
                                    enabled = safe || isInstalled || downloadInfo != null,
                                    border = BorderStroke(
                                        1.dp,
                                        when {
                                            isInstalled -> EmeraldOk
                                            !safe -> CardBorder.copy(alpha = 0.5f)
                                            else -> CardBorder
                                        }
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("install_offline_${spec.id}")
                                ) {
                                    Icon(
                                        imageVector = if (isInstalled) Icons.Filled.DownloadDone else Icons.Filled.Download,
                                        contentDescription = null,
                                        tint = if (isInstalled) EmeraldOk else if (safe) TextPrimary else TextSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = when {
                                            downloadInfo != null -> "${downloadInfo.first}%"
                                            isInstalled -> "Downloaded"
                                            partialPct != null -> "Resume ($partialPct%)"
                                            !safe -> "Needs ${spec.minRamGb} GB RAM"
                                            else -> "Download (${spec.sizeBadge})"
                                        },
                                        color = if (isInstalled) EmeraldOk else if (safe) TextPrimary else TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (downloadInfo != null) {
                                    OutlinedButton(
                                        onClick = { onPauseModelDownload(spec.id) },
                                        border = BorderStroke(1.dp, AmberWarn),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pause_download_${spec.id}")
                                    ) {
                                        Icon(Icons.Filled.Pause, contentDescription = "Pause", tint = AmberWarn, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Pause", color = AmberWarn)
                                    }
                                } else if (partialPct != null && !isInstalled) {
                                    OutlinedButton(
                                        onClick = { onClearPartialDownload(spec.id) },
                                        border = BorderStroke(1.dp, AmberWarn),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("reset_partial_${spec.id}")
                                    ) {
                                        Icon(Icons.Filled.DeleteOutline, contentDescription = "Reset", tint = AmberWarn, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Reset", color = AmberWarn)
                                    }
                                }

                                if (isInstalled) {
                                    OutlinedButton(
                                        onClick = { if (!isLoadedInRam && !isLoadingInRam) onPreloadModel(spec.id) },
                                        border = BorderStroke(1.dp, if (isLoadedInRam) EmeraldOk else CardBorder),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("preload_ram_${spec.id}")
                                    ) {
                                        Icon(Icons.Filled.Bolt, contentDescription = null, tint = if (isLoadedInRam) EmeraldOk else TextPrimary, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = when {
                                                isLoadedInRam -> "In RAM"
                                                isLoadingInRam -> "Loading..."
                                                else -> "Load"
                                            },
                                            color = if (isLoadedInRam) EmeraldOk else TextPrimary
                                        )
                                    }
                                }

                                if (!isInstalled && downloadInfo == null) {
                                    OutlinedButton(
                                        onClick = {
                                            pendingImportModelId = spec.id
                                            importTaskLauncher.launch(arrayOf("*/*"))
                                        },
                                        border = BorderStroke(1.dp, CardBorder),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("import_local_${spec.id}")
                                    ) {
                                        Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Import .task", color = TextPrimary)
                                    }
                                }

                                if (state.ensembleEnabled) {
                                    OutlinedButton(
                                        onClick = { onToggleEnsembleMember(spec.id) },
                                        border = BorderStroke(1.dp, if (inEnsemble) SapphirePulse else CardBorder),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text(if (inEnsemble) "In Mix" else "+ Mix", color = if (inEnsemble) SapphireBright else TextSecondary)
                                    }
                                }
                            }
                        }

                        state.modelDownloadProgress[spec.id]?.let { (pct, statusText) ->
                            if (pct in 0..100) {
                                LinearProgressIndicator(
                                    progress = { pct / 100f },
                                    color = SapphirePulse,
                                    trackColor = SurfaceVariantTone,
                                    modifier = Modifier.fillMaxWidth().height(6.dp)
                                )
                            } else {
                                LinearProgressIndicator(
                                    color = SapphirePulse,
                                    trackColor = SurfaceVariantTone,
                                    modifier = Modifier.fillMaxWidth().height(6.dp)
                                )
                            }
                            Text(
                                text = if (pct in 0..100) "$statusText ($pct%)" else statusText,
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary
                            )
                        } ?: state.modelDownloadErrors[spec.id]?.takeIf { it.isNotBlank() }?.let { errText ->
                            Text(
                                text = errText,
                                style = MaterialTheme.typography.labelMedium,
                                color = AmberWarn
                            )
                        }
                    }
                }
            }
        }

        // 4. Preferences Section (moved below catalog, Material 3 Switches & single-line segmented controls)
        item {
            Text(
                text = "Assistant Preferences",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CardSlate,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Voice selector: single-line equal-width Female / Male
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Voice Profile", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            Text("Clear neural voice for spoken replies", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        VoiceGender.entries.forEachIndexed { index, gender ->
                            val selected = state.voiceGender == gender
                            SegmentedButton(
                                selected = selected,
                                onClick = { onSelectVoiceGender(gender) },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = VoiceGender.entries.size),
                                colors = SegmentedButtonDefaults.colors(
                                    activeContainerColor = SapphireContainer,
                                    activeContentColor = SapphireBright,
                                    activeBorderColor = SapphirePulse,
                                    inactiveContainerColor = GraphiteSurface,
                                    inactiveContentColor = TextSecondary,
                                    inactiveBorderColor = CardBorder
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("voice_gender_${gender.name.lowercase()}")
                            ) {
                                Text(
                                    text = gender.label,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = CardBorder)

                    PreferenceSwitchRow(
                        icon = Icons.Filled.GraphicEq,
                        title = "Interaction Sound Effects",
                        subtitle = "Short chimes on listen, send, reply, and stop",
                        checked = state.interactionSoundEnabled,
                        onCheckedChange = { onToggleInteractionSound() },
                        testTag = "toggle_interaction_sound_pill"
                    )

                    HorizontalDivider(color = CardBorder)

                    PreferenceSwitchRow(
                        icon = Icons.Filled.Language,
                        title = "Web Search Grounding",
                        subtitle = "Off by default. Syncs with chat Web button",
                        checked = state.useResearch,
                        onCheckedChange = { onToggleResearch() },
                        testTag = "toggle_research_pill"
                    )

                    HorizontalDivider(color = CardBorder)

                    PreferenceSwitchRow(
                        icon = Icons.Filled.Layers,
                        title = "Multi-Model Ensemble (${state.ensembleModelIds.size})",
                        subtitle = "Compare outputs across selected models",
                        checked = state.ensembleEnabled,
                        onCheckedChange = { onToggleEnsemble() },
                        testTag = "toggle_ensemble_pill"
                    )
                }
            }
        }

        // 5. Offline Voice Models
        item {
            Text(
                text = "Offline Voice Models (STT & TTS)",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        items(ModelCatalog.VOICE_MODELS, key = { it.id }) { voice ->
            val cached = state.installedVoiceIds.contains(voice.id)
            val dl = state.voiceDownloadProgress[voice.id]
            Surface(shape = RoundedCornerShape(16.dp), color = CardSlate, border = BorderStroke(1.dp, CardBorder)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(voice.name, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            Text(
                                text = "${voice.sizeLabel} · ${voice.hfRepo}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (cached) EmeraldOk else TextSecondary
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = { if (dl == null) onToggleInstallVoice(voice.id) },
                            border = BorderStroke(1.dp, if (cached) EmeraldOk else CardBorder),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("install_voice_${voice.id}")
                        ) {
                            Text(
                                text = when {
                                    dl != null -> "${dl.first}%"
                                    cached -> "Installed"
                                    else -> "Download"
                                },
                                color = if (cached) EmeraldOk else TextPrimary
                            )
                        }
                    }
                    if (dl != null) {
                        LinearProgressIndicator(
                            progress = { (dl.first.coerceIn(0, 100)) / 100f },
                            color = SapphirePulse,
                            trackColor = SurfaceVariantTone,
                            modifier = Modifier.fillMaxWidth().height(4.dp)
                        )
                        Text(dl.second, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                }
            }
        }

        // 6. Custom Hugging Face Model & Local Ollama Endpoint
        item { AddCustomHfModelCard(onAddCustomModel = onAddCustomModel) }
        item {
            LocalOllamaEndpointCard(
                ollamaEndpoint = state.ollamaEndpoint,
                serverBaseUrl = state.serverBaseUrl,
                testStatus = state.ollamaTestStatus,
                onSaveEndpointsAndTest = onSaveEndpointsAndTest
            )
        }
    }
}

@Composable
private fun KeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StatusBadge(text: String, color: androidx.compose.ui.graphics.Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = GraphiteSurface,
        border = BorderStroke(1.dp, color.copy(alpha = 0.55f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun PreferenceSwitchRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(icon, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ObsidianVoid,
                checkedTrackColor = SapphirePulse,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = SurfaceVariantTone,
                uncheckedBorderColor = CardBorder
            ),
            modifier = Modifier.testTag(testTag)
        )
    }
}
