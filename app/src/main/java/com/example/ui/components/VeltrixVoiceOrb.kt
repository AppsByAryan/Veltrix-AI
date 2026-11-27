package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.domain.model.OrbState
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.VeltrixViolet
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Animated Central Voice Orb for VELTRIX.
 * Visually reacts to all 5 required states:
 * - IDLE: Smooth ambient breathing aura + slow neural ring drift
 * - LISTENING: Reactive concentric acoustic rings + high-energy electric cyan pulse
 * - THINKING: Fast orbital neural constellation rotation + violet-cyan phase shift
 * - SPEAKING: Multi-band harmonic waveform modulation across the orb core
 * - ERROR: High-contrast diagnostic coral/amber pulse
 */
@Composable
fun VeltrixVoiceOrb(
    orbState: OrbState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    orbSize: Dp = 216.dp
) {
    val infiniteTransition = rememberInfiniteTransition(label = "veltrix_orb_transition")

    val primaryPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "primary_phase"
    )

    val orbitalAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbital_angle"
    )

    val breathPulse by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath_pulse"
    )

    val stateScaleMultiplier by animateFloatAsState(
        targetValue = when (orbState) {
            OrbState.IDLE -> 1.0f
            OrbState.LISTENING -> 1.08f
            OrbState.THINKING -> 1.04f
            OrbState.SPEAKING -> 1.10f
            OrbState.ERROR -> 1.02f
        },
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 300f),
        label = "state_scale"
    )

    val corePrimaryColor by animateColorAsState(
        targetValue = when (orbState) {
            OrbState.IDLE -> ElectricCyan
            OrbState.LISTENING -> ElectricCyan
            OrbState.THINKING -> VeltrixViolet
            OrbState.SPEAKING -> ElectricCyan
            OrbState.ERROR -> StatusErrorCoral
        },
        animationSpec = tween(420),
        label = "core_primary_color"
    )

    val coreSecondaryColor by animateColorAsState(
        targetValue = when (orbState) {
            OrbState.IDLE -> VeltrixViolet
            OrbState.LISTENING -> Color(0xFF00FFB2)
            OrbState.THINKING -> ElectricCyan
            OrbState.SPEAKING -> VeltrixViolet
            OrbState.ERROR -> StatusWarningAmber
        },
        animationSpec = tween(420),
        label = "core_secondary_color"
    )

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .size(orbSize)
            .clip(CircleShape)
            .testTag("central_voice_orb")
            .semantics {
                contentDescription =
                    "VELTRIX Voice Orb, current state ${orbState.displayTitle}. ${orbState.statusSubtitle}"
            }
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = ElectricCyan),
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val center = Offset(w / 2f, h / 2f)
            val baseRadius = (minOf(w, h) * 0.30f) * stateScaleMultiplier *
                (0.96f + (breathPulse - 1f) * 0.55f)

            // 1. Ambient outer radial glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        corePrimaryColor.copy(alpha = 0.36f),
                        coreSecondaryColor.copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = minOf(w, h) * 0.49f
                ),
                radius = minOf(w, h) * 0.49f,
                center = center
            )

            // 2. State-specific outer acoustic / neural rings
            when (orbState) {
                OrbState.LISTENING -> {
                    for (ringIndex in 1..3) {
                        val waveOffset = ((primaryPhase / (2f * PI.toFloat())) + ringIndex * 0.33f) % 1f
                        val ringRadius = baseRadius * (1.05f + waveOffset * 0.55f)
                        val ringAlpha = (1f - waveOffset) * 0.65f
                        drawCircle(
                            color = corePrimaryColor.copy(alpha = ringAlpha),
                            radius = ringRadius,
                            center = center,
                            style = Stroke(width = 2.6.dp.toPx())
                        )
                    }
                }

                OrbState.THINKING -> {
                    val speededAngle = (orbitalAngle * 2.4f) % 360f
                    rotate(degrees = speededAngle, pivot = center) {
                        drawCircle(
                            brush = Brush.sweepGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    corePrimaryColor,
                                    coreSecondaryColor,
                                    Color.Transparent
                                ),
                                center = center
                            ),
                            radius = baseRadius * 1.32f,
                            center = center,
                            style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                    // Orbital neural nodes
                    val nodeCount = 6
                    for (i in 0 until nodeCount) {
                        val angleRad = (i * (360f / nodeCount) + speededAngle) * (PI / 180.0)
                        val orbitR = baseRadius * 1.24f
                        val nodePos = Offset(
                            x = center.x + (orbitR * cos(angleRad)).toFloat(),
                            y = center.y + (orbitR * sin(angleRad)).toFloat()
                        )
                        drawCircle(
                            color = if (i % 2 == 0) corePrimaryColor else coreSecondaryColor,
                            radius = 4.5.dp.toPx(),
                            center = nodePos
                        )
                    }
                }

                OrbState.SPEAKING -> {
                    // Harmonic multi-point wave contour around core
                    val wavePath = Path()
                    val steps = 72
                    for (i in 0..steps) {
                        val theta = (i.toFloat() / steps) * 2.0 * PI
                        val harmonic = sin(theta * 5.0 + primaryPhase * 3.0) * 0.11f +
                            cos(theta * 3.0 - primaryPhase * 2.0) * 0.07f
                        val r = baseRadius * (1.22f + harmonic.toFloat())
                        val px = center.x + (r * cos(theta)).toFloat()
                        val py = center.y + (r * sin(theta)).toFloat()
                        if (i == 0) wavePath.moveTo(px, py) else wavePath.lineTo(px, py)
                    }
                    wavePath.close()
                    drawPath(
                        path = wavePath,
                        brush = Brush.linearGradient(
                            colors = listOf(corePrimaryColor, coreSecondaryColor)
                        ),
                        style = Stroke(width = 2.8.dp.toPx())
                    )
                }

                OrbState.ERROR -> {
                    drawCircle(
                        color = StatusErrorCoral.copy(alpha = 0.55f),
                        radius = baseRadius * 1.28f * breathPulse,
                        center = center,
                        style = Stroke(width = 3.dp.toPx())
                    )
                }

                OrbState.IDLE -> {
                    rotate(degrees = orbitalAngle, pivot = center) {
                        drawCircle(
                            brush = Brush.sweepGradient(
                                colors = listOf(
                                    corePrimaryColor.copy(alpha = 0.15f),
                                    coreSecondaryColor.copy(alpha = 0.50f),
                                    corePrimaryColor.copy(alpha = 0.15f)
                                ),
                                center = center
                            ),
                            radius = baseRadius * 1.22f,
                            center = center,
                            style = Stroke(width = 1.8.dp.toPx())
                        )
                    }
                }
            }

            // 3. Core Neural Sphere
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        MidnightNavy,
                        MidnightNavy.copy(alpha = 0.92f),
                        coreSecondaryColor.copy(alpha = 0.45f)
                    ),
                    center = center,
                    radius = baseRadius
                ),
                radius = baseRadius,
                center = center
            )

            // 4. Specular rim on core sphere
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(corePrimaryColor, coreSecondaryColor)
                ),
                radius = baseRadius,
                center = center,
                style = Stroke(width = 2.5.dp.toPx())
            )

            // 5. Internal Harmonic Waveform / Neural Emblem inside the Orb
            val barCount = 7
            val spacing = (baseRadius * 1.1f) / (barCount + 1)
            val startX = center.x - (spacing * (barCount - 1) / 2f)

            for (i in 0 until barCount) {
                val normalizedCenterDist = 1f - (kotlin.math.abs(i - 3) / 3.5f)
                val dynamicAmplitude = when (orbState) {
                    OrbState.IDLE -> 0.22f * normalizedCenterDist
                    OrbState.LISTENING ->
                        (0.35f + 0.45f * kotlin.math.abs(sin(primaryPhase * 2.5f + i * 0.7f))) *
                            normalizedCenterDist
                    OrbState.THINKING ->
                        (0.30f + 0.35f * kotlin.math.abs(cos(primaryPhase * 3.0f + i * 0.9f))) *
                            normalizedCenterDist
                    OrbState.SPEAKING ->
                        (0.40f + 0.52f * kotlin.math.abs(sin(primaryPhase * 4.0f + i * 0.6f))) *
                            normalizedCenterDist
                    OrbState.ERROR -> 0.25f
                }

                val barHalfHeight = (baseRadius * dynamicAmplitude).coerceAtLeast(4.dp.toPx())
                val x = startX + i * spacing
                drawLine(
                    brush = Brush.verticalGradient(
                        colors = listOf(corePrimaryColor, coreSecondaryColor)
                    ),
                    start = Offset(x, center.y - barHalfHeight),
                    end = Offset(x, center.y + barHalfHeight),
                    strokeWidth = 4.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }
    }
}
