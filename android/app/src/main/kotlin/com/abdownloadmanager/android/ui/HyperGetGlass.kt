package com.abdownloadmanager.android.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.ui.myColors

/**
 * Reference-derived optical layers: deep base, edge-lit curved sheet,
 * localized radial highlights, inner rim and fine outer specular line.
 * Cached geometry and shaders; no animated blur, bitmap, or per-frame allocation.
 */
@Composable
internal fun Modifier.hyperGetGlass(radius: Dp = 22.dp, selected: Boolean = false): Modifier {
    val c = myColors
    val light = c.isLight
    val accent = c.primary
    val glow = c.secondary
    val signature = c.id == "hyperget_dark"
    val base = if (signature) Color(0xFF0A1930) else c.surface
    val deep = if (signature) Color(0xFF06101F) else lerp(base, c.background, .65f)
    val bright = if (signature) Color(0xFF2465C9) else accent
    val shape = RoundedCornerShape(radius)
    return clip(shape).drawWithCache {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val r = radius.toPx().coerceAtMost(minOf(w,h)/2f)
        val strength = if (selected) 1f else .72f
        val background = Brush.linearGradient(listOf(
            lerp(base, bright, if (selected) .28f else .12f),
            base, deep, lerp(base, bright, .16f)
        ), start = Offset.Zero, end = Offset(w,h))
        val topGlow = Brush.radialGradient(listOf(
            bright.copy(alpha = (if (light) .20f else .62f)*strength),
            bright.copy(alpha = .12f), Color.Transparent
        ), center = Offset(w*.10f, 0f), radius = maxOf(w*.70f,h*.6f,1f))
        val bottomGlow = Brush.radialGradient(listOf(
            glow.copy(alpha = (if (light) .22f else .64f)*strength),
            bright.copy(alpha = .16f), Color.Transparent
        ), center = Offset(w*.94f,h), radius = maxOf(w*.44f,h*.22f,1f))
        val wave = Path().apply {
            moveTo(w*.34f,0f)
            cubicTo(w*.67f,0f,w*.68f,h*.37f,w,h*.42f)
            lineTo(w,0f); close()
        }
        val waveEdge = Path().apply {
            moveTo(w*.34f,0f)
            cubicTo(w*.67f,0f,w*.68f,h*.37f,w,h*.42f)
        }
        val waveWash = Brush.linearGradient(listOf(
            Color.Transparent, bright.copy(alpha = if (light) .16f else .58f),
            glow.copy(alpha = if (light) .08f else .18f), Color.Transparent
        ),start = Offset(w*.30f,0f),end = Offset(w*.99f,h*.46f))
        val edge = Brush.linearGradient(listOf(
            glow.copy(alpha = .88f), accent.copy(alpha = .34f),
            c.onSurface.copy(alpha = .09f), bright.copy(alpha = .42f), glow.copy(alpha = .82f)
        ),start = Offset.Zero,end = Offset(w,h))
        val inner = Brush.verticalGradient(listOf(
            Color.White.copy(alpha = if (light) .75f else .24f), Color.Transparent,
            Color.Transparent, glow.copy(alpha = .23f)
        ),endY = h)
        val specular = Brush.radialGradient(listOf(
            Color.White.copy(alpha = if (light) .70f else .55f), glow.copy(alpha = .15f), Color.Transparent
        ), center = Offset(w*.91f,h),radius = maxOf(w*.23f,h*.18f,1f))
        val px = 1.dp.toPx()
        onDrawBehind {
            drawRect(background)
            drawRect(topGlow)
            drawRect(bottomGlow)
            if (h >= 42.dp.toPx()) {
                drawPath(wave,waveWash)
                drawPath(waveEdge,brush = waveWash,style = Stroke(px))
            }
            if (w > px*4 && h > px*4) {
                drawRoundRect(inner,topLeft = Offset(px*2,px*2),size = Size(w-px*4,h-px*4),
                    cornerRadius = CornerRadius((r-px*2).coerceAtLeast(0f)),style = Stroke(px*1.4f))
                drawRoundRect(edge,topLeft = Offset(px*.5f,px*.5f),size = Size(w-px,h-px),
                    cornerRadius = CornerRadius(r),style = Stroke(px))
                drawRoundRect(specular,topLeft = Offset(px,px),size = Size(w-px*2,h-px*2),
                    cornerRadius = CornerRadius((r-px).coerceAtLeast(0f)),style = Stroke(px*2))
            }
        }
    }
}

@Composable
internal fun Modifier.hyperGetBackdrop(): Modifier {
    val c = myColors
    val signature = c.id == "hyperget_dark"
    val base = if (signature) Color(0xFF040E21) else c.background
    val blue = if (signature) Color(0xFF1558C7) else c.primary
    val aqua = c.secondary
    val intensity = if (c.isLight) .23f else .85f
    return drawWithCache {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val top = Path().apply {
            moveTo(w*.20f,0f); cubicTo(w*.60f,0f,w*.55f,h*.19f,w,h*.17f)
            lineTo(w,0f); close()
        }
        val lower = Path().apply {
            moveTo(0f,h*.79f); cubicTo(w*.51f,h*.94f,w*.59f,h*.63f,w,h*.64f)
            lineTo(w,h); lineTo(0f,h); close()
        }
        val crest = Path().apply {
            moveTo(0f,h*.79f); cubicTo(w*.51f,h*.94f,w*.59f,h*.63f,w,h*.64f)
        }
        val topWash = Brush.radialGradient(listOf(blue.copy(alpha = intensity*.7f),Color.Transparent),
            center = Offset(w*.85f,h*.09f),radius = maxOf(w*.75f,h*.28f))
        val lowerWash = Brush.linearGradient(listOf(blue.copy(alpha = intensity*.65f),
            aqua.copy(alpha = intensity*.44f),base,blue.copy(alpha = intensity*.13f)),
            start = Offset(w,h*.62f),end = Offset(w*.12f,h))
        val halo = Brush.radialGradient(listOf(aqua.copy(alpha = intensity*.32f),blue.copy(alpha = intensity*.15f),Color.Transparent),
            center = Offset(w*.77f,h*.75f),radius = maxOf(w*.55f,h*.15f))
        val crestBrush = Brush.horizontalGradient(listOf(Color.Transparent,blue.copy(alpha = intensity*.72f),
            aqua.copy(alpha = intensity*.8f),Color.Transparent),endX = w)
        onDrawBehind {
            drawRect(base)
            drawPath(top,topWash)
            drawRect(halo)
            drawPath(lower,lowerWash)
            drawPath(crest,brush = crestBrush,style = Stroke(1.dp.toPx()))
        }
    }
}
