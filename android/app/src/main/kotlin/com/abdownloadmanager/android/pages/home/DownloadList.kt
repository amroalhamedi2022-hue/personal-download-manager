package com.abdownloadmanager.android.pages.home

import androidx.activity.compose.BackHandler
import com.abdownloadmanager.shared.pages.home.category.DownloadStatusCategoryFilter
import androidx.compose.foundation.layout.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import androidx.compose.ui.text.style.TextOverflow
import com.abdownloadmanager.android.ui.GlassSurface
import com.abdownloadmanager.android.ui.hyperGetGlass
import com.abdownloadmanager.android.pages.continuity.continuitySize
import com.abdownloadmanager.shared.util.ui.myColors
import ir.amirab.downloader.continuity.ContinuityQueueEntry
import ir.amirab.downloader.continuity.ContinuityQueueStatus
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.FileIconProvider
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import ir.amirab.downloader.monitor.IDownloadItemState
import ir.amirab.util.compose.resources.myStringResource


@Composable
internal fun DownloadList(
    downloadList: List<IDownloadItemState>,
    selectionList: List<Long>,
    onItemSelectionChange: (Long, Boolean) -> Unit,
    onItemClicked: (IDownloadItemState) -> Unit,
    onQuickAction: (IDownloadItemState) -> Unit,
    overview: DownloadOverview,
    current: DownloadStatusCategoryFilter?,
    onStatus: (DownloadStatusCategoryFilter) -> Unit,
    onTransfer: () -> Unit,
    onAdd: () -> Unit,
    tablet: Boolean,
    filterTitle: String,
    onFilterClick: () -> Unit,
    fileIconProvider: FileIconProvider,
    onNewSelection: (List<Long>) -> Unit,
    lazyListState: LazyListState,
    modifier: Modifier,
    contentPadding: PaddingValues,
    downloadErrorReasons: Map<Long, DownloadErrorReason>,
    continuityEntries: List<ContinuityQueueEntry> = emptyList(),
    transferActive: Set<String> = emptySet(),
    transferMessages: Map<String, String> = emptyMap(),
    onHideTransfer: (ContinuityQueueEntry) -> Unit = {},
    onContinuityItem: (ContinuityQueueEntry, Boolean) -> Unit = { _, _ -> },
) {

    val selectedIds = remember(selectionList) { selectionList.toHashSet() }
    val isInSelectMode = selectedIds.isNotEmpty()
    BackHandler(
        isInSelectMode
    ) {
        onNewSelection(emptyList())
    }
    Box(modifier = modifier) {
        LazyColumn(
            state = lazyListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding
        ) {
            item(key = "hyperget-overview") {
                DownloadOverviewHeader(overview, tablet, filterTitle, onFilterClick, current, onStatus, onTransfer)
            }
            items(continuityEntries,key = { "continuity:" + it.id }) { entry ->
                TransferRow(entry, tablet, entry.id in transferActive, transferMessages[entry.id],
                    onOpen = { onContinuityItem(entry, false) },
                    onAction = { onContinuityItem(entry, true) },
                    onDelete = { onHideTransfer(entry) })
            }
            items(
                items = downloadList,
                key = { it.id },
            ) { item ->
                Column(
                    modifier = Modifier.animateItem()
                ) {
                    RenderDownloadItem(
                        downloadItem = item,
                        errorReason = downloadErrorReasons[item.id],
                        checked = if (isInSelectMode) {
                            item.id in selectedIds
                        } else {
                            null
                        },
                        onClick = {
                            if (isInSelectMode) {
                                val wasInSelections = item.id in selectedIds
                                onItemSelectionChange(item.id, !wasInSelections)
                            } else {
                                onItemClicked(item)
                            }
                        },
                        onLongClick = {
                            val wasInSelections = item.id in selectedIds
                            onItemSelectionChange(item.id, !wasInSelections)
                        },
                        fileIconProvider = fileIconProvider,
                        onQuickAction = { onQuickAction(item) },
                        tablet = tablet,
                        modifier = Modifier,
                    )
                }
            }
            if (downloadList.isEmpty() && continuityEntries.isEmpty()) item(key = "empty") {
                Column(Modifier.fillMaxWidth().padding(vertical = if (tablet) 76.dp else 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    MyIcon(MyIcons.folder, null, Modifier.size(54.dp), tint = myColors.onSurface.copy(alpha = .48f))
                    Text(myStringResource(Res.string.list_is_empty), color = myColors.onSurface.copy(alpha = .8f))
                    if (overview.unfinished + overview.completed == 0) {
                        Row(Modifier.clip(RoundedCornerShape(26.dp)).background(homeAccent().copy(alpha = .14f))
                            .clickable(onClick = onAdd).heightIn(min = 50.dp).padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            MyIcon(MyIcons.add, null, Modifier.size(20.dp), tint = homeAccent())
                            Text(myStringResource(Res.string.add_download), Modifier.padding(start = 9.dp),
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferRow(entry: ContinuityQueueEntry, tablet: Boolean, active: Boolean, message: String?,
                        onOpen: () -> Unit, onAction: () -> Unit, onDelete: () -> Unit) {
    val total = entry.totalBytes.coerceAtLeast(1L)
    val ratio = (entry.downloadedBytes.toDouble() / total).coerceIn(0.0, 1.0)
    val here = entry.contributedHere.coerceIn(0, entry.downloadedBytes)
    val peer = entry.downloadedBytes - here
    val hereColor = if (myColors.isLight) Color(0xFF087E69) else Color(0xFF46DEB2)
    val peerColor = if (myColors.isLight) Color(0xFF3159BD) else Color(0xFF82ADFF)
    val waiting = entry.status == ContinuityQueueStatus.WAITING_FOR_PEER
    val assemble = entry.status == ContinuityQueueStatus.AWAITING_ASSEMBLY
    val status = message ?: when {
        active -> myStringResource(Res.string.downloading)
        assemble -> "Ready to assemble"
        waiting -> if (entry.frozenHere) "Waiting for a new plan" else "Waiting for peer"
        entry.status == ContinuityQueueStatus.PAUSED -> myStringResource(Res.string.paused)
        else -> "Ready to resume"
    }
    val action = when {
        active -> myStringResource(Res.string.pause)
        message != null || waiting -> "Details"
        assemble -> "Assemble"
        else -> myStringResource(Res.string.resume)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = if (tablet) 20.dp else 12.dp, vertical = 4.dp)
        .hyperGetGlass(20.dp, surface = GlassSurface.Row).clickable(onClick = onOpen)
        .padding(horizontal = if (tablet) 16.dp else 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MyIcon(MyIcons.share, myStringResource(Res.string.hyperget_device_transfer), Modifier.size(22.dp))
            Text(entry.name, Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 1,
                fontWeight = FontWeight.SemiBold, overflow = TextOverflow.Ellipsis)
            Text("${(ratio * 100).toInt()}%", fontWeight = FontWeight.SemiBold)
            Box(Modifier.size(48.dp).clickable(onClick = onDelete).semantics { contentDescription = "Delete transfer" },
                contentAlignment = Alignment.Center) { MyIcon(MyIcons.close, null, Modifier.size(18.dp)) }
        }
        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp))
            .background(myColors.onSurface.copy(alpha = .10f)).semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(ratio.toFloat(), 0f..1f)
            }) {
            if (peer > 0) Box(Modifier.weight(peer.toFloat()).fillMaxHeight().background(peerColor))
            if (here > 0) Box(Modifier.weight(here.toFloat()).fillMaxHeight().background(hereColor))
            if (total > entry.downloadedBytes) Spacer(Modifier.weight((total - entry.downloadedBytes).toFloat()))
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 6.dp)) {
                Text(continuitySize(entry.downloadedBytes) + " / " + continuitySize(total), fontSize = myTextSizes.sm)
                Text(status, fontSize = myTextSizes.sm, color = myColors.onSurface.copy(alpha = .78f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.clip(RoundedCornerShape(16.dp)).background(myColors.onSurface.copy(alpha = .09f))
                .clickable(onClick = onAction).heightIn(min = 48.dp).padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center) { Text(action, fontWeight = FontWeight.Medium) }
        }
        if (peer > 0L) Row(Modifier.padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(myStringResource(Res.string.hyperget_peers) + " " + continuitySize(peer),
                Modifier.weight(1f), color = peerColor, fontSize = myTextSizes.sm)
            Text(myStringResource(Res.string.hyperget_here) + " " + continuitySize(here),
                Modifier.weight(1f), color = hereColor, fontSize = myTextSizes.sm)
        }
    }
}
