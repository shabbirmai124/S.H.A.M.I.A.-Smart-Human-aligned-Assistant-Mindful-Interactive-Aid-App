package com.shamia.assistant.ui.components

import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.shamia.assistant.model.CoreVisualState
import com.shamia.assistant.ui.theme.AmberWarn
import com.shamia.assistant.ui.theme.DialCavityTone
import com.shamia.assistant.ui.theme.DialGlowMidTone
import com.shamia.assistant.ui.theme.DialPlateTone
import com.shamia.assistant.ui.theme.EmeraldOk
import com.shamia.assistant.ui.theme.OrbitNodeTone
import com.shamia.assistant.ui.theme.SapphireBright
import com.shamia.assistant.ui.theme.SapphirePulse
import com.shamia.assistant.ui.theme.ShamiaSpacing
import com.shamia.assistant.ui.theme.SphereInnerTone
import com.shamia.assistant.ui.theme.SphereMidTone
import com.shamia.assistant.ui.theme.SphereOuterTone
import com.shamia.assistant.ui.theme.TextSecondary
import com.shamia.assistant.ui.theme.ThinkingViolet
import com.shamia.assistant.ui.theme.isLightShamiaTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Voice status dial with lifecycle-aware animation that honors system reduce-motion
 * (`Settings.Global.ANIMATOR_DURATION_SCALE`). Uses centralized theme tokens only.
 */
@Composable
fun QuantumCore(
    coreState: CoreVisualState,
    addressAs: String,
    activeModelName: String,
    compact: Boolean = false,
    onTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var isResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val reduceMotion = remember(context) {
        runCatching {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale <= 0f
        }.getOrDefault(false)
    }

    val shouldAnimate = isResumed && !reduceMotion

    // Violet tertiary is reserved strictly for the active THINKING state.
    val targetAccent = when (coreState) {
        CoreVisualState.AWAITING_PERMISSION -> AmberWarn
        CoreVisualState.THINKING -> ThinkingViolet
        CoreVisualState.SPEAKING -> SapphireBright
        CoreVisualState.LISTENING -> EmeraldOk
        CoreVisualState.IDLE -> SapphirePulse
    }
    val accent by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 220),
        label = "dial_accent"
    )

    val stateLabel = when (coreState) {
        CoreVisualState.IDLE -> "Ready for $addressAs"
        CoreVisualState.LISTENING -> "Listening"
        CoreVisualState.THINKING -> "Thinking"
        CoreVisualState.SPEAKING -> "Speaking"
        CoreVisualState.AWAITING_PERMISSION -> "Awaiting Authorization"
    }

    val outerOrbitAngle: Float
    val midOrbitAngle: Float
    val pulse: Float

    if (shouldAnimate) {
        val infiniteTransition = rememberInfiniteTransition(label = "status_dial")
        outerOrbitAngle = infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = when (coreState) {
                        CoreVisualState.THINKING -> 4200
                        CoreVisualState.LISTENING -> 5600
                        else -> 14000
                    },
                    easing = LinearEasing
                )
            ),
            label = "outer_orbit_angle"
        ).value
        midOrbitAngle = infiniteTransition.animateFloat(
            initialValue = 360f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = when (coreState) {
                        CoreVisualState.LISTENING, CoreVisualState.THINKING -> 3600
                        else -> 9800
                    },
                    easing = LinearEasing
                )
            ),
            label = "mid_orbit_angle"
        ).value
        pulse = infiniteTransition.animateFloat(
            initialValue = 0.94f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = if (coreState == CoreVisualState.LISTENING || coreState == CoreVisualState.SPEAKING) 700 else 2100
                ),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulse"
        ).value
    } else {
        outerOrbitAngle = 0f
        midOrbitAngle = 0f
        pulse = 1f
    }

    val isLight = isLightShamiaTheme
    val dialPlateColor = DialPlateTone
    val cavityColor = DialCavityTone
    val glowMidColor = DialGlowMidTone
    val sphereOuterDark = SphereOuterTone
    val sphereMidDark = SphereMidTone
    val sphereInnerLight = SphereInnerTone
    val orbitNodeColor = if (isLight) accent else OrbitNodeTone

    val orbSize = if (compact) 64.dp else 160.dp

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(orbSize)
                .minimumInteractiveComponentSize()
                .clip(CircleShape)
                .testTag("arc_reactor_button")
                .semantics {
                    contentDescription = "S.H.A.M.I.A. voice status dial. Status: $stateLabel. Double tap to toggle voice input."
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTap()
                    }
                )
        ) {
            Canvas(modifier = Modifier.size(orbSize)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val r = size.minDimension / 2f

                // 1. Ambient radial halo
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            accent.copy(alpha = 0.22f * pulse),
                            glowMidColor,
                            Color.Transparent
                        ),
                        center = center,
                        radius = r
                    ),
                    radius = r,
                    center = center
                )

                // 2. Instrument dial plate + rim
                drawCircle(
                    color = dialPlateColor,
                    radius = r * 0.90f,
                    center = center
                )
                drawCircle(
                    color = accent.copy(alpha = if (isLight) 0.42f else 0.30f),
                    radius = r * 0.90f,
                    center = center,
                    style = Stroke(width = if (compact) 1.2f else 1.8f)
                )

                // 3. 60-tick chronometer bezel
                for (i in 0 until 60) {
                    val deg = i * 6.0
                    val rad = deg * PI / 180.0
                    val isMajor = i % 5 == 0
                    val rStart = r * (if (isMajor) 0.77f else 0.82f)
                    val rEnd = r * 0.865f
                    drawLine(
                        color = accent.copy(alpha = if (isMajor) 0.78f else 0.26f),
                        start = Offset(
                            center.x + (rStart * cos(rad)).toFloat(),
                            center.y + (rStart * sin(rad)).toFloat()
                        ),
                        end = Offset(
                            center.x + (rEnd * cos(rad)).toFloat(),
                            center.y + (rEnd * sin(rad)).toFloat()
                        ),
                        strokeWidth = if (isMajor) (if (compact) 1.8f else 2.6f) else 1f,
                        cap = StrokeCap.Round
                    )
                }

                // 4. Primary rotating orbital arcs + satellite nodes
                rotate(degrees = outerOrbitAngle, pivot = center) {
                    val orbitR = r * 0.67f
                    val arcTopLeft = Offset(center.x - orbitR, center.y - orbitR)
                    val arcSize = Size(orbitR * 2f, orbitR * 2f)

                    drawArc(
                        color = accent.copy(alpha = 0.76f),
                        startAngle = 215f,
                        sweepAngle = 72f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = if (compact) 1.5f else 2.4f, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = accent.copy(alpha = 0.56f),
                        startAngle = 315f,
                        sweepAngle = 58f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = if (compact) 1.4f else 2.2f, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = accent.copy(alpha = 0.76f),
                        startAngle = 38f,
                        sweepAngle = 68f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = if (compact) 1.5f else 2.4f, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = accent.copy(alpha = 0.48f),
                        startAngle = 135f,
                        sweepAngle = 48f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = if (compact) 1.3f else 2.0f, cap = StrokeCap.Round)
                    )

                    val node1Rad = 262.0 * PI / 180.0
                    val node2Rad = 82.0 * PI / 180.0
                    drawCircle(
                        color = orbitNodeColor,
                        radius = if (compact) 2.2f else 3.8f,
                        center = Offset(
                            center.x + (orbitR * cos(node1Rad)).toFloat(),
                            center.y + (orbitR * sin(node1Rad)).toFloat()
                        )
                    )
                    drawCircle(
                        color = accent,
                        radius = if (compact) 2.0f else 3.4f,
                        center = Offset(
                            center.x + (orbitR * cos(node2Rad)).toFloat(),
                            center.y + (orbitR * sin(node2Rad)).toFloat()
                        )
                    )
                }

                // 5. Counter-rotating inner dashed ring
                rotate(degrees = midOrbitAngle, pivot = center) {
                    drawCircle(
                        color = accent.copy(alpha = 0.40f),
                        radius = r * 0.56f,
                        center = center,
                        style = Stroke(
                            width = if (compact) 1.1f else 1.6f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 10f), 0f),
                            cap = StrokeCap.Round
                        )
                    )
                }

                // 6. Inner cavity + aperture ring
                drawCircle(
                    color = cavityColor,
                    radius = r * 0.44f,
                    center = center
                )
                drawCircle(
                    color = accent.copy(alpha = 0.62f),
                    radius = r * 0.44f,
                    center = center,
                    style = Stroke(width = if (compact) 1.4f else 2.2f)
                )

                // 7. Gradient status sphere (single deliberate gradient on the dial)
                val sphereR = r * 0.30f * pulse
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White,
                            sphereInnerLight,
                            accent,
                            sphereMidDark,
                            sphereOuterDark
                        ),
                        center = Offset(center.x - sphereR * 0.14f, center.y - sphereR * 0.16f),
                        radius = sphereR * 1.15f
                    ),
                    radius = sphereR,
                    center = center
                )

                // 8. Specular arc
                val highlightR = sphereR * 0.80f
                drawArc(
                    color = Color.White.copy(alpha = 0.72f),
                    startAngle = 212f,
                    sweepAngle = 116f,
                    useCenter = false,
                    topLeft = Offset(center.x - highlightR, center.y - highlightR),
                    size = Size(highlightR * 2f, highlightR * 2f),
                    style = Stroke(width = if (compact) 1.2f else 2.0f, cap = StrokeCap.Round)
                )
            }
        }

        if (!compact) {
            Spacer(modifier = Modifier.height(ShamiaSpacing.Sm))
            Text(
                text = stateLabel.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = activeModelName,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                modifier = Modifier.padding(top = ShamiaSpacing.Xs)
            )
        }
    }
}
