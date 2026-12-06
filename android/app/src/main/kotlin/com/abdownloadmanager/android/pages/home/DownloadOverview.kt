package com.abdownloadmanager.android.pages.home

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
internal fun DownloadOverviewHeader(items: List<IDownloadItemState>) {
    val stats = remember(items) { overview(items) }
    val unit = LocalSizeUnit.current
    val size = remember(stats.downloaded, unit) { convertPositiveSizeToHumanReadable(stats.downloaded, unit, true) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OverviewTile(Modifier.weight(1f), MyIcons.download, stats.active.toString(),
                myStringResource(Res.string.downloading))
            OverviewTile(Modifier.weight(1f), MyIcons.check, stats.completed.toString(),
                myStringResource(Res.string.finished))
            OverviewTile(Modifier.weight(1f), MyIcons.info, size.rememberString(),
                myStringResource(Res.string.hyperget_visible_downloaded))
        }
        Spacer(Modifier.height(18.dp))
        Text(myStringResource(Res.string.hyperget_downloads_heading), fontSize = myTextSizes.x2l,
            fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun OverviewTile(modifier: Modifier, icon: IconSource, value: String, label: String) {
    Column(modifier.heightIn(min = 108.dp).hyperGetGlass(22.dp, selected = icon == MyIcons.download).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        MyIcon(icon, null, Modifier.size(30.dp).hyperGetGlass(12.dp).padding(5.dp), tint = myColors.secondary)
        Text(value, fontSize = myTextSizes.x2l, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, color = myColors.onSurface.copy(alpha = .8f), fontSize = myTextSizes.sm,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
