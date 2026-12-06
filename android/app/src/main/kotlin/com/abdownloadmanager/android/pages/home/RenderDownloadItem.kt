package com.abdownloadmanager.android.pages.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import com.abdownloadmanager.android.ui.ActiveLiquidProgress
import com.abdownloadmanager.android.ui.GlassSurface
import com.abdownloadmanager.android.ui.downloadFraction
import com.abdownloadmanager.resources.Res
import ir.amirab.util.compose.resources.myStringResource
import com.abdownloadmanager.android.ui.hyperGetGlass
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment.Companion.Unbounded
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import com.abdownloadmanager.shared.singledownloadpage.createStatusStringWithReason
import com.abdownloadmanager.shared.ui.widget.CheckBox
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.*
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import com.abdownloadmanager.shared.util.ui.*
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.monitor.CompletedDownloadItemState
import ir.amirab.downloader.monitor.IDownloadItemState
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import ir.amirab.downloader.monitor.statusOrFinished
import ir.amirab.downloader.utils.ExceptionUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.periodUntil
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@Composable
fun RenderDownloadItem(
    checked: Boolean?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onQuickAction: () -> Unit,
    tablet: Boolean,
    downloadItem: IDownloadItemState,
    errorReason: DownloadErrorReason?,
    fileIconProvider: FileIconProvider,
    modifier: Modifier,
) {
    WithContentColor(myColors.onSurface) {
        Column(
            modifier.fillMaxWidth()
                .padding(horizontal = if (tablet) 16.dp else 12.dp, vertical = 6.dp)
                .hyperGetGlass(radius = if (tablet) 24.dp else 18.dp, selected = checked == true)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = if (tablet) 20.dp else 12.dp, vertical = if (tablet) 17.dp else 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (checked != null) {
                    CheckBox(value = checked, onValueChange = { onLongClick() }, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                }
                RenderFileIcon(downloadItem, fileIconProvider, if (tablet) 52.dp else 42.dp)
                Spacer(Modifier.width(if (tablet) 14.dp else 8.dp))
                Text(downloadItem.name, fontSize = if (tablet) myTextSizes.xl else myTextSizes.lg,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
                if (checked == null) {
                    val state = downloadItem as? ProcessingDownloadItemState
                    val canPause = state?.canBePaused() == true
                    if (canPause || state?.canBeResumed() == true) {
                        Spacer(Modifier.width(8.dp))
                        MyIcon(
                            if (canPause) MyIcons.pause else MyIcons.resume,
                            myStringResource(if (canPause) Res.string.pause else Res.string.resume),
                            Modifier.hyperGetGlass(13.dp, surface = GlassSurface.Control)
                                .clickable(onClick = onQuickAction).padding(12.dp).size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    HomeOverflow(onClick = onLongClick)
                }
            }
            val progress = downloadItem.downloadFraction()
            Spacer(Modifier.height(if (tablet) 18.dp else 12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                RenderProgressBar(
                    downloadItem,
                    Modifier.weight(1f).height(if (tablet) 26.dp else 18.dp).semantics {
                        progressBarRangeInfo = progress?.let { ProgressBarRangeInfo(it, 0f..1f) }
                            ?: ProgressBarRangeInfo.Indeterminate
                    },
                )
                if (progress != null) {
                    Spacer(Modifier.width(10.dp))
                    Text("${(progress * 100).toInt()}%", fontSize = myTextSizes.base,
                        modifier = Modifier.widthIn(min = 36.dp), textAlign = TextAlign.End)
                }
            }
            Spacer(Modifier.height(10.dp))
            RenderSubTexts(downloadItem, errorReason)
        }
    }
}

@Composable
internal fun HomeOverflow(onClick: () -> Unit) {
    val label = myStringResource(Res.string.hyperget_download_actions)
    val color = myColors.onSurface
    Box(
        Modifier.size(46.dp).hyperGetGlass(13.dp, surface = GlassSurface.Control)
            .clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp)) {
            for (index in 0..2) {
                drawCircle(color, radius = 1.55.dp.toPx(),
                    center = Offset(size.width / 2, size.height * (.2f + .3f * index)))
            }
        }
    }
}

@Composable
fun RenderProgressLight(itemState: IDownloadItemState) {
    val color = when (val status = itemState.statusOrFinished()) {
        is DownloadJobStatus.IsActive -> {
            myColors.primaryGradient
        }

        is DownloadJobStatus.CanBeResumed -> {
            if (status is DownloadJobStatus.Canceled && !ExceptionUtils.isNormalCancellation(status.e)) {
                myColors.errorGradient
            } else {
                myColors.warningGradient
            }
        }

        DownloadJobStatus.Finished -> {
            myColors.successGradient
        }
    }
    Box(
        modifier = Modifier
            .size(18.dp)
            .background(color, CircleShape),
    )
}

@Composable
fun RenderSubTexts(itemState: IDownloadItemState, errorReason: DownloadErrorReason?) {
    CompositionLocalProvider(
        LocalTextStyle provides LocalTextStyle.current.copy(fontSize = myTextSizes.sm),
        LocalContentAlpha provides 0.8f
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1.25f)) {
                RenderLeftSubText(itemState, Modifier.fillMaxWidth())
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.hyperGetGlass(14.dp, surface = GlassSurface.Control)
                        .padding(horizontal = 9.dp, vertical = 3.dp)
                ) {
                    RenderCenterSubText(itemState, errorReason, Modifier)
                }
            }
            Box(Modifier.weight(1f)) {
                RenderRightSubText(itemState, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun RenderEta(itemState: ProcessingDownloadItemState, modifier: Modifier) {
    val eta = remember(itemState.remainingTime) {
        itemState.remainingTime?.let {
            convertTimeRemainingToHumanReadable(
                it,
                TimeNames.ShortNames
            )
        }.orEmpty()
    }
    Text(eta, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
}

@OptIn(ExperimentalTime::class)
@Composable
private fun RenderAddedTime(itemState: IDownloadItemState, modifier: Modifier) {
    var dateAddedString by remember { mutableStateOf("") }
    val useRelativeDateTime = LocalUseRelativeDateTime.current

    LaunchedEffect(
        itemState.dateAdded,
        useRelativeDateTime,
    ) {
        val instant = Instant.fromEpochMilliseconds(itemState.dateAdded)
        if (useRelativeDateTime) {
            while (isActive) {
                val now = Clock.System.now()
                val period = now.periodUntil(instant, TimeZone.UTC)
                val relativeTime = prettifyRelativeTime(period)
                dateAddedString = relativeTime
                delay(30.seconds)
            }
        } else {
            val dateTime = instant.toLocalDateTime(TimeZone.currentSystemDefault())
            dateAddedString = dateTime.format(MyDateAndTimeFormats.fullDateTime)
        }
    }
    Text(dateAddedString, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
}

@Composable
fun RenderRightSubText(itemState: IDownloadItemState, modifier: Modifier) {
    if (itemState is ProcessingDownloadItemState && itemState.status is DownloadJobStatus.IsActive) {
        RenderEta(itemState, modifier)
    } else {
        RenderAddedTime(itemState, modifier)
    }
}

@Composable
fun RenderCenterSubText(itemState: IDownloadItemState, errorReason: DownloadErrorReason?, modifier: Modifier) {
    if (itemState is CompletedDownloadItemState) {
        RenderTextStatus(itemState, errorReason, modifier)
    } else if (itemState is ProcessingDownloadItemState) {
        if (itemState.status is DownloadJobStatus.IsActive) {
            RenderSpeed(itemState.speed, modifier)
        } else {
            RenderTextStatus(itemState, errorReason, modifier)
        }
    }
}

@Composable
fun RenderTextStatus(
    itemState: IDownloadItemState,
    errorReason: DownloadErrorReason?,
    modifier: Modifier,
) {
    val restoredPartial = itemState is ProcessingDownloadItemState &&
        itemState.status == DownloadJobStatus.IDLE && itemState.hasProgress &&
        itemState.canBeResumed() && errorReason == null
    val status = if (restoredPartial) myStringResource(Res.string.paused)
        else createStatusStringWithReason(itemState, errorReason).rememberString()
    Text(
        status,
        color = if (errorReason != null) {
            myColors.error
        } else {
            LocalContentColor.current
        },
        modifier = modifier,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
    )
}

@Composable
fun RenderSpeed(speed: Long, modifier: Modifier) {
    val target = LocalSpeedUnit.current
    val speedString = remember(speed, target) {
        convertPositiveSpeedToHumanReadable(speed, target)
    }
    Text(speedString, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
}

@Composable
fun RenderLeftSubText(itemState: IDownloadItemState, modifier: Modifier) {
    val totalSize = itemState.contentLength
    val sizeUnit = LocalSizeUnit.current
    val totalSizeString = remember(totalSize, sizeUnit) {
        convertPositiveSizeToHumanReadable(totalSize, sizeUnit, true)
    }
    val progress = (itemState as? ProcessingDownloadItemState)?.progress
    val progressStringOrNull = remember(progress, sizeUnit) {
        progress?.let {
            convertPositiveSizeToHumanReadable(progress, sizeUnit, true)
        }
    }
    val text = when {
        else -> {
            buildString {
                progressStringOrNull?.let {
                    append(it.rememberString())
                    append(" / ")
                }
                append(totalSizeString.rememberString())
            }
        }
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (itemState is ProcessingDownloadItemState && itemState.supportResume == false) {
            MyIcon(
                MyIcons.pause,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = myColors.error,
            )
        }
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}


@Composable
private fun RenderFileIcon(
    downloadItem: IDownloadItemState,
    fileIconProvider: FileIconProvider,
    badgeSize: Dp,
) {
    MyIcon(
        icon = fileIconProvider.rememberIcon(downloadItem.name),
        contentDescription = null,
        modifier = Modifier.size(badgeSize).hyperGetGlass(15.dp, surface = GlassSurface.Control).padding(11.dp),
    )
}

@Composable
private fun RenderProgressBar(
    itemState: IDownloadItemState,
    modifier: Modifier,
) {
    val progress = itemState.downloadFraction()

    val status = itemState.statusOrFinished()
    ActiveLiquidProgress(progress, modifier, compact = false,
        active = status == DownloadJobStatus.Downloading,
        completed = status == DownloadJobStatus.Finished)
}

@Composable
private fun JetFade(modifier: Modifier) {
    val color = myColors.onContrast / 0.80f
    Box(
        modifier,
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(
            Modifier
                .blur(2.dp, edgeTreatment = Unbounded)
                .aspectRatio(1f)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(color, Color.Transparent)
                    )
                )
        )
        Box(
            Modifier
                .blur(1.dp, edgeTreatment = Unbounded)
                .fillMaxHeight(0.6f)
                .fillMaxWidth(0.4f)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color.Transparent,
                            color,
                        )
                    )
                )
        )
    }
}
