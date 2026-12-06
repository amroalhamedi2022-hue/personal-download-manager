package com.abdownloadmanager.android.ui.configurable.comon.renderer

import androidx.compose.foundation.background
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.ifThen(!enabled) {
                        alpha(0.5f)
                    }
                ) {
                    ThemePreview(it)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(cfg.describe(it).rememberString(), fontWeight = FontWeight.Medium,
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
                            else -> Res.string.hyperget_theme_description
                        }
                        Text(myStringResource(description), fontSize = myTextSizes.sm,
                            color = myColors.onSurface.copy(alpha = .78f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            })
    }

}

@Composable
private fun ThemePreview(info: ThemeInfo) {
    val colors = DefaultThemes.getAll().firstOrNull { it.id == info.id }
    if (colors == null) {
        Box(Modifier.size(88.dp, 40.dp).clip(RoundedCornerShape(9.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFFE7EEF6), Color(0xFF101D32)))))
        return
    }
    CompositionLocalProvider(LocalMyColors provides colors) {
        Column(Modifier.size(88.dp, 44.dp).hyperGetGlass(9.dp).padding(7.dp)) {
            Box(Modifier.width(27.dp).height(4.dp).clip(RoundedCornerShape(2.dp))
                .background(colors.onSurface.copy(alpha = .75f)))
            Spacer(Modifier.height(6.dp))
            ActiveLiquidProgress(.65f, Modifier.fillMaxWidth().height(9.dp), compact = true, active = false, completed = true)
        }
    }
}
