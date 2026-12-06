package com.abdownloadmanager.android.pages.singledownload

import com.abdownloadmanager.android.ui.ActiveLiquidProgress
import com.abdownloadmanager.android.ui.GlassSurface
import com.abdownloadmanager.android.ui.downloadFraction
import com.abdownloadmanager.android.ui.LiquidProgressClock
import com.abdownloadmanager.android.ui.hyperGetGlass
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.singledownloadpage.SingleDownloadPagePropertyItem
import com.abdownloadmanager.shared.singledownloadpage.createStatusStringWithReason
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.RenderConfigurable
import com.abdownloadmanager.shared.ui.widget.*
import com.abdownloadmanager.shared.util.LocalSizeUnit
import com.abdownloadmanager.shared.util.convertPositiveSizeToHumanReadable
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import com.abdownloadmanager.shared.util.ui.*
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.mySpacings
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.monitor.*
import ir.amirab.downloader.part.PartDownloadStatus
import ir.amirab.downloader.utils.ExceptionUtils
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.resources.myStringResource

enum class SingleDownloadPageSections(
    val title: StringSource,
    val icon: IconSource,
) {
    Info(
        Res.string.info.asStringSource(),
        MyIcons.info
    ),
    Settings(
        Res.string.speed.asStringSource(),
        MyIcons.fast,
    ),
    OnCompletion(
        Res.string.on_completion.asStringSource(),
        MyIcons.flag
    ),
}

private val tabs = SingleDownloadPageSections.entries.toList()

@Composable
fun ProgressDownloadPage(
    singleDownloadComponent: AndroidSingleDownloadComponent,
    itemState: ProcessingDownloadItemState,
    spacious: Boolean,
) {
    var selectedTab by rememberSaveable { mutableStateOf(SingleDownloadPageSections.Info) }
    val showPartInfo by singleDownloadComponent.showPartInfo.collectAsState()
    val setShowPartInfo = singleDownloadComponent::setShowPartInfo
    val horizontalPadding = 18.dp

    LiquidProgressClock(itemState.status == DownloadJobStatus.Downloading) {
    Column(Modifier.padding(horizontal = 6.dp)) {
        Column(
            Modifier
                .clip(myShapes.defaultRounded)
                .padding(1.dp),
        ) {
            val scrollState = rememberScrollState()
            //info / settings ...
            val tabContentModifier = Modifier
            VerticalScrollableContent(
                scrollState,
            ) {
                Box(
                    Modifier
                        .animateContentSize()
//                        .height(150.dp)
                        .verticalScroll(scrollState)
                ) {
                    when (selectedTab) {
                        SingleDownloadPageSections.Info -> RenderInfo(
                            tabContentModifier,
                            horizontalPadding,
                            singleDownloadComponent,
                            spacious,
                        )

                        SingleDownloadPageSections.Settings -> RenderSettings(
                            modifier = tabContentModifier,
                            horizontalPadding = horizontalPadding,
                            singleDownloadComponent = singleDownloadComponent,
                        )

                        SingleDownloadPageSections.OnCompletion -> RenderOnCompletion(
                            modifier = tabContentModifier,
                            horizontalPadding = horizontalPadding,
                            singleDownloadComponent = singleDownloadComponent,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.padding(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (tab in tabs) {
                val selected = tab == selectedTab
                Row(
                    Modifier.weight(1f, fill = false).heightIn(min = 42.dp)
                        .then(if (selected) Modifier.hyperGetGlass(16.dp, selected = true, surface = GlassSurface.Control)
                            else Modifier)
                        .selectable(selected = selected, role = Role.Tab) { selectedTab = tab }
                        .padding(horizontal = 9.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MyIcon(tab.icon, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tab.title.rememberString(), fontSize = if (spacious) myTextSizes.lg else myTextSizes.base,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(myColors.onBackground / 0.15f)
        )
        Column(
            Modifier
                .fillMaxWidth()
        ) {
            Column(
                Modifier
                    .padding(horizontal = horizontalPadding)
            ) {
                Spacer(Modifier.height(18.dp))
                RenderProgressBar(itemState)
                Spacer(Modifier.height(15.dp))
                RenderParts(
                    itemState.parts,
                    itemState.status == DownloadJobStatus.Downloading,
                    Modifier
                        .height(8.dp)
                )
                Spacer(Modifier.height(if (spacious) 20.dp else 19.dp))
                RenderActions(itemState, singleDownloadComponent, showPartInfo, setShowPartInfo)
                Spacer(Modifier.height(if (spacious) 24.dp else 18.dp))
            }
            AnimatedVisibility(showPartInfo) {
                RenderPartInfo(
                    modifier = Modifier.height(240.dp),
                    itemState = itemState,
                    horizontalPadding = horizontalPadding,
                )
            }
        }
    }
    }
}


@Composable
private fun RenderSettings(
    modifier: Modifier,
    horizontalPadding: Dp,
    singleDownloadComponent: AndroidSingleDownloadComponent,
) {
    Column(modifier) {
        for (configurable in singleDownloadComponent.settings) {
            RenderConfigurable(
                configurable,
                ConfigurableUiProps(
                    modifier = Modifier,
                    itemPaddingValues = PaddingValues(
                        horizontal = horizontalPadding,
                    )
                )
            )
        }
    }
}

@Composable
private fun RenderOnCompletion(
    modifier: Modifier,
    horizontalPadding: Dp,
    singleDownloadComponent: AndroidSingleDownloadComponent,
) {
    Column(modifier) {
        for (configurable in singleDownloadComponent.onCompletion) {
            RenderConfigurable(
                configurable,
                ConfigurableUiProps(
                    modifier = Modifier,
                    itemPaddingValues = PaddingValues(
                        horizontal = horizontalPadding,
                    )
                )
            )
        }
    }
}


@Composable
private fun RenderProgressBar(itemState: IDownloadItemState) {
    val progress = itemState.downloadFraction()

    val status = itemState.statusOrFinished()
    ActiveLiquidProgress(progress, Modifier.fillMaxWidth().height(30.dp).semantics {
        progressBarRangeInfo = progress?.let { ProgressBarRangeInfo(it, 0f..1f) }
            ?: ProgressBarRangeInfo.Indeterminate
    }, compact = false, active = status == DownloadJobStatus.Downloading,
        completed = status == DownloadJobStatus.Finished)
}

@Composable
private fun RenderPartInfo(
    modifier: Modifier,
    itemState: ProcessingDownloadItemState,
    horizontalPadding: Dp,
) {
    Column(modifier) {
        Column(
            Modifier.weight(1f)
        ) {
            Column(
                Modifier.weight(1f)
            ) {
                val (onlyActiveParts, setOnlyActiveParts) = rememberSaveable {
                    mutableStateOf(false)
                }
                val listToShow = remember(itemState, onlyActiveParts) {
                    itemState.parts
                        .let { parts ->
                            if (onlyActiveParts) {
                                parts.filter {
                                    when (it.status) {
                                        is PartDownloadStatus.Canceled -> true
                                        PartDownloadStatus.Completed -> false
                                        PartDownloadStatus.IDLE -> false
                                        PartDownloadStatus.ReceivingData -> true
                                        PartDownloadStatus.Connecting -> true
                                    }
                                }
                            } else {
                                parts
                            }
                        }
                        .withIndex()
                        .toList()
                }
                if (itemState.parts.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = horizontalPadding, vertical = 8.dp)
                            .clickable { setOnlyActiveParts(!onlyActiveParts) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End
                    ) {
                        Text(myStringResource(Res.string.hyperget_only_active_parts))
                        Spacer(Modifier.width(4.dp))
                        CheckBox(onlyActiveParts, { setOnlyActiveParts(it) })
                    }
                }
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    state = rememberLazyListState()
                ) {
                    items(listToShow, key = { it.value.id }) { item ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = horizontalPadding)
                                .padding(vertical = 4.dp)
                        ) {
                            RenderSinglePart(
                                index = item.index + 1,
                                part = item.value,
                                size = listToShow.size
                            )
                        }
                    }
                }

            }
        }
    }
}

@Composable
private fun RenderSinglePart(
    index: Int,
    part: UiPart,
    size: Int,
) {
    val sizeStringLength = size.toString().length
    Row {
        Text(
            index.toString().padStart(sizeStringLength, '0'),
            color = LocalContentColor.current / 0.5f,
            modifier = Modifier,
        )
        Spacer(Modifier.width(mySpacings.mediumSpace))
        Text(
            prettifyStatus(part.status).rememberString(),
            color = LocalContentColor.current / 0.75f,
            modifier = Modifier.weight(1f),
        )
        val progress = convertPositiveSizeToHumanReadable(
            part.howMuchProceed,
            LocalSizeUnit.current
        ).rememberString()
        val total = part.length?.let { length ->
            convertPositiveSizeToHumanReadable(length, LocalSizeUnit.current).rememberString()
        } ?: myStringResource(Res.string.unknown)

        Text(
            "$progress / $total",
            color = LocalContentColor.current / 0.75f,
            modifier = Modifier
        )
    }
}

private fun prettifyStatus(status: PartDownloadStatus): StringSource {
    return when (status) {
        is PartDownloadStatus.Canceled -> Res.string.disconnected
        PartDownloadStatus.IDLE -> Res.string.idle
        PartDownloadStatus.Completed -> Res.string.finished
        PartDownloadStatus.ReceivingData -> Res.string.downloading
        PartDownloadStatus.Connecting -> Res.string.connecting
    }.asStringSource()
}


@Composable
private fun RenderPropertyItem(propertyItem: SingleDownloadPagePropertyItem, spacious: Boolean) {
    val title = propertyItem.name
    val value = propertyItem.value
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = if (spacious) 3.dp else 2.dp)
    ) {
        WithContentAlpha(0.75f) {
            Text(
                text = "${title.rememberString()}:",
                modifier = Modifier.weight(0.30f),
                maxLines = 1,
                fontSize = if (spacious) myTextSizes.lg else myTextSizes.base
            )
        }
        WithContentAlpha(1f) {
            Text(
                text = value.rememberString(),
                modifier = Modifier
                    .basicMarquee(
                        iterations = 2
                    )
                    .weight(0.70f),
                maxLines = 1,
                fontSize = if (spacious) myTextSizes.lg else myTextSizes.base,
                color = when (propertyItem.valueState) {
                    SingleDownloadPagePropertyItem.ValueType.Normal -> LocalContentColor.current
                    SingleDownloadPagePropertyItem.ValueType.Error -> myColors.error
                    SingleDownloadPagePropertyItem.ValueType.Success -> myColors.success
                }
            )
        }
    }
}

@Composable
private fun RenderInfo(
    modifier: Modifier,
    horizontalPadding: Dp,
    singleDownloadComponent: AndroidSingleDownloadComponent,
    spacious: Boolean,
) {
    Column(
        modifier
            .padding(horizontal = horizontalPadding)
            .padding(top = 8.dp)
    ) {
        for (propertyItem in singleDownloadComponent.extraDownloadProgressInfo.collectAsState().value) {
            RenderPropertyItem(propertyItem, spacious)
        }
    }
}

@Composable
private fun RenderActions(
    itemState: ProcessingDownloadItemState,
    singleDownloadComponent: AndroidSingleDownloadComponent,
    showingPartInfo: Boolean,
    onRequestShowPartInfo: (show: Boolean) -> Unit,
) {
    val errorReason by singleDownloadComponent.lastError.collectAsState()
    Row {
        PartInfoButton(showingPartInfo, onRequestShowPartInfo)
        errorReason?.let { errorReason ->
            Spacer(Modifier.width(mySpacings.smallSpace))
            DownloadErrorInfoButton(
                onClick = singleDownloadComponent::openDownloadErrorPage,
                reason = errorReason,
            )
        }
        Spacer(Modifier.width(mySpacings.smallSpace))
        ToggleButton(
            itemState = itemState,
            toggle = singleDownloadComponent::toggle,
            pause = singleDownloadComponent::pause,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(mySpacings.smallSpace))
        CancelButton(
            cancel = singleDownloadComponent::cancel,
            icon = if (singleDownloadComponent.deletePartialFileOnDownloadCancellation.collectAsState().value) {
                MyIcons.stop
            } else {
                null
            },
            modifier = Modifier,
        )
    }
}

@Composable
private fun DownloadErrorInfoButton(
    onClick: () -> Unit,
    reason: DownloadErrorReason,
) {
    val tooltipStringSource = reason.title.asStringSource()
    Tooltip(tooltipStringSource) {
        IconActionButton(
            onClick = onClick,
            contentDescription = tooltipStringSource,
            icon = MyIcons.question,
            contentColor = myColors.error,
        )
    }
}

@Composable
private fun PartInfoButton(
    showing: Boolean,
    onClick: (Boolean) -> Unit,
) {
    val partsInfoTitle = Res.string.parts_info.asStringSource()
    Tooltip(partsInfoTitle) {
        Box(
            Modifier.size(50.dp).hyperGetGlass(15.dp, surface = GlassSurface.Control)
                .clickable { onClick(!showing) },
            contentAlignment = Alignment.Center,
        ) {
            MyIcon(if (showing) MyIcons.up else MyIcons.down, partsInfoTitle.rememberString(), Modifier.size(22.dp))
        }
    }
}

@Composable
private fun SingleDownloadPageButton(
    onClick: () -> Unit,
    text: String,
    color: Color = LocalContentColor.current,
    icon: IconSource? = null,
    modifier: Modifier,
) {
    val primary = icon == MyIcons.pause || icon == MyIcons.resume
    Row(
        modifier.heightIn(min = 50.dp)
            .hyperGetGlass(15.dp, selected = primary, surface = GlassSurface.Control)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        icon?.let {
            MyIcon(it, null, Modifier.size(18.dp), tint = color)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = color, fontSize = myTextSizes.base, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CancelButton(
    cancel: () -> Unit,
    icon: IconSource?,
    modifier: Modifier,
) {
    SingleDownloadPageButton(
        {
            cancel()
        },
        icon = icon,
        text = myStringResource(Res.string.cancel),
        modifier = modifier,
    )
}

@Composable
private fun ToggleButton(
    itemState: ProcessingDownloadItemState,
    toggle: () -> Unit,
    pause: () -> Unit,
    modifier: Modifier,
) {
    var showPromptOnNonePresumablePause by remember(itemState.status is DownloadJobStatus.IsActive) {
        mutableStateOf(false)
    }

    val isResumeSupported = itemState.supportResume == true
    val (icon, text) = when {
        itemState.canBeResumed() -> {
            MyIcons.resume to Res.string.resume
        }

        itemState.canBePaused() -> {
            MyIcons.pause to Res.string.pause
        }

        else -> return
    }

    Box(modifier) {
        SingleDownloadPageButton(
            {
                if (isResumeSupported) {
                    toggle()
                } else {
                    if (itemState.status is DownloadJobStatus.IsActive) {
                        showPromptOnNonePresumablePause = true
                    } else {
                        toggle()
                    }
                }
            },
            icon = icon,
            text = myStringResource(text),
            color = if (isResumeSupported) {
                LocalContentColor.current
            } else {
                if (itemState.status is DownloadJobStatus.IsActive) {
                    myColors.error
                } else {
                    LocalContentColor.current
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (showPromptOnNonePresumablePause) {
            val shape = myShapes.defaultRounded
            val closePopup = {
                showPromptOnNonePresumablePause = false
            }
            Popup(
                popupPositionProvider = rememberMyComponentRectPositionProvider(
                    offset = DpOffset.Zero,
                    anchor = Alignment.TopEnd,
                    alignment = Alignment.TopStart,
                ),
                onDismissRequest = closePopup
            ) {
                Column(
                    Modifier
                        .clip(shape)
                        .border(2.dp, myColors.onBackground / 10, shape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    myColors.surface,
                                    myColors.background,
                                )
                            )
                        )
                        .padding(16.dp)
                        .widthIn(max = 140.dp)
                ) {
                    Text(buildAnnotatedString {
                        withStyle(SpanStyle(color = myColors.warning)) {
                            append("${myStringResource(Res.string.warning)}:\n")
                        }
                        append(myStringResource(Res.string.unsupported_resume_warning))
                    })
                    Spacer(Modifier.height(8.dp))
                    ActionButton(
                        myStringResource(Res.string.stop_anyway),
                        onClick = {
                            closePopup()
                            pause()
                        },
                        contentColor = myColors.error
                    )
                }
            }
        }
    }
}

@Composable
private fun RenderParts(parts: List<UiPart>, active: Boolean, modifier: Modifier) {
    Row(
        modifier
            .fillMaxWidth()
    ) {
        if (parts.isNotEmpty()) {
            val sortedParts = remember(parts) {
                parts.sortedBy {
                    it.id
                }
            }
            for (p in sortedParts) {
                val partSpace = p.partSpace
                if (!partSpace.isFinite() || partSpace <= 0f) continue
                key(p.id) {
                    RenderPart(
                        p, active,
                        Modifier
                            .fillMaxHeight()
                            .weight(partSpace)
                            .padding(horizontal = 1.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RenderPart(part: UiPart, active: Boolean, modifier: Modifier) {
    val partProgress = part.downloadFraction()
    ActiveLiquidProgress(partProgress, modifier, compact = true,
        active = active && part.status == PartDownloadStatus.ReceivingData,
        completed = active && part.status == PartDownloadStatus.Completed)
}
