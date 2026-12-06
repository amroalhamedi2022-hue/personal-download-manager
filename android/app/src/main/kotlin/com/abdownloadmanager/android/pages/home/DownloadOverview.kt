package com.abdownloadmanager.android.pages.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.android.ui.GlassSurface
import com.abdownloadmanager.android.ui.hyperGetGlass
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.LocalSizeUnit
import com.abdownloadmanager.shared.util.convertPositiveSizeToHumanReadable
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.monitor.*
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.compose.modifiers.autoMirror

internal data class DownloadOverview(val active: Int, val completed: Int, val downloaded: Long)
internal fun overview(items: List<IDownloadItemState>): DownloadOverview {
    var active = 0
    var completed = 0
    var downloaded = 0L
    for (item in items) {
        val bytes = when (item) {
            is CompletedDownloadItemState -> { completed++; item.contentLength }
            is ProcessingDownloadItemState -> {
                if (item.status == DownloadJobStatus.Downloading) active++
                item.progress
            }
        }.coerceAtLeast(0)
        downloaded += bytes.coerceAtMost(Long.MAX_VALUE - downloaded)
    }
    return DownloadOverview(active, completed, downloaded)
}

@Composable
internal fun DownloadOverviewHeader(
    stats: DownloadOverview,
    tablet: Boolean,
    filterTitle: String,
    onFilterClick: () -> Unit,
) {
    val unit = LocalSizeUnit.current
    val size = remember(stats.downloaded, unit) { convertPositiveSizeToHumanReadable(stats.downloaded, unit, true) }
    val margin = if (tablet) 20.dp else 12.dp
    Column(Modifier.fillMaxWidth().padding(horizontal = margin)) {
        Spacer(Modifier.height(if (tablet) 34.dp else 12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (tablet) 13.dp else 8.dp)) {
            OverviewTile(Modifier.weight(1f), MyIcons.download, stats.active.toString(),
                myStringResource(Res.string.downloading), tablet)
            OverviewTile(Modifier.weight(1f), MyIcons.check, stats.completed.toString(),
                myStringResource(Res.string.hyperget_completed), tablet)
            OverviewTile(Modifier.weight(1f), MyIcons.data, size.rememberString(),
                myStringResource(Res.string.hyperget_total_downloaded), tablet)
        }
        Spacer(Modifier.height(if (tablet) 22.dp else 12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(myStringResource(Res.string.hyperget_downloads_heading),
                fontSize = if (tablet) myTextSizes.x3l else myTextSizes.x2l,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Row(Modifier.clickable(onClick = onFilterClick).heightIn(min = 48.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(filterTitle, fontSize = myTextSizes.base, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = if (tablet) 160.dp else 110.dp))
                Spacer(Modifier.width(7.dp))
                MyIcon(MyIcons.next, null, Modifier.size(15.dp).autoMirror())
            }
        }
        Spacer(Modifier.height(if (tablet) 10.dp else 3.dp))
    }
}

@Composable
private fun OverviewTile(modifier: Modifier, icon: IconSource, value: String, label: String, tablet: Boolean) {
    Column(
        modifier.heightIn(min = if (tablet) 108.dp else 90.dp)
            .hyperGetGlass(if (tablet) 22.dp else 16.dp, selected = icon == MyIcons.download, surface = GlassSurface.Control)
            .padding(if (tablet) 15.dp else 10.dp),
    ) {
        MyIcon(icon, null, Modifier.size(if (tablet) 29.dp else 23.dp),
            tint = if (icon == MyIcons.check) myColors.secondary else myColors.onSurface)
        Spacer(Modifier.height(7.dp))
        Text(value, fontSize = if (tablet) myTextSizes.x2l else myTextSizes.lg,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, color = myColors.onSurface.copy(alpha = .84f),
            fontSize = if (tablet) myTextSizes.base else myTextSizes.sm, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
