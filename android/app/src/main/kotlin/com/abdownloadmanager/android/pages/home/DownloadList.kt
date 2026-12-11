package com.abdownloadmanager.android.pages.home

import androidx.activity.compose.BackHandler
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

    fun newSelection(ids: List<Long>, isSelected: Boolean) {
        onNewSelection(ids.filter { isSelected })
    }

    fun changeAllSelection(isSelected: Boolean) {
        newSelection(downloadList.map { it.id }, isSelected)
    }

    val selectedIds = remember(selectionList) { selectionList.toHashSet() }
    val isInSelectMode = selectedIds.isNotEmpty()
    BackHandler(
        isInSelectMode
    ) {
        changeAllSelection(false)
    }
    Box(modifier = modifier) {
        LazyColumn(
            state = lazyListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding
        ) {
            item(key = "hyperget-overview") {
                DownloadOverviewHeader(overview, tablet, filterTitle, onFilterClick)
            }
            items(continuityEntries,key = { "continuity:" + it.id }) { entry ->
                val ratio = (entry.downloadedBytes.toDouble()/entry.totalBytes).toFloat().coerceIn(0f,1f)
                val active = entry.id in transferActive
                val status = transferMessages[entry.id] ?: if (active) "Downloading" else when(entry.status) {
                    ContinuityQueueStatus.READY -> "Ready to resume"
                    ContinuityQueueStatus.PAUSED -> "Paused"
                    ContinuityQueueStatus.WAITING_FOR_PEER -> "Ready to resume"
                    ContinuityQueueStatus.AWAITING_ASSEMBLY -> "Ready to assemble"
                    ContinuityQueueStatus.SAVED_PREVIOUSLY -> "Saved"
                }
                Column(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=2.dp)
                    .hyperGetGlass(16.dp,surface=GlassSurface.Row)
                    .clickable { onContinuityItem(entry,false) }.padding(horizontal = 10.dp, vertical = 2.dp),
                    verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Box(Modifier.size(44.dp)
                            .clickable { onHideTransfer(entry) }
                            .semantics { contentDescription = "Hide transfer from Home" },
                            contentAlignment = Alignment.Center) {
                            MyIcon(MyIcons.close, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    }
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Text("${continuitySize(entry.downloadedBytes)} / ${continuitySize(entry.totalBytes)} · $status",
                            modifier=Modifier.weight(1f),maxLines=1, overflow = TextOverflow.Ellipsis)
                        if(entry.status != ContinuityQueueStatus.SAVED_PREVIOUSLY) {
                            Text(if(active) "Pause" else if(entry.status==ContinuityQueueStatus.AWAITING_ASSEMBLY) "Assemble" else "Resume",
                                Modifier.hyperGetGlass(10.dp,surface=GlassSurface.Control)
                                    .clickable { onContinuityItem(entry,true) }.padding(horizontal = 9.dp, vertical = 4.dp))
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)).background(myColors.surface)) {
                        Box(Modifier.fillMaxWidth(ratio).height(5.dp).clip(RoundedCornerShape(4.dp)).background(myColors.primary))
                    }
                }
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
        }
        if (downloadList.isEmpty() && continuityEntries.isEmpty()) {
            Box(
                Modifier
                    .padding(contentPadding)
                    .fillMaxSize()
            ) {
                WithContentAlpha(0.75f) {
                    Text(
                        myStringResource(Res.string.list_is_empty),
                        Modifier.align(Alignment.Center).padding(top = 100.dp),
                        maxLines = 1,
                    )
                }
            }
        }
    }

}
