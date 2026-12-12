package com.abdownloadmanager.android.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.ui.myColors

internal enum class GlassSurface {
    Panel, Drawer, Control, Row, Preview
}

@Composable
internal fun Modifier.hyperGetGlass(
    radius: Dp = 22.dp,
    selected: Boolean = false,
    surface: GlassSurface = GlassSurface.Panel,
): Modifier {
    val colors = myColors
    val light = colors.isLight
    val palette = hyperGetGlassPalettes[colors.id]
    val (base, lens, rim) = when (colors.id) {
        "hyperget_dark" -> Triple(Color(0xFF0D1A2E), Color(0xFF2164BB), Color(0xFF53BFFE))
        "hyperget_light" -> Triple(Color(0xFFE0F4FF), Color(0xFF56B2F2), Color(0xFF14C8F2))
        "dark" -> Triple(Color(0xFF1B293C), Color(0xFF446486), Color(0xFF93B3D7))
        "light" -> Triple(Color(0xFFF0F6FC), Color(0xFFABC3DF), Color(0xFF7FA6CA))
        "obsidian" -> Triple(Color(0xFF111922), Color(0xFF485C72), Color(0xFFB3C2D2))
        "deep_ocean" -> Triple(Color(0xFF052634), Color(0xFF007D9C), Color(0xFF05C9E3))
        "twilight" -> Triple(Color(0xFF211A3E), Color(0xFF6746AA), Color(0xFFB991FA))
        "black" -> Triple(Color(0xFF050608), Color(0xFF222932), Color(0xFF687687))
        "light_gray" -> Triple(Color(0xFFE3EBF4), Color(0xFF9FB3CB), Color(0xFF708DAE))
        else -> palette?.let { Triple(it.base, it.lens, it.rim) }
            ?: Triple(colors.surface, colors.primary, colors.secondary)
    }
    val shape = if (surface == GlassSurface.Drawer) {
        RoundedCornerShape(topEnd = radius, bottomEnd = radius)
    } else RoundedCornerShape(radius)
    if (surface == GlassSurface.Row || surface == GlassSurface.Control) {
        // Lists and small controls don't need the full panel's paths, reflection
        // shaders or clipped glow passes. Only the outline and one fill.
        val midnight = colors.id == "hyperget_dark"
        val foundation = if (midnight) Color(0xFF121E28) else base
        val highlight = if (midnight) Color(0xFF84F4BC) else rim
        val intensity = when {
            selected -> .20f
            surface == GlassSurface.Control -> .09f
            else -> .036f
        }
        val background = Brush.linearGradient(listOf(
            lerp(foundation, highlight, intensity), foundation, lerp(foundation, lens, intensity * .55f)))
        val line = if (selected) highlight.copy(alpha = .66f) else colors.onSurface.copy(alpha = .095f)
        return clip(shape).background(background).border(1.dp, line, shape)
    }
    return clip(shape).drawWithCache {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val r = radius.toPx().coerceAtMost(minOf(w, h) / 2f)
        val outline = shape.createOutline(size, layoutDirection, this)
        val mirrorDrawer = layoutDirection == LayoutDirection.Rtl
        val contrast = if (light) Color.White else if (palette != null) colors.background else Color(0xFF050D1B)
        val separation = if (selected) .63f else .43f
        val baseCoat = Brush.linearGradient(
            listOf(
                lerp(base, lens, if (selected) .28f else .14f),
                lerp(base, contrast, .30f),
                base,
            ), start = Offset.Zero, end = Offset(w, h),
        )
        val topGlow = Brush.radialGradient(
            listOf(lens.copy(alpha = separation), lens.copy(alpha = separation * .19f), Color.Transparent),
            center = Offset(w * .16f, 0f), radius = maxOf(w * .62f, h * .40f, 1f),
        )
        val lowerGlow = Brush.radialGradient(
            listOf(rim.copy(alpha = separation * .56f), lens.copy(alpha = separation * .29f), Color.Transparent),
            center = Offset(w * .96f, h), radius = maxOf(w * .57f, h * .29f, 1f),
        )
        val waveStart = if (surface == GlassSurface.Drawer) .14f else .51f
        val waveDepth = when (surface) {
            GlassSurface.Drawer -> .09f
            GlassSurface.Preview -> .44f
            else -> .22f
        }
        val waveEdge = Path().apply {
            moveTo(w * waveStart, 0f)
            cubicTo(w * .66f, 0f, w * .69f, h * waveDepth * .86f, w, h * waveDepth)
        }
        val wave = Path().apply {
            addPath(waveEdge)
            lineTo(w, 0f)
            close()
        }
        val waveWash = Brush.radialGradient(
            listOf(rim.copy(alpha = if (light) .41f else .47f), lens.copy(alpha = .16f), Color.Transparent),
            center = Offset(w * .73f, h * waveDepth * .42f), radius = maxOf(w * .36f, h * .21f, 1f),
        )
        val waveReflection = Brush.horizontalGradient(
            waveStart to Color.Transparent,
            .67f to lens.copy(alpha = .27f),
            .79f to rim.copy(alpha = if (light) .42f else .78f),
            1f to rim.copy(alpha = .04f),
            endX = w,
        )
        val drawerCurve = Path().apply {
            moveTo(0f, h * .95f)
            cubicTo(w * .31f, h * .96f, w * .55f, h * .89f, w, h * .86f)
        }
        val drawerSheet = Path().apply {
            addPath(drawerCurve)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        val drawerRefraction = Brush.radialGradient(
            listOf(lens.copy(alpha = .66f), rim.copy(alpha = .20f), Color.Transparent),
            center = Offset(w * .68f, h * .875f), radius = maxOf(w * .72f, h * .14f, 1f),
        )
        val drawerReflection = Brush.horizontalGradient(
            0f to Color.Transparent,
            .40f to lens.copy(alpha = .25f),
            .72f to rim.copy(alpha = if (light) .46f else .88f),
            1f to rim.copy(alpha = .22f),
            endX = w,
        )
        val edge = Brush.linearGradient(
            listOf(rim.copy(alpha = .95f), lens.copy(alpha = separation),
                rim.copy(alpha = .38f), rim.copy(alpha = .88f)),
            start = Offset.Zero, end = Offset(w, h),
        )
        val reflection = Brush.radialGradient(
            listOf(Color.White.copy(alpha = if (light) .76f else .52f), rim.copy(alpha = .17f), Color.Transparent),
            center = Offset(w * .78f, h), radius = maxOf(w * .31f, h * .16f, 1f),
        )
        val px = 1.dp.toPx()
        onDrawBehind {
            drawRect(baseCoat)
            run {
                drawRect(topGlow)
                drawRect(lowerGlow)
                if (surface != GlassSurface.Control && surface != GlassSurface.Row) {
                    drawRect(waveWash, alpha = .20f)
                    drawPath(wave, waveWash, alpha = .64f)
                    drawPath(waveEdge, brush = waveReflection, alpha = .16f, style = Stroke(px * 6))
                    drawPath(waveEdge, brush = waveReflection, style = Stroke(px * .9f))
                    clipPath(wave) {
                        drawPath(waveEdge, brush = waveWash, alpha = .38f, style = Stroke(px * 5))
                    }
                }
            }
            if (surface == GlassSurface.Drawer) {
                withTransform({
                    if (mirrorDrawer) scale(-1f, 1f)
                }) {
                    drawRect(drawerRefraction, alpha = .54f)
                    drawPath(drawerSheet, drawerRefraction, alpha = .68f)
                    drawPath(drawerCurve, brush = drawerReflection, alpha = .18f, style = Stroke(px * 8))
                    drawPath(drawerCurve, brush = drawerReflection, style = Stroke(px))
                }
            }
            drawOutline(outline, edge, style = Stroke(px * 2))
            if (surface != GlassSurface.Drawer && w > px * 4 && h > px * 4) {
                drawRoundRect(reflection, topLeft = Offset(px, px), size = Size(w - px * 2, h - px * 2),
                    cornerRadius = CornerRadius((r - px).coerceAtLeast(0f)), style = Stroke(px * 2))
            }
        }
    }
}

@Composable
internal fun Modifier.hyperGetBackdrop(): Modifier {
    val colors = myColors
    val midnight = colors.id == "hyperget_dark"
    val palette = hyperGetGlassPalettes[colors.id]
    val base = if (midnight) Color(0xFF050E23) else colors.background
    val lens = if (midnight) Color(0xFF154BD1) else palette?.lens ?: colors.primary
    val rim = if (midnight) Color(0xFF00D4F4) else palette?.rim ?: colors.secondary
    val strength = if (colors.isLight) .32f else if (colors.id == "black") .23f else .76f
    return drawWithCache {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val upperCurve = Path().apply {
            moveTo(w * .36f, 0f)
            cubicTo(w * .67f, h * .02f, w * .66f, h * .15f, w, h * .15f)
        }
        val upperSheet = Path().apply {
            addPath(upperCurve)
            lineTo(w, 0f)
            close()
        }
        val lowerCurve = Path().apply {
            moveTo(0f, h * .83f)
            cubicTo(w * .30f, h * .73f, w * .45f, h * .84f, w * .64f, h * .75f)
            cubicTo(w * .78f, h * .68f, w * .84f, h * .64f, w, h * .62f)
        }
        val lowerSheet = Path().apply {
            addPath(lowerCurve)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        val upperWash = Brush.radialGradient(
            listOf(lens.copy(alpha = strength * .62f), lens.copy(alpha = strength * .15f), Color.Transparent),
            center = Offset(w * .73f, h * .094f), radius = maxOf(w * .33f, h * .19f),
        )
        val lowerWash = Brush.radialGradient(
            listOf(lens.copy(alpha = strength * .23f), lens.copy(alpha = strength * .08f), Color.Transparent),
            center = Offset(w * .94f, h * .72f), radius = maxOf(w * .66f, h * .24f),
        )
        val caustic = Brush.radialGradient(
            listOf(rim.copy(alpha = strength * .47f), lens.copy(alpha = strength * .17f), Color.Transparent),
            center = Offset(w * .62f, h * .755f), radius = maxOf(w * .24f, h * .078f),
        )
        val edge = Brush.horizontalGradient(
            .26f to Color.Transparent,
            .45f to lens.copy(alpha = strength * .19f),
            .62f to rim.copy(alpha = strength),
            .82f to lens.copy(alpha = strength * .51f),
            1f to lens.copy(alpha = strength * .14f),
            endX = w,
        )
        onDrawBehind {
            drawRect(base)
            drawRect(lowerWash)
            drawRect(caustic)
            drawRect(upperWash, alpha = .52f)
            drawPath(upperSheet, upperWash, alpha = .34f)
            drawPath(upperCurve, upperWash, style = Stroke(1.4.dp.toPx()))
            drawPath(lowerSheet, lowerWash)
            drawPath(lowerCurve, edge, alpha = .14f, style = Stroke(7.dp.toPx()))
            drawPath(lowerCurve, edge, style = Stroke(.85.dp.toPx()))
        }
    }
}
