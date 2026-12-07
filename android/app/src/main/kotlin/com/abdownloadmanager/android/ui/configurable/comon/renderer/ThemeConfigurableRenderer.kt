package com.abdownloadmanager.android.ui.configurable.comon.renderer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import com.abdownloadmanager.android.ui.GlassSurface
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import com.abdownloadmanager.shared.ui.theme.DefaultThemes
import com.abdownloadmanager.shared.ui.theme.ThemeInfo
import com.abdownloadmanager.shared.util.ui.LocalMyColors
import androidx.compose.runtime.CompositionLocalProvider
import com.abdownloadmanager.android.ui.hyperGetGlass
import com.abdownloadmanager.android.ui.ActiveLiquidProgress
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.android.ui.configurable.ConfigTemplate
import com.abdownloadmanager.android.ui.configurable.NextIcon
import com.abdownloadmanager.android.ui.configurable.RenderSpinnerInSheet
import com.abdownloadmanager.android.ui.configurable.TitleAndDescription
import com.abdownloadmanager.shared.ui.configurable.ConfigurableRenderer
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.isConfigEnabled
import com.abdownloadmanager.shared.ui.configurable.item.ThemeConfigurable
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.ui.myColors
import ir.amirab.util.ifThen
import com.abdownloadmanager.resources.Res
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.resources.myStringResource
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

object ThemeConfigurableRenderer : ConfigurableRenderer<ThemeConfigurable> {
    @Composable
    override fun RenderConfigurable(configurable: ThemeConfigurable, configurableUiProps: ConfigurableUiProps) {
        RenderThemeConfig(configurable, configurableUiProps)
    }

    @Composable
    private fun RenderThemeConfig(cfg: ThemeConfigurable, configurableUiProps: ConfigurableUiProps) {
        val value by cfg.stateFlow.collectAsState()
        val setValue = cfg::set
        val enabled = isConfigEnabled()
        var isOpened by remember { mutableStateOf(false) }
        val onDismiss = {
            isOpened = false
        }
        ConfigTemplate(
            modifier = configurableUiProps.modifier
                .clickable(enabled = enabled) {
                    isOpened = true
                }
                .padding(configurableUiProps.itemPaddingValues),
            title = {
                TitleAndDescription(cfg)
            },
            value = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.ifThen(!enabled) {
                        alpha(0.5f)
                    }
                ) {
                    ThemePreview(value)
                    Spacer(Modifier.width(16.dp))
                    NextIcon()
                }
            }
        )
        RenderSpinnerInSheet(
            title = cfg.title,
            onDismiss = onDismiss,
            isOpened = isOpened,
            possibleValues = cfg.possibleValues,
            value = value,
            onSelect = {
                setValue(it)
            },
            valueToString = cfg.valueToString,
            glass = true,
            description = Res.string.hyperget_theme_description.asStringSource(),
            render = {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                val wide = maxWidth >= 400.dp
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.ifThen(!enabled) {
                        alpha(0.5f)
                    }
                ) {
                    ThemePreview(it, wide)
                    Spacer(Modifier.width(if (wide) 18.dp else 12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(cfg.describe(it).rememberString(), fontWeight = FontWeight.Medium,
                            fontSize = if (wide) myTextSizes.lg * 1.08f else myTextSizes.base,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val description = when (it.id) {
                            "system" -> Res.string.hyperget_theme_system
                            "hyperget_dark" -> Res.string.hyperget_theme_hyperget_dark
                            "hyperget_light" -> Res.string.hyperget_theme_hyperget_light
                            "dark" -> Res.string.hyperget_theme_dark
                            "light" -> Res.string.hyperget_theme_light
                            "obsidian" -> Res.string.hyperget_theme_obsidian
                            "deep_ocean" -> Res.string.hyperget_theme_deep_ocean
                            "twilight" -> Res.string.hyperget_theme_twilight
                            "black" -> Res.string.hyperget_theme_black
                            "light_gray" -> Res.string.hyperget_theme_light_gray
                            "burgundy" -> Res.string.hyperget_theme_burgundy
                            "sand" -> Res.string.hyperget_theme_sand
                            "sage" -> Res.string.hyperget_theme_sage
                            "slate_blue" -> Res.string.hyperget_theme_slate_blue
                            "lilac_mist" -> Res.string.hyperget_theme_lilac_mist
                            else -> Res.string.hyperget_theme_description
                        }
                        Text(myStringResource(description), fontSize = if (wide) myTextSizes.base else myTextSizes.sm,
                            color = myColors.onSurface.copy(alpha = .78f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                }
            })
    }

}

@Composable
private fun ThemePreview(info: ThemeInfo, wide: Boolean = false) {
    val colors = remember(info.id) { DefaultThemes.getAll().firstOrNull { it.id == info.id } }
    val thumbnail = Modifier.size(if (wide) 134.dp else 88.dp, if (wide) 40.dp else 34.dp)
    if (colors == null) {
        if (info.id == "system") {
            SystemPreview(thumbnail)
        } else {
            Box(thumbnail.clip(RoundedCornerShape(10.dp)).background(info.color))
        }
        return
    }
    CompositionLocalProvider(LocalMyColors provides colors) {
        Row(
            thumbnail.hyperGetGlass(10.dp, surface = GlassSurface.Preview).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            MyIcon(MyIcons.pause, null, Modifier.padding(bottom = 11.dp).size(13.dp), tint = colors.onSurface)
            Spacer(Modifier.width(if (wide) 12.dp else 7.dp))
            ActiveLiquidProgress(.60f, Modifier.weight(1f).padding(bottom = 10.dp).height(5.dp),
                compact = true, active = false, completed = true)
        }
    }
}

@Composable
private fun SystemPreview(modifier: Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, Color(0xFF547297), RoundedCornerShape(10.dp))) {
        val w = size.width
        val h = size.height
        drawRect(Brush.horizontalGradient(listOf(Color(0xFF243D55), Color(0xFF071629))))
        val day = Path().apply {
            moveTo(0f, 0f)
            lineTo(w * .59f, 0f)
            lineTo(w * .47f, h)
            lineTo(0f, h)
            close()
        }
        clipPath(day) { drawRect(Brush.verticalGradient(listOf(Color(0xFF7993AE), Color(0xFF394F6A)))) }
        val sun = Offset(w * .30f, h * .49f)
        val moon = Offset(w * .73f, h * .49f)
        val luminance = Color(0xFFE4EEFF)
        val radius = h * .12f
        drawCircle(luminance, radius, sun)
        for (index in 0 until 8) {
            val angle = index * PI / 4.0
            val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
            drawLine(luminance, sun + direction * (radius * 1.42f), sun + direction * (radius * 1.90f), 1.dp.toPx())
        }
        drawCircle(luminance, radius * 1.55f, moon)
        drawCircle(Color(0xFF0F2035), radius * 1.43f, moon + Offset(radius * .66f, -radius * .49f))
    }
}
