package com.abdownloadmanager.android.pages.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.compose.modifiers.autoMirror

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import com.abdownloadmanager.shared.pages.home.category.DefinedStatusCategories
import com.abdownloadmanager.shared.pages.home.category.DownloadStatusCategoryFilter
import com.abdownloadmanager.shared.util.LocalSpeedUnit
import com.abdownloadmanager.shared.util.convertPositiveSpeedToHumanReadable
import ir.amirab.downloader.continuity.ContinuityQueueEntry

internal data class DownloadOverview(
    val active: Int, val unfinished: Int, val completed: Int,
    val downloaded: Long, val speed: Long, val fraction: Float?,
)

private fun Long.addBytes(bytes: Long) = this + bytes.coerceIn(0L, Long.MAX_VALUE - this)

// Completed history rarely changes. Index once and subtract restarted records
// from the totals while the monitor is switching them between its two lists.
internal class CompletedHistory(items: List<IDownloadItemState>) {
    private val lengths = HashMap<Long, Long>(items.size)
    private var bytes = 0L
    init {
        for (item in items) {
            val length = item.contentLength.coerceAtLeast(0L)
            if (lengths.putIfAbsent(item.id, length) == null) bytes = bytes.addBytes(length)
        }
    }

    fun summarize(pending: List<ProcessingDownloadItemState>, represented: Set<Long>,
                  transfers: List<ContinuityQueueEntry>, running: Set<String>): DownloadOverview {
        var done = lengths.size
        var total = bytes
        var count = transfers.size
        var active = 0
        var speed = 0L
        var received = 0.0
        var expected = 0.0
        fun addActive(rate: Long, progress: Long, size: Long) {
            active++
            speed = speed.addBytes(rate)
            if (size > 0L) {
                received += progress.coerceIn(0L, size)
                expected += size
            }
        }
        for (item in pending) {
            lengths[item.id]?.let { done--; total -= it }
            if (item.id in represented) continue
            count++
            total = total.addBytes(item.progress)
            if (item.status == DownloadJobStatus.Downloading)
                addActive(item.speed, item.progress, item.contentLength)
        }
        for (entry in transfers) {
            total = total.addBytes(entry.downloadedBytes)
            if (entry.id in running) addActive(entry.speed, entry.downloadedBytes, entry.totalBytes)
        }
        return DownloadOverview(active, count, done, total, speed,
            if (expected > 0) (received / expected).toFloat() else null)
    }
}

@Composable
internal fun DownloadOverviewHeader(
    stats: DownloadOverview, tablet: Boolean, filterTitle: String, onFilterClick: () -> Unit,
    current: DownloadStatusCategoryFilter?, onStatus: (DownloadStatusCategoryFilter) -> Unit,
    onTransfer: () -> Unit,
) {
    val unit = LocalSizeUnit.current
    val speedUnit = LocalSpeedUnit.current
    val total = remember(stats.downloaded, unit) { convertPositiveSizeToHumanReadable(stats.downloaded, unit, true) }
    val speed = remember(stats.speed, speedUnit) { convertPositiveSpeedToHumanReadable(stats.speed, speedUnit) }
    val ink = myColors.onSurface
    val accent = homeAccent()
    val margin = if (tablet) 20.dp else 12.dp
    Column(Modifier.fillMaxWidth().padding(horizontal = margin)) {
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().transferSurface().padding(if (tablet) 24.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(accent, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(if (stats.active > 0) "${stats.active} " + myStringResource(Res.string.downloading)
                        else myStringResource(Res.string.hyperget_total_downloaded),
                        color = ink.copy(alpha = .88f), fontSize = myTextSizes.base)
                }
                Text(if (stats.active > 0) speed else total.rememberString(),
                    fontSize = if (tablet) 44.sp else 32.sp, letterSpacing = (-.8).sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (stats.active > 0) Text(total.rememberString() + " · " +
                    myStringResource(Res.string.hyperget_total_downloaded),
                    fontSize = myTextSizes.sm, color = ink.copy(alpha = .80f))
                Spacer(Modifier.height(3.dp))
                Row(Modifier.clip(RoundedCornerShape(24.dp)).background(ink.copy(alpha = .105f))
                    .clickable(onClick = onTransfer).heightIn(min = 48.dp).padding(horizontal = 15.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    MyIcon(MyIcons.share, null, Modifier.size(20.dp), tint = accent)
                    Text(myStringResource(Res.string.hyperget_device_transfer), Modifier.padding(start = 9.dp),
                        fontSize = myTextSizes.base, fontWeight = FontWeight.Medium)
                }
            }
            val dial = if (tablet) 120.dp else 82.dp
            Box(Modifier.size(dial).clip(CircleShape).background(ink.copy(alpha = .07f)),
                contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                    val rim = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
                    drawCircle(ink.copy(alpha = .17f), style = rim)
                    stats.fraction?.let { drawArc(accent, -90f, 360f * it, false, style = rim) }
                }
                Box(Modifier.size(dial * .71f).background(myColors.background.copy(alpha = .87f), CircleShape),
                    contentAlignment = Alignment.Center) {
                    if (stats.fraction == null) MyIcon(MyIcons.download, null, Modifier.size(dial * .38f), tint = accent)
                    else Text("${(stats.fraction * 100).toInt()}%", fontWeight = FontWeight.SemiBold,
                        fontSize = if (tablet) myTextSizes.x2l else myTextSizes.base, color = accent)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        val categories = remember { listOf(DefinedStatusCategories.All, DefinedStatusCategories.Unfinished, DefinedStatusCategories.Finished) }
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(ink.copy(alpha = .065f))
            .pointerInput(current, rtl) {
                val threshold = 44.dp.toPx()
                var drag = 0f
                detectHorizontalDragGestures(
                    onDragStart = { drag = 0f },
                    onDragEnd = {
                        val index = if (current == null) -1 else categories.indexOf(current)
                        if (index >= 0 && kotlin.math.abs(drag) >= threshold) {
                            val step = if ((drag < 0f) != rtl) 1 else -1
                            categories.getOrNull(index + step)?.let(onStatus)
                        }
                    },
                ) { _, amount -> drag += amount }
            }
            .padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            fun count(status: DownloadStatusCategoryFilter) = when (status) {
                DefinedStatusCategories.Finished -> stats.completed
                DefinedStatusCategories.Unfinished -> stats.unfinished
                else -> stats.unfinished + stats.completed
            }
            for (status in categories) {
                val chosen = current == status
                val label = if (status == DefinedStatusCategories.Finished)
                    myStringResource(Res.string.hyperget_completed) else status.name.rememberString()
                Box(Modifier.weight(if (status == DefinedStatusCategories.All) .76f else 1f)
                    .clip(RoundedCornerShape(14.dp))
                    .then(if (chosen) Modifier.background(accent.copy(alpha = .22f)) else Modifier)
                    .semantics { selected = chosen }.clickable { onStatus(status) }
                    .heightIn(min = 48.dp).padding(horizontal = 3.dp), contentAlignment = Alignment.Center) {
                    Text(if (count(status) > 0) label + "  " + count(status) else label, fontSize = if (tablet) myTextSizes.base else myTextSizes.sm,
                            color = if (chosen) accent else ink.copy(alpha = .82f),
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(myStringResource(Res.string.hyperget_downloads_heading),
                fontSize = if (tablet) myTextSizes.x2l else myTextSizes.xl,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Row(Modifier.clickable(onClick = onFilterClick).heightIn(min = 48.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(filterTitle, fontSize = myTextSizes.base, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = if (tablet) 160.dp else 110.dp))
                Spacer(Modifier.width(7.dp))
                MyIcon(MyIcons.next, null, Modifier.size(15.dp).autoMirror())
            }
        }
    }
}
