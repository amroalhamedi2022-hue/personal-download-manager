package com.abdownloadmanager.android.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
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
import ir.amirab.downloader.monitor.CompletedDownloadItemState
import ir.amirab.downloader.monitor.IDownloadItemState
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import ir.amirab.downloader.monitor.UiPart
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.sin

// Shared clock for active liquid tracks.
private const val LiquidCycleNanos = 12_000_000_000.0
private val LocalLiquidAnimationPhase = compositionLocalOf<State<Float>> { mutableFloatStateOf(0f) }
private val referenceLiquidColors = listOf(
    Color(0xFF096C92), Color(0xFF0D9AB1), Color(0xFF15BBA7),
    Color(0xFF47DFA4), Color(0xFF94F89F),
)

internal fun IDownloadItemState.downloadFraction(): Float? = when (this) {
    is CompletedDownloadItemState -> 1f
    is ProcessingDownloadItemState -> bytesFraction(progress, contentLength)
}

internal fun UiPart.downloadFraction(): Float? = bytesFraction(howMuchProceed, length)

private fun bytesFraction(downloaded: Long, total: Long?): Float? {
    if (total == null || total <= 0L) return null
    return (downloaded.toDouble() / total).coerceIn(0.0, 1.0).toFloat()
}

@Composable
internal fun LiquidProgressClock(active: Boolean, content: @Composable () -> Unit) {
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        val durationScale = coroutineContext[MotionDurationScale]
        if (durationScale?.scaleFactor == 0f) return@LaunchedEffect
        var previous = withFrameNanos { it }
        while (true) {
            // Pace only the decorative wave. Touch, scrolling, and progress
            // interpolation still use the device display clock.
            kotlinx.coroutines.delay(24L)
            if (durationScale?.scaleFactor == 0f) break
            withFrameNanos { now ->
                val scale = durationScale?.scaleFactor ?: 1f
                if (scale > 0f) {
                    val elapsed = (now - previous) / (LiquidCycleNanos * scale)
                    phase.floatValue = ((phase.floatValue + elapsed) % 1.0).toFloat()
                }
                previous = now
            }
        }
    }
    CompositionLocalProvider(LocalLiquidAnimationPhase provides phase, content = content)
}

// Instance-local draw state preserves a connection's wave even if its neighbours are still active.
private class TrackPhase {
    private var lastClock: Float? = null
    private var value = 0f

    fun sample(clock: Float?): Float {
        val previous = lastClock
        if (clock != null && previous != null) {
            value = (value + (clock - previous + 1f) % 1f) % 1f
        }
        lastClock = clock
        return value
    }
}

@Composable
internal fun ActiveLiquidProgress(progress: Float?, modifier: Modifier, compact: Boolean, active: Boolean = true, completed: Boolean = false,
) {
    val colors = myColors
    val glass = hyperGetGlassPalettes[colors.id]
    val palette = when (colors.id) {
        "hyperget_dark" -> referenceLiquidColors
        else -> glass?.liquid ?: listOf(colors.primaryVariant, colors.primary, lerp(colors.primary, colors.secondary, 0.4f), colors.secondary)
    }
    LiquidProgressTrack(
        progress = progress,
        colors = palette,
        mutedColors = if (colors.id == "hyperget_dark") {
            listOf(Color(0xFF183252), Color(0xFF203C62), Color(0xFF2A4E79), Color(0xFF4B82B4))
        } else palette.map { lerp(it, colors.surface, 0.58f) },
        vivid = active || completed,
        active = active,
        modifier = modifier,
        bubbleCount = if (compact) 2 else 3,
        compact = compact,
        unfilledTrackColor = colors.surface,
        outlineColor = colors.onSurface.copy(alpha = 0.14f),
        glint = glass?.glint,
    )
}

@Composable
internal fun LiquidProgressTrack(
    progress: Float?,
    colors: List<Color>,
    mutedColors: List<Color>,
    vivid: Boolean,
    active: Boolean,
    modifier: Modifier,
    bubbleCount: Int,
    compact: Boolean = false,
    showCompletionIcon: Boolean = false,
    // A dark Home table must not inherit the light dialog's white/ice track.
    // Only the unfilled channel/outline varies; fluid waves stay identical.
    unfilledTrackColor: Color? = null,
    outlineColor: Color? = null,
    glint: Color? = null,
) {
    // Downloaded bytes, not the animation phase, determine the filled width.
    val animatedProgress = animateFloatAsState(
        targetValue = progress?.coerceIn(0f, 1f) ?: 0f,
        animationSpec = tween(700, easing = LinearEasing),
    )
    val brightness = animateFloatAsState(if (vivid) 1f else 0f, tween(260))
    val sharedPhase = LocalLiquidAnimationPhase.current
    val trackPhase = remember { TrackPhase() }
    val trackShape = CircleShape
    // The approved light window retains its existing pale glass channel.
    // Home passes theme.surface so the unfilled portion is navy on dark mode,
    // rather than a white rectangle sitting alongside the blue liquid.
    val channel = unfilledTrackColor ?: Color(0xFFE4EBF5)
    val trackBrush = Brush.verticalGradient(
        listOf(lerp(channel, Color.White, .055f), channel, lerp(channel, Color.White, .045f)),
    )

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
                val gradientEnd = size.width.coerceAtLeast(1f)
                val liquidBrush = Brush.horizontalGradient(colors, startX = 0f, endX = gradientEnd)
                val mutedBrush = Brush.horizontalGradient(mutedColors, startX = 0f, endX = gradientEnd)
                val liquidRim = if (glint == null) Color(0xFFA5DFFF) else lerp(glint, colors.last(), .22f)
                val liquidShade = if (glint == null) Color(0xFF021C61) else lerp(colors.first(), Color.Black, .50f)
                val liquidReflection = glint ?: Color(0xFFBDFAFF)
                val glassTop = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = .70f),
                    .18f to Color.White.copy(alpha = .21f),
                    .55f to Color.Transparent,
                    1f to Color.Transparent,
                    endY = size.height.coerceAtLeast(1f),
                )
                val glassDepth = Brush.verticalGradient(
                    0f to Color.Transparent,
                    .47f to Color.Transparent,
                    .92f to liquidShade.copy(alpha = .24f),
                    1f to (glint ?: Color(0xFF68C9FF)).copy(alpha = .24f),
                    endY = size.height.coerceAtLeast(1f),
                )
                val reflection = Brush.verticalGradient(
                    listOf(liquidReflection.copy(alpha = .38f), (glint ?: Color(0xFF62C6FF)).copy(alpha = .08f), Color.Transparent),
                    endY = size.height.coerceAtLeast(1f),
                )
                val bubble = Brush.radialGradient(
                    listOf((glint ?: Color(0xFFCCF9FF)).copy(alpha = .82f),
                        (if (glint == null) Color(0xFF8BCDFF) else lerp(glint, colors.last(), .30f)).copy(alpha = .52f),
                        (if (glint == null) Color(0xFF5899D9) else colors.first()).copy(alpha = .20f)),
                    center = Offset(-.28f, -.38f), radius = 1.55f,
                )
                val fillClip = Path()
                val surfaceWave = Path()
                val secondaryWave = Path()

                onDrawBehind {
                    if (size.width <= 0f || size.height <= 0f || (progress == null && !active)) {
                        return@onDrawBehind
                    }
                    val phase = trackPhase.sample(if (active) sharedPhase.value else null)
                    val light = brightness.value
                    val fraction = if (progress == null) {
                        // An unknown-size transfer uses a traveling capsule.
                        // Known-size transfers never use this animation for progress.
                        0.32f
                    } else if (active || vivid) animatedProgress.value.coerceIn(0f, 1f) else progress.coerceIn(0f, 1f)
                    val fillWidth = size.width * fraction
                    if (fillWidth <= 0f) return@onDrawBehind

                    val radius = (size.height / 2f)
                        .coerceAtMost(fillWidth / 2f)
                    val startX = if (progress == null) {
                        (size.width - fillWidth) * ((1f - kotlin.math.cos(phase * 2 * PI).toFloat()) / 2f)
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
                            if (light < 1f) drawRect(brush = mutedBrush)
                            if (light > 0f) drawRect(brush = liquidBrush, alpha = light)
                        }
                        drawRect(brush = glassDepth)
                        drawRect(brush = glassTop)

                        val angle = phase * 2.0 * PI
                        val crest = sin(angle).toFloat()
                        surfaceWave.reset()
                        surfaceWave.moveTo(startX, 0f)
                        surfaceWave.lineTo(finishX, 0f)
                        surfaceWave.lineTo(finishX, size.height * (.13f + crest * .10f))
                        surfaceWave.cubicTo(
                            startX + fillWidth * .76f, size.height * (.06f - crest * .16f),
                            startX + fillWidth * .71f, size.height * (.86f - crest * .14f),
                            startX + fillWidth * .45f, size.height * (.62f + crest * .10f),
                        )
                        surfaceWave.cubicTo(
                            startX + fillWidth * .24f, size.height * (.46f + crest * .12f),
                            startX + fillWidth * .16f, size.height * (.08f - crest * .10f),
                            startX, size.height * (.12f + crest * .10f),
                        )
                        surfaceWave.close()
                        drawPath(surfaceWave, reflection, alpha = .53f + .47f * light)

                        secondaryWave.reset()
                        secondaryWave.moveTo(startX, size.height * .69f)
                        secondaryWave.cubicTo(startX + fillWidth * .36f, size.height * (.93f - crest * .12f),
                            startX + fillWidth * .63f, size.height * (.53f + crest * .14f),
                            finishX, size.height * .72f)
                        drawPath(secondaryWave, (glint ?: Color(0xFF55D8FF)).copy(alpha = .10f + .16f * light),
                            style = Stroke(width = size.height * .07f))

                        if (fillWidth > size.height * 1.1f) {
                            val visibleBubbleCount = bubbleCount.coerceAtMost((fillWidth / size.height).toInt())
                            for (index in 0 until visibleBubbleCount) {
                                val drift = sin(angle + index * 2.1).toFloat()
                                val x = startX + fillWidth * ((index + .68f) / visibleBubbleCount + drift * .025f)
                                val y = size.height * (.53f + drift * .12f)
                                val radiusInPixels = size.height * (if (compact) .21f else .25f)
                                withTransform({
                                    translate(x, y)
                                    scale(radiusInPixels, radiusInPixels, Offset.Zero)
                                }) {
                                    drawCircle(brush = bubble, radius = 1f, center = Offset.Zero,
                                        alpha = .58f + light * .42f)
                                }
                            }
                        }
                    }
                    // A thin glass edge helps the fluid stand out on light backgrounds.
                    drawRoundRect(
                        color = liquidRim.copy(alpha = .31f + light * .43f),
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

