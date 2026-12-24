package com.shamia.assistant.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shamia.assistant.model.CoreVisualState
import com.shamia.assistant.ui.ShamiaUiState
import com.shamia.assistant.ui.theme.AmberWarn
import com.shamia.assistant.ui.theme.CardBorder
import com.shamia.assistant.ui.theme.CardSlate
import com.shamia.assistant.ui.theme.EmeraldOk
import com.shamia.assistant.ui.theme.ErrorContainerTone
import com.shamia.assistant.ui.theme.GraphiteSurface
import com.shamia.assistant.ui.theme.ObsidianVoid
import com.shamia.assistant.ui.theme.RoseDeny
import com.shamia.assistant.ui.theme.SapphireBright
import com.shamia.assistant.ui.theme.SapphireContainer
import com.shamia.assistant.ui.theme.SapphirePulse
import com.shamia.assistant.ui.theme.SurfaceVariantTone
import com.shamia.assistant.ui.theme.TextPrimary
import com.shamia.assistant.ui.theme.TextSecondary

/**
 * Clean single-row top bar: title on left + Speaker TTS toggle + Overflow menu (no duplicate/crowded icons).
 */
@Composable
fun TopCockpitBar(
    state: ShamiaUiState,
    onNewChat: () -> Unit,
    onToggleVoiceReply: () -> Unit,
    onToggleVoiceAssistantMode: () -> Unit,
    onOpenIdentity: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        color = GraphiteSurface,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "S.H.A.M.I.A.",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            // Single quick toggle: Speaker TTS (subtle tonal indicator, never solid cyan fill)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (state.voiceReplyEnabled) SurfaceVariantTone else GraphiteSurface),
                contentAlignment = Alignment.Center
            ) {
                IconButton(
                    onClick = onToggleVoiceReply,
                    modifier = Modifier.testTag("voice_reply_toggle")
                ) {
                    Icon(
                        imageVector = if (state.voiceReplyEnabled) Icons.AutoMirrored.Filled.VolumeUp
                        else Icons.AutoMirrored.Filled.VolumeOff,
                        contentDescription = if (state.voiceReplyEnabled) "Mute spoken responses" else "Unmute spoken responses",
                        tint = if (state.voiceReplyEnabled) SapphirePulse else TextSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(4.dp))

            // Overflow menu consolidating secondary actions cleanly
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("top_bar_overflow_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = "More actions",
                        tint = TextPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier.background(CardSlate)
                ) {
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(Icons.Filled.AddComment, contentDescription = null, tint = TextPrimary)
                        },
                        text = { Text("New Chat", color = TextPrimary) },
                        onClick = {
                            menuExpanded = false
                            onNewChat()
                        },
                        modifier = Modifier.testTag("new_chat_button")
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                Icons.Filled.RecordVoiceOver,
                                contentDescription = null,
                                tint = if (state.handsFreeVoiceMode) SapphirePulse else TextPrimary
                            )
                        },
                        text = {
                            Text(
                                text = if (state.handsFreeVoiceMode) "Stop Hands-Free Voice" else "Hands-Free Voice Mode",
                                color = if (state.handsFreeVoiceMode) SapphireBright else TextPrimary
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onToggleVoiceAssistantMode()
                        },
                        modifier = Modifier.testTag("voice_assistant_mode_toggle")
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(Icons.Filled.PersonOutline, contentDescription = null, tint = TextPrimary)
                        },
                        text = { Text("Profile & Name", color = TextPrimary) },
                        onClick = {
                            menuExpanded = false
                            onOpenIdentity()
                        },
                        modifier = Modifier.testTag("account_identity_button")
                    )
                }
            }
        }
    }
}

private data class SuggestionPrompt(
    val title: String,
    val subtitle: String,
    val prompt: String
)

private val EmptyStateSuggestions = listOf(
    SuggestionPrompt("Status Report", "Battery, memory & tasks", "Status Report"),
    SuggestionPrompt("Practice English", "Short speaking drill", "Practice English"),
    SuggestionPrompt("I Feel Stressed", "Calm breathing check-in", "I Feel Stressed"),
    SuggestionPrompt("Plan My Day", "From routine & syllabus", "Plan Study Routine")
)

@Composable
fun HudConversationPane(
    state: ShamiaUiState,
    compactCore: Boolean,
    modelDropdownExpanded: Boolean,
    onToggleModelDropdown: () -> Unit,
    onDismissModelDropdown: () -> Unit,
    onSelectModel: (String) -> Unit,
    inputDraft: String,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStopGeneration: () -> Unit,
    onToggleWebSearch: () -> Unit,
    onQuickPrompt: (String) -> Unit,
    onTapCore: () -> Unit,
    onAuthorizeOnce: (String, String?) -> Unit,
    onAlwaysAllow: (String, String?) -> Unit,
    onDeny: (String) -> Unit,
    onSpeakText: (String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onNextTrack: () -> Unit,
    onStopMusic: () -> Unit,
    onVolumeChange: (Float) -> Unit
) {
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    val lastTextLen = state.messages.lastOrNull()?.text?.length ?: 0
    val isWelcomeOnly = state.messages.size <= 1 && (state.messages.firstOrNull()?.id?.startsWith("welcome-") != false)

    LaunchedEffect(state.messages.size, lastTextLen) {
        if (!isWelcomeOnly && state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    val streamAnnouncement = when {
        state.isGenerating -> "Generating response"
        state.coreState == CoreVisualState.LISTENING -> "Listening for speech"
        state.coreState == CoreVisualState.SPEAKING -> "Speaking response"
        else -> "Voice ready"
    }

    val activeSpec = state.selectedModel
    val activeIsHotInRam = !activeSpec.isBuiltInOffline && state.loadedInRamModelId == activeSpec.id
    val activeIsLoadingRam = state.loadingInRamModelId == activeSpec.id
    val statusDotColor = when {
        activeIsHotInRam -> EmeraldOk
        activeIsLoadingRam || state.useResearch -> SapphirePulse
        activeSpec.isBuiltInOffline -> AmberWarn
        else -> TextSecondary
    }
    val statusSummary = when {
        activeIsLoadingRam -> "Loading into RAM..."
        state.useResearch -> "Web Grounding On · ${state.hardware.ramGb} GB RAM"
        activeIsHotInRam -> "Ready in RAM · ${state.hardware.ramGb} GB RAM"
        activeSpec.isBuiltInOffline -> "Offline rules · ${state.hardware.ramGb} GB RAM"
        else -> "Offline · ${state.hardware.ramGb} GB RAM"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        // Two-zone HUD instrument strip: Dial (left) | Short Model Pill + Status Badge (right)
        Surface(
            color = GraphiteSurface,
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Left zone: 88dp touch target around 64dp dial + concise label
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(0.45f)
                ) {
                    Box(
                        modifier = Modifier.size(72.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        QuantumCore(
                            coreState = state.coreState,
                            addressAs = state.identity.addressAs,
                            activeModelName = activeSpec.shortName,
                            compact = true,
                            onTap = onTapCore
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            state.coreState == CoreVisualState.LISTENING -> "Listening"
                            state.isBusyOrSpeaking -> "Active"
                            else -> "Tap to speak"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary,
                        maxLines = 2,
                        modifier = Modifier.semantics {
                            liveRegion = LiveRegionMode.Polite
                        }
                    )
                }

                // Right zone: unambiguous model pill (shortName · sizeBadge) + single-line status
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(0.55f)
                ) {
                    Box {
                        Surface(
                            onClick = onToggleModelDropdown,
                            shape = RoundedCornerShape(999.dp),
                            color = CardSlate,
                            border = BorderStroke(
                                1.dp,
                                when {
                                    activeIsHotInRam -> EmeraldOk.copy(alpha = 0.7f)
                                    activeIsLoadingRam -> SapphirePulse
                                    else -> CardBorder
                                }
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .widthIn(max = 200.dp)
                                .testTag("active_model_dropdown_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Memory,
                                    contentDescription = "Select AI Model",
                                    tint = if (activeIsHotInRam) EmeraldOk else SapphirePulse,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "${activeSpec.shortName} · ${activeSpec.sizeBadge}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Icon(
                                    imageVector = Icons.Filled.ArrowDropDown,
                                    contentDescription = "Open model selector",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = modelDropdownExpanded,
                            onDismissRequest = onDismissModelDropdown,
                            modifier = Modifier.background(CardSlate)
                        ) {
                            val orderedModels = state.allModels.sortedBy { spec ->
                                when {
                                    state.loadedInRamModelId == spec.id -> 0
                                    state.installedModelIds.contains(spec.id) && !spec.isBuiltInOffline -> 1
                                    spec.isBuiltInOffline -> 2
                                    spec.isPrimaryVerified -> 3
                                    state.isModelSafeForDevice(spec) -> 4
                                    else -> 5
                                }
                            }
                            orderedModels.forEach { spec ->
                                val isSelected = spec.id == state.selectedModelId
                                val isSafe = state.isModelSafeForDevice(spec)
                                val isInstalled = state.installedModelIds.contains(spec.id)
                                val isHot = state.loadedInRamModelId == spec.id
                                val isLoading = state.loadingInRamModelId == spec.id
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = spec.shortName,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = if (isSelected) SapphireBright else TextPrimary
                                            )
                                            Text(
                                                text = when {
                                                    isHot -> "${spec.sizeBadge} · Ready in RAM"
                                                    isLoading -> "${spec.sizeBadge} · Loading..."
                                                    spec.isBuiltInOffline -> "0 MB · Rules engine (not LLM)"
                                                    isInstalled -> "${spec.sizeBadge} · Downloaded"
                                                    isSafe -> "${spec.sizeBadge} · Not downloaded"
                                                    else -> "${spec.sizeBadge} · Needs ${spec.minRamGb} GB RAM"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = when {
                                                    isHot || isInstalled -> EmeraldOk
                                                    isLoading -> SapphireBright
                                                    isSafe -> TextSecondary
                                                    else -> RoseDeny
                                                }
                                            )
                                        }
                                    },
                                    trailingIcon = {
                                        if (isSelected) {
                                            Icon(Icons.Filled.Check, contentDescription = "Selected", tint = SapphirePulse)
                                        }
                                    },
                                    onClick = { onSelectModel(spec.id) }
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(statusDotColor)
                        )
                        Text(
                            text = statusSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Active Voice Capture Banner
        if (state.handsFreeVoiceMode || state.coreState == CoreVisualState.LISTENING) {
            Surface(
                color = SurfaceVariantTone,
                border = BorderStroke(1.dp, SapphirePulse.copy(alpha = 0.65f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.RecordVoiceOver,
                            contentDescription = "Voice Assistant active",
                            tint = SapphirePulse,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = if (state.handsFreeVoiceMode) "Hands-Free Voice Active" else "Listening...",
                                style = MaterialTheme.typography.labelMedium,
                                color = SapphireBright
                            )
                            Text(
                                text = state.liveTranscript.ifBlank { streamAnnouncement },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Surface(
                        onClick = onStopGeneration,
                        shape = RoundedCornerShape(8.dp),
                        color = ErrorContainerTone,
                        border = BorderStroke(1.dp, RoseDeny),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("voice_banner_stop_button")
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
                            Text(
                                text = "Stop",
                                style = MaterialTheme.typography.labelMedium,
                                color = RoseDeny
                            )
                        }
                    }
                }
            }
        }

        if (state.musicActive) {
            MediaBar(
                track = state.activeTrack,
                isPlaying = state.musicPlaying,
                volume = state.musicVolume,
                onTogglePlayPause = onTogglePlayPause,
                onNextTrack = onNextTrack,
                onStop = onStopMusic,
                onVolumeChange = onVolumeChange,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        // Main Canvas: Structured Empty State OR Conversation Stream
        if (isWelcomeOnly) {
            val welcomeMsg = state.messages.firstOrNull()?.text
                ?: "Good to see you. How can I help today?"
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = welcomeMsg,
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (activeSpec.isBuiltInOffline) {
                        "Using Offline Core (rules engine). Download a LiteRT model in Models for conversational AI."
                    } else {
                        "Running locally with ${activeSpec.shortName}."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(24.dp))

                // 2×2 Suggestion Cards (zero clipped edge chips!)
                EmptyStateSuggestions.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        pair.forEach { item ->
                            Surface(
                                onClick = { onQuickPrompt(item.prompt) },
                                shape = RoundedCornerShape(16.dp),
                                color = CardSlate,
                                border = BorderStroke(1.dp, CardBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 76.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = item.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(state.messages, key = { _, m -> m.id }) { index, msg ->
                    val prevModelId = state.messages.getOrNull(index - 1)?.modelIdForTurn
                    if (!msg.isUser && prevModelId != null && msg.modelIdForTurn != null && prevModelId != msg.modelIdForTurn) {
                        val switchedName = state.allModels.find { it.id == msg.modelIdForTurn }?.shortName
                            ?: msg.modelLabel
                            ?: msg.modelIdForTurn
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HorizontalDivider(modifier = Modifier.weight(1f), color = CardBorder)
                            Text(
                                text = "Switched to: $switchedName",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                            HorizontalDivider(modifier = Modifier.weight(1f), color = CardBorder)
                        }
                    }

                    HudMessageCard(
                        message = msg,
                        onAuthorizeOnce = onAuthorizeOnce,
                        onAlwaysAllow = onAlwaysAllow,
                        onDeny = onDeny,
                        onSpeakText = onSpeakText,
                        onRetryPrompt = onQuickPrompt
                    )
                }
            }
        }

        // Single-Primary-Action Input Bar:
        // [ Mic | Text Field (weight 1f) | Tonal Web Toggle ]   [ Single Solid Send / Stop ]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianVoid)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = CardSlate,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Mic icon (tonal/transparent; highlights red only while recording)
                    IconButton(
                        onClick = onTapCore,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("mic_button")
                    ) {
                        Icon(
                            imageVector = if (state.coreState == CoreVisualState.LISTENING) Icons.Filled.MicOff else Icons.Filled.Mic,
                            contentDescription = "Voice microphone input",
                            tint = if (state.coreState == CoreVisualState.LISTENING) RoseDeny else TextSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    // Flexible text field with clean short placeholder
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp, vertical = 10.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (inputDraft.isEmpty()) {
                            Text(
                                text = "Message S.H.A.M.I.A.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = inputDraft,
                            onValueChange = onInputChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = TextPrimary),
                            cursorBrush = SolidColor(SapphirePulse),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { onSend() }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("chat_input_field")
                        )
                    }

                    // Web toggle: secondary tonal/outlined icon button (never solid cyan block)
                    Box(
                        modifier = Modifier.size(48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            onClick = onToggleWebSearch,
                            shape = CircleShape,
                            color = if (state.useResearch) SapphireContainer else CardSlate,
                            border = BorderStroke(
                                1.dp,
                                if (state.useResearch) SapphirePulse else CardBorder.copy(alpha = 0f)
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("composer_web_search_toggle")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.Language,
                                    contentDescription = if (state.useResearch) "Web Search ON (tap to disable)" else "Web Search OFF (tap to enable)",
                                    tint = if (state.useResearch) SapphirePulse else TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            // ONLY solid primary fill in the viewport: Send (cyan when non-empty) OR Stop (red when busy)
            if (state.isBusyOrSpeaking && inputDraft.isBlank()) {
                val stopInteraction = remember { MutableInteractionSource() }
                val stopPressed by stopInteraction.collectIsPressedAsState()
                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onStopGeneration()
                    },
                    interactionSource = stopInteraction,
                    shape = RoundedCornerShape(16.dp),
                    color = if (stopPressed) RoseDeny else ErrorContainerTone,
                    border = BorderStroke(1.dp, RoseDeny),
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("stop_generation_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Stop,
                            contentDescription = "Stop current response",
                            tint = if (stopPressed) ObsidianVoid else RoseDeny,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            } else {
                val canSend = inputDraft.isNotBlank()
                Surface(
                    onClick = { if (canSend) onSend() },
                    shape = CircleShape,
                    color = if (canSend) SapphirePulse else SurfaceVariantTone,
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("send_message_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send message",
                            tint = if (canSend) ObsidianVoid else TextSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}
