package com.abdownloadmanager.android.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import kotlin.math.PI
import kotlin.math.sin
import androidx.compose.ui.graphics.lerp

// Port of the Windows renderer at 97556dd; share a single draw-phase clock per screen.
private val LocalLiquidAnimationPhase = compositionLocalOf<State<Float>> { mutableStateOf(0f) }
private val referenceLiquidColors = listOf(
    Color(0xFF122AEF), Color(0xFF143CF5), Color(0xFF0766FC),
    Color(0xFF0795FB), Color(0xFF00C5F5), Color(0xFF00DFEB),
)

@Composable
internal fun LiquidProgressClock(active: Boolean, content: @Composable () -> Unit) {
    val phase = if (active) {
        rememberInfiniteTransition(label = "liquid-screen").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(12000, easing = LinearEasing)),
            label = "liquid-phase",
        )
    } else remember { mutableStateOf(0f) }
    CompositionLocalProvider(LocalLiquidAnimationPhase provides phase, content = content)
}

@Composable
internal fun ActiveLiquidProgress(progress: Float?, modifier: Modifier, compact: Boolean, active: Boolean = true, completed: Boolean = false) {
    val colors = myColors
    val palette = when (colors.id) {
        "hyperget_dark" -> referenceLiquidColors
        else -> listOf(colors.primaryVariant, colors.primary, lerp(colors.primary, colors.secondary, 0.4f), colors.secondary)
    }
    LiquidProgressTrack(
        progress = progress,
        colors = if (active || completed) palette else palette.map { lerp(it, colors.surface, 0.58f) },
        active = active,
        modifier = modifier,
        bubbleCount = if (compact) 2 else 3,
        compact = compact,
        unfilledTrackColor = myColors.surface,
        outlineColor = myColors.onSurface.copy(alpha = 0.14f),
    )
}

@Composable
internal fun LiquidProgressTrack(
    progress: Float?,
    colors: List<Color>,
    active: Boolean,
    modifier: Modifier,
    bubbleCount: Int,
    compact: Boolean = false,
    showCompletionIcon: Boolean = false,
    // A dark Home table must not inherit the light dialog's white/ice track.
    // Only the unfilled channel/outline varies; fluid waves stay identical.
    unfilledTrackColor: Color? = null,
    outlineColor: Color? = null,
) {
    // Downloaded bytes, not the animation phase, determine the filled width.
    val animatedProgress = animateFloatAsState(
        targetValue = progress?.coerceIn(0f, 1f) ?: 0f,
        animationSpec = tween(700, easing = LinearEasing),
    )
    val sharedPhase = LocalLiquidAnimationPhase.current
    val trackShape = if (compact) RoundedCornerShape(4.dp) else CircleShape
    // The approved light window retains its existing pale glass channel.
    // Home passes theme.surface so the unfilled portion is navy on dark mode,
    // rather than a white rectangle sitting alongside the blue liquid.
    val trackBrush = unfilledTrackColor?.let { SolidColor(it) }
        ?: Brush.horizontalGradient(listOf(Color(0xFFEAF0F7), Color(0xFFDDE5F0)))

    Box(
        modifier
            .clip(trackShape)
            .background(trackBrush)
            .border(if (compact) 0.75.dp else 1.dp, outlineColor ?: Color(0xFFBFCAD9), trackShape)
    ) {
        Spacer(
            Modifier.fillMaxSize().drawWithCache {
                // All brushes and mutable paths are created on cache invalidation,
                // not on each phase tick. All tracks share the outer animation clock.
                val liquidBrush = Brush.horizontalGradient(
                    colors = colors,
                    startX = 0f,
                    endX = size.width.coerceAtLeast(1f),
                )
                val glassTop = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.48f),
                        Color.White.copy(alpha = 0.11f),
                        Color.Transparent,
                    ),
                    startY = 0f,
                    endY = size.height * 0.34f,
                )
                val glassDepth = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color(0xFF06265C).copy(alpha = 0.24f)),
                    startY = size.height * 0.4f,
                    endY = size.height,
                )
                val fillClip = Path()
                val surfaceWave = Path()
                val secondaryWave = Path()

                onDrawBehind {
                    if (size.width <= 0f || size.height <= 0f || (progress == null && !active)) {
                        return@onDrawBehind
                    }
                    val phase = if (active) sharedPhase.value else 0.34f
                    val fraction = if (progress == null) {
                        // An unknown-size transfer uses a traveling capsule.
                        // Known-size transfers never use this animation for progress.
                        0.32f
                    } else animatedProgress.value.coerceIn(0f, 1f)
                    val fillWidth = size.width * fraction
                    if (fillWidth <= 0f) return@onDrawBehind

                    val radius = (if (compact) 4.dp.toPx() else size.height / 2f)
                        .coerceAtMost(fillWidth / 2f)
                    val startX = if (progress == null) {
                        (size.width - fillWidth) * phase.coerceIn(0f, 1f)
                    } else 0f
                    val finishX = startX + fillWidth
                    fillClip.reset()
                    fillClip.addRoundRect(
                        RoundRect(startX, 0f, finishX, size.height, CornerRadius(radius))
                    )
                    clipPath(fillClip) {
                        // Scale a stable cached horizontal shader so cyan appears
                        // at the actual fluid front even at low completion percentages.
                        withTransform({
                            translate(left = startX, top = 0f)
                            scale(scaleX = fraction, scaleY = 1f, pivot = Offset.Zero)
                        }) {
                            drawRect(brush = liquidBrush, size = Size(size.width, size.height))
                        }
                        drawRect(brush = glassDepth)
                        drawRect(brush = glassTop)

                        // Two traveling crests inside the fluid, matching the
                        // brighter rolling surface visible in the approved image.
                        // The geometry is clipped to the real downloaded fraction.
                        surfaceWave.reset()
                        surfaceWave.moveTo(startX, 0f)
                        surfaceWave.lineTo(finishX, 0f)
                        for (step in 24 downTo 0) {
                            val x = startX + fillWidth * step / 24f
                            val angle = (step / 24f * PI * 2.0 + phase * PI * 2.0)
                            val y = size.height * (0.19f + sin(angle).toFloat() * 0.09f)
                            surfaceWave.lineTo(x, y)
                        }
                        surfaceWave.close()
                        drawPath(surfaceWave, color = Color.White.copy(alpha = 0.20f))

                        secondaryWave.reset()
                        secondaryWave.moveTo(startX, 0f)
                        secondaryWave.lineTo(finishX, 0f)
                        for (step in 24 downTo 0) {
                            val x = startX + fillWidth * step / 24f
                            val angle = (step / 24f * PI * 2.0 - phase * PI * 2.0)
                            val y = size.height * (0.27f + sin(angle).toFloat() * 0.08f)
                            secondaryWave.lineTo(x, y)
                        }
                        secondaryWave.close()
                        drawPath(secondaryWave, color = Color(0xFFB3FFFF).copy(alpha = 0.15f))

                        // Keep completed/paused parts still and uncluttered. Bubble
                        // density follows the actual filled width, so a narrow part
                        // never receives the same number as the full-size track.
                        if (fillWidth > size.height * 1.1f) {
                            val visibleBubbleCount = bubbleCount.coerceAtMost(
                                (fillWidth / (size.height * if (compact) 0.50f else 0.60f))
                                    .toInt().coerceAtLeast(0)
                            )
                            repeat(visibleBubbleCount) { index ->
                                // Golden-ratio spacing avoids obvious rows or clumps.
                                // The small sinusoidal drift is continuous at phase wrap.
                                val drift = (
                                    index * 0.618034f + 0.13f +
                                        sin(phase.toDouble() * PI * 2.0 + index).toFloat() * 0.018f
                                ) % 1f
                                val lift = (index * 0.371f + phase * (0.58f + index % 3 * 0.13f)) % 1f
                                val bubbleRadius = size.height * (0.13f + (index % 3) * 0.026f)
                                val center = Offset(
                                    x = startX + fillWidth * (0.08f + drift * 0.84f),
                                    y = size.height * (0.88f - lift * 0.74f),
                                )
                                drawCircle(Color.White.copy(alpha = 0.11f), bubbleRadius * 1.6f, center)
                                drawCircle(Color(0xFFB1F9FF).copy(alpha = 0.12f), bubbleRadius * 0.95f, center)
                                drawCircle(
                                    color = Color.White.copy(alpha = if (index % 3 == 0) 0.66f else 0.43f),
                                    radius = bubbleRadius,
                                    center = center,
                                    style = Stroke(width = (bubbleRadius * 0.13f).coerceAtLeast(0.6f)),
                                )
                                drawCircle(
                                    color = Color.White.copy(alpha = 0.86f),
                                    radius = bubbleRadius * 0.11f,
                                    center = Offset(center.x - bubbleRadius * 0.31f, center.y - bubbleRadius * 0.33f),
                                )
                            }
                        }
                    }
                    // A thin glass edge helps the fluid stand out on light backgrounds.
                    drawRoundRect(
                        color = Color.White.copy(alpha = if (active) 0.48f else 0.22f),
                        topLeft = Offset(startX, 0f),
                        size = Size(fillWidth, size.height),
                        cornerRadius = CornerRadius(radius),
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
            }
        )

        if (showCompletionIcon && progress != null && progress >= 1f) {
            MyIcon(
                MyIcons.check,
                null,
                Modifier
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(myColors.onBackground)
                    .padding(1.dp)
                    .fillMaxHeight()
                    .align(Alignment.CenterEnd),
                tint = myColors.background,
            )
        }
    }
}

