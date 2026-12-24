package com.shamia.assistant.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shamia.assistant.engine.IntentEngine
import com.shamia.assistant.model.ActionStatus
import com.shamia.assistant.model.BatteryImpactTier
import com.shamia.assistant.model.DeviceActionType
import com.shamia.assistant.model.HudMessage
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
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HudMessageCard(
    message: HudMessage,
    onAuthorizeOnce: (messageId: String, phoneOverride: String?) -> Unit,
    onAlwaysAllow: (messageId: String, phoneOverride: String?) -> Unit,
    onDeny: (messageId: String) -> Unit,
    onSpeakText: (String) -> Unit,
    onRetryPrompt: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val bg = if (message.isUser) SapphireContainer else CardSlate
    val border = if (message.isUser) SapphirePulse.copy(alpha = 0.45f) else CardBorder

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (message.isUser) Alignment.End else Alignment.Start
    ) {
        // Clean header row: S.H.A.M.I.A. · 05:58 + right-aligned speaker replay icon (model name lives in HUD pill / switch divider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (message.isUser) Arrangement.End else Arrangement.Start
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (message.isUser) Arrangement.End else Arrangement.Start,
                modifier = if (!message.isUser) Modifier.weight(1f) else Modifier
            ) {
                Text(
                    text = if (message.isUser) "You" else "S.H.A.M.I.A.",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (message.isUser) SapphireBright else TextPrimary
                )
                Text(
                    text = "  ·  ${message.timestampLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
            if (!message.isUser) {
                IconButton(
                    onClick = { onSpeakText(message.text) },
                    modifier = Modifier.testTag("speak_message_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = "Speak message aloud",
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        // Message Bubble Card
        Surface(
            modifier = Modifier.fillMaxWidth(if (message.isUser) 0.88f else 0.96f),
            shape = RoundedCornerShape(18.dp),
            color = bg,
            border = BorderStroke(1.dp, border)
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                val highlightColor = SapphireBright
                Text(
                    text = if (message.isUser) androidx.compose.ui.text.AnnotatedString(message.text) else renderCleanStyledText(message.text, highlightColor),
                    style = MaterialTheme.typography.bodyLarge,
                    color = TextPrimary
                )

                // Honest Offline Core notice + runtime telemetry (tok/s, latency, battery tier)
                val meta = message.executionMeta
                if (!message.isUser && meta != null) {
                    if (meta.isOfflineDeterministicFallback) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = SurfaceVariantTone,
                            border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Offline Core — not a language model. For conversational AI, download a model.",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberWarn,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                    }

                    val tpsText = meta.tokensPerSec?.let { String.format(Locale.US, "%.1f tok/s", it) }
                    val latencyText = if (meta.latencyMs > 0L) "${meta.latencyMs} ms" else null
                    val batteryColor = when (meta.batteryImpact) {
                        BatteryImpactTier.SMALL -> EmeraldOk
                        BatteryImpactTier.MEDIUM -> AmberWarn
                        BatteryImpactTier.LARGE -> RoseDeny
                    }
                    if (tpsText != null || latencyText != null || !meta.isOfflineDeterministicFallback) {
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (tpsText != null) {
                                Surface(shape = RoundedCornerShape(8.dp), color = GraphiteSurface, border = BorderStroke(1.dp, CardBorder)) {
                                    Text(tpsText, style = MaterialTheme.typography.labelSmall, color = SapphireBright, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                }
                            }
                            if (latencyText != null) {
                                Surface(shape = RoundedCornerShape(8.dp), color = GraphiteSurface, border = BorderStroke(1.dp, CardBorder)) {
                                    Text(latencyText, style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                }
                            }
                            Surface(shape = RoundedCornerShape(8.dp), color = GraphiteSurface, border = BorderStroke(1.dp, batteryColor.copy(alpha = 0.55f))) {
                                Text(
                                    text = "PWR: ${meta.batteryImpact.label.uppercase(Locale.US)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = batteryColor,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                // Retry affordance on inference timeout
                if (!message.isUser && message.canRetryTimeout && !message.retryPrompt.isNullOrBlank() && onRetryPrompt != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { onRetryPrompt(message.retryPrompt) },
                        border = BorderStroke(1.dp, RoseDeny),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseDeny, containerColor = ErrorContainerTone),
                        modifier = Modifier.testTag("retry_timeout_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Retry Request")
                    }
                }

                // Collapsed "Show plan" toggle for AgentLoop Plan -> Act -> Observe -> Reflect trace
                val trace = message.agentTrace
                if (!message.isUser && trace != null && trace.steps.isNotEmpty()) {
                    var planExpanded by remember(message.id) { mutableStateOf(false) }
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        onClick = { planExpanded = !planExpanded },
                        shape = RoundedCornerShape(8.dp),
                        color = GraphiteSurface,
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("toggle_agent_plan_${message.id}")
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (planExpanded) "Hide plan (${trace.totalToolCalls}/5 tools)" else "Show plan (${trace.totalToolCalls}/5 tools)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SapphireBright,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Icon(
                                    imageVector = if (planExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = if (planExpanded) "Collapse plan trace" else "Expand plan trace",
                                    tint = SapphireBright,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            if (planExpanded) {
                                Spacer(modifier = Modifier.height(8.dp))
                                trace.steps.forEach { step ->
                                    val phaseColor = when (step.phase) {
                                        "PLAN" -> SapphireBright
                                        "ACT" -> AmberWarn
                                        "OBSERVE" -> if (step.succeeded) EmeraldOk else RoseDeny
                                        else -> TextSecondary
                                    }
                                    Text(
                                        text = "${step.index}. [${step.phase}${if (step.isRetry) ":RETRY" else ""}] ${step.detail}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = phaseColor,
                                        modifier = Modifier.padding(vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Natural English Coaching Tip
                message.coachingTip?.let { tip ->
                    if (!tip.naturalPhrase.isNullOrBlank() || !tip.tip.isNullOrBlank()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = GraphiteSurface,
                            border = BorderStroke(1.dp, SapphirePulse.copy(alpha = 0.35f))
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "NATURAL ENGLISH TIP",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SapphireBright,
                                    fontWeight = FontWeight.Bold
                                )
                                if (!tip.naturalPhrase.isNullOrBlank()) {
                                    Text(
                                        text = "\"${tip.naturalPhrase}\"",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = EmeraldOk,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                                if (!tip.tip.isNullOrBlank()) {
                                    Text(
                                        text = tip.tip,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Interactive Breathing Guide
                if (message.showBreathingGuide) {
                    Spacer(modifier = Modifier.height(10.dp))
                    BreathingGuide()
                }

                // Real-Time Web Search Grounding Links with [1]/[2] citation indices
                if (message.groundingLinks.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "SOURCES",
                        style = MaterialTheme.typography.labelSmall,
                        color = SapphireBright
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        message.groundingLinks.forEachIndexed { idx, link ->
                            val badgeNum = if (link.citationIndex > 0) link.citationIndex else (idx + 1)
                            AssistChip(
                                onClick = {
                                    val parsed = runCatching { Uri.parse(link.uri.trim()) }.getOrNull()
                                    val scheme = parsed?.scheme?.lowercase(Locale.US)
                                    if (parsed != null && (scheme == "https" || scheme == "http") && !parsed.host.isNullOrBlank()) {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, parsed))
                                        }
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = "Open source $badgeNum",
                                        modifier = Modifier.size(14.dp)
                                    )
                                },
                                label = {
                                    Text(
                                        text = "[$badgeNum] ${link.title.take(30)}",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                    }
                }

                // Permission-Gated Device Action Card (Authorize Once / Always Allow / Deny)
                message.pendingAction?.let { action ->
                    Spacer(modifier = Modifier.height(10.dp))
                    var phoneInput by remember(action.id) { mutableStateOf(action.targetValue) }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = GraphiteSurface,
                        border = BorderStroke(
                            1.dp,
                            when (action.status) {
                                ActionStatus.PENDING -> AmberWarn.copy(alpha = 0.65f)
                                ActionStatus.APPROVED -> EmeraldOk.copy(alpha = 0.65f)
                                else -> RoseDeny.copy(alpha = 0.55f)
                            }
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = action.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = action.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                modifier = Modifier.padding(top = 2.dp)
                            )

                            if (action.status == ActionStatus.PENDING) {
                                if (action.type == DeviceActionType.DIAL_CONTACT && action.targetValue.isBlank()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = phoneInput,
                                        onValueChange = { phoneInput = it },
                                        label = { Text("Enter digits to dial") },
                                        singleLine = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("dial_phone_override_input")
                                    )
                                }

                                Spacer(modifier = Modifier.height(10.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Button(
                                        onClick = { onAuthorizeOnce(message.id, phoneInput.takeIf { it.isNotBlank() }) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = EmeraldOk,
                                            contentColor = ObsidianVoid
                                        ),
                                        modifier = Modifier.testTag("authorize_once_button")
                                    ) {
                                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Authorize Once")
                                    }
                                    OutlinedButton(
                                        onClick = { onAlwaysAllow(message.id, phoneInput.takeIf { it.isNotBlank() }) },
                                        border = BorderStroke(1.dp, SapphirePulse),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SapphirePulse),
                                        modifier = Modifier.testTag("always_allow_button")
                                    ) {
                                        Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Always Allow")
                                    }
                                    OutlinedButton(
                                        onClick = { onDeny(message.id) },
                                        border = BorderStroke(1.dp, RoseDeny),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseDeny),
                                        modifier = Modifier.testTag("deny_action_button")
                                    ) {
                                        Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Deny")
                                    }
                                }
                            } else {
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "STATUS: ${action.status.name}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (action.status == ActionStatus.APPROVED) EmeraldOk else RoseDeny,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (action.status == ActionStatus.APPROVED) {
                                        if (action.type == DeviceActionType.DIAL_CONTACT && action.targetValue.isNotBlank()) {
                                            val validDigits = IntentEngine.validatePhoneNumber(action.targetValue)
                                            if (validDigits != null) {
                                                TextButton(onClick = {
                                                    runCatching {
                                                        context.startActivity(
                                                            Intent(Intent.ACTION_DIAL, Uri.parse("tel:$validDigits"))
                                                        )
                                                    }
                                                }) {
                                                    Icon(Icons.Filled.Call, contentDescription = "Open dialer", modifier = Modifier.size(16.dp))
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Open Dialer")
                                                }
                                            }
                                        } else if (action.type == DeviceActionType.OPEN_APP && action.targetValue.startsWith("https://", ignoreCase = true)) {
                                            TextButton(onClick = {
                                                val parsed = runCatching { Uri.parse(action.targetValue.trim()) }.getOrNull()
                                                if (parsed != null && parsed.scheme.equals("https", ignoreCase = true) && !parsed.host.isNullOrBlank()) {
                                                    runCatching {
                                                        context.startActivity(
                                                            Intent(Intent.ACTION_VIEW, parsed)
                                                        )
                                                    }
                                                }
                                            }) {
                                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Launch app", modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Launch")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun renderCleanStyledText(
    raw: String,
    highlightColor: androidx.compose.ui.graphics.Color
): androidx.compose.ui.text.AnnotatedString {
    return androidx.compose.ui.text.buildAnnotatedString {
        val cleaned = raw
            .replace(Regex("^#{1,4}\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("```[a-zA-Z0-9_+#-]*\\n?"), "")
        val styleRegex = Regex("\\*\\*(.+?)\\*\\*|(?<!\\*)\\*(?!\\s)([^*\\n]+?)(?<!\\s)\\*(?!\\*)")
        var lastIndex = 0
        for (match in styleRegex.findAll(cleaned)) {
            if (match.range.first > lastIndex) {
                append(cleaned.substring(lastIndex, match.range.first).replace("`", ""))
            }
            if (match.groups[1] != null) {
                pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.SemiBold, color = highlightColor))
                append(match.groupValues[1].replace("`", ""))
                pop()
            } else if (match.groups[2] != null) {
                pushStyle(androidx.compose.ui.text.SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic))
                append(match.groupValues[2].replace("`", ""))
                pop()
            }
            lastIndex = match.range.last + 1
        }
        if (lastIndex < cleaned.length) {
            append(cleaned.substring(lastIndex).replace("`", ""))
        }
    }
}
