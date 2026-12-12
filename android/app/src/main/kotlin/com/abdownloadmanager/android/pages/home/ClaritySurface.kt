package com.abdownloadmanager.android.pages.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.ui.myColors

@Composable
internal fun homeAccent(): Color = when {
    myColors.id == "hyperget_dark" -> Color(0xFF91F9AD)
    myColors.isLight -> myColors.primary
    else -> myColors.secondary
}

@Composable
internal fun Modifier.homeBackground(): Modifier {
    val midnight = myColors.id == "hyperget_dark"
    val base = if (midnight) Color(0xFF080F15) else myColors.background
    val light = if (midnight) Color(0xFF11312C) else lerp(base, homeAccent(), .105f)
    return background(Brush.verticalGradient(0f to light, .44f to base, 1f to base))
}

// A pair of glass ribbons behind the live numbers. No bitmaps, blur layers,
// frame callbacks or progress reads in this drawing modifier.
@Composable
internal fun Modifier.transferSurface(): Modifier {
    val midnight = myColors.id == "hyperget_dark"
    val light = myColors.isLight
    val base = if (midnight) Color(0xFF0B1E23) else myColors.surface
    val mint = homeAccent()
    val aqua = if (midnight) Color(0xFF16CDC3) else myColors.primary
    val shape = RoundedCornerShape(26.dp)
    return clip(shape).border(1.dp, mint.copy(alpha = .24f), shape).drawWithCache {
        val w = size.width
        val h = size.height
        val rtl = layoutDirection == LayoutDirection.Rtl
        val bg = Brush.linearGradient(listOf(lerp(base, mint, .065f), base, lerp(base, aqua, .18f)))
        val lightPool = Brush.radialGradient(listOf(mint.copy(alpha = if (light) .14f else .33f),
            Color.Transparent), Offset(w * .89f, h * .62f), maxOf(w * .37f, 1f))
        val ribbon = Path().apply {
            moveTo(w * .18f, h * 1.15f)
            cubicTo(w * .55f, h * .72f, w * .68f, h * 1.25f, w * 1.06f, h * -.34f)
        }
        val echo = Path().apply {
            moveTo(w * .36f, h * 1.14f)
            cubicTo(w * .73f, h * -.26f, w * .79f, h * 1.22f, w * 1.06f, h * .34f)
        }
        val edge = Brush.horizontalGradient(.24f to Color.Transparent, .66f to aqua.copy(alpha = .35f),
            .85f to mint, .94f to lerp(mint, Color.White, .7f), 1f to mint.copy(alpha = .15f))
        val fine = Stroke(1.dp.toPx())
        val soft = Stroke(6.dp.toPx())
        val broad = Stroke(19.dp.toPx())
        onDrawBehind {
            drawRect(bg)
            withTransform({ if (rtl) scale(-1f, 1f) }) {
                drawRect(lightPool)
                drawPath(echo, edge, .16f, broad)
                drawPath(echo, edge, .48f, fine)
                drawPath(ribbon, edge, .12f, broad)
                drawPath(ribbon, edge, .30f, soft)
                drawPath(ribbon, edge, .95f, fine)
            }
        }
    }
}
