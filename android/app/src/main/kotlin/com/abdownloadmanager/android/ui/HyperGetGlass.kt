package com.abdownloadmanager.android.ui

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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.ui.myColors

/** Cached static glass layers: no per-card bitmap or animated blur. */
@Composable
internal fun Modifier.hyperGetGlass(radius: Dp = 22.dp, selected: Boolean = false): Modifier {
    val colors = myColors
    val shape = RoundedCornerShape(radius)
    val base = colors.surface
    val accent = colors.primary
    val glow = colors.secondary
    return clip(shape)
        .background(Brush.linearGradient(listOf(lerp(base, accent, if (selected) .22f else .09f), base, lerp(base, colors.background, .3f))))
        .drawWithCache {
            val wave = Path().apply {
                moveTo(size.width * .40f, 0f)
                cubicTo(size.width * .72f, 0f, size.width * .68f, size.height * .43f, size.width, size.height * .33f)
                lineTo(size.width, 0f)
                close()
            }
            val shine = Brush.linearGradient(listOf(accent.copy(alpha = .03f), accent.copy(alpha = if (selected) .30f else .17f), glow.copy(alpha = .03f)),
                start = Offset(size.width * .4f, 0f), end = Offset(size.width, size.height * .5f))
            onDrawBehind { drawPath(wave, shine) }
        }
        .border(1.dp, Brush.linearGradient(listOf(accent.copy(alpha = if (selected) .85f else .42f),
            colors.onSurface.copy(alpha = .08f), glow.copy(alpha = .38f))), shape)
}

@Composable
internal fun Modifier.hyperGetBackdrop(): Modifier {
    val colors = myColors
    return background(colors.background).drawWithCache {
        val wave = Path().apply {
            moveTo(0f, size.height * .78f)
            cubicTo(size.width * .48f, size.height * .92f, size.width * .68f, size.height * .48f, size.width, size.height * .65f)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        val wash = Brush.verticalGradient(listOf(Color.Transparent, colors.primary.copy(alpha = if (colors.isLight) .09f else .18f),
            colors.secondary.copy(alpha = .035f)))
        onDrawBehind { drawPath(wave, wash) }
    }
}
