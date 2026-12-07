package com.abdownloadmanager.android.pages.singledownload

import androidx.compose.animation.AnimatedContent
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.abdownloadmanager.android.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.abdownloadmanager.android.ui.GlassSurface
import com.abdownloadmanager.android.ui.downloadFraction
import com.abdownloadmanager.android.ui.hyperGetGlass
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.resources.myStringResource
import com.abdownloadmanager.android.ui.SheetHeader
import com.abdownloadmanager.android.ui.SheetTitle
import com.abdownloadmanager.android.ui.SheetUI
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.singledownloadpage.createStatusString
import com.abdownloadmanager.shared.ui.widget.TransparentIconActionButton
import com.abdownloadmanager.shared.util.OnFullyDismissed
import com.abdownloadmanager.shared.util.ResponsiveDialog
import com.abdownloadmanager.shared.util.rememberResponsiveDialogState
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import ir.amirab.downloader.monitor.CompletedDownloadItemState
import ir.amirab.downloader.monitor.IDownloadItemState
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import ir.amirab.util.compose.asStringSource
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun ShowDownloadDialog(
    singleDownloadComponent: AndroidSingleDownloadComponent,
    onRequestShowInDownloads: () -> Unit,
    onRequestFloat: (() -> Unit)? = null,
) {
    val itemState by singleDownloadComponent.itemStateFlow.collectAsState()
    val dialogState = rememberResponsiveDialogState(false)
    dialogState.OnFullyDismissed {
        singleDownloadComponent.close()
    }
    LaunchedEffect(Unit) {
        // animate open after activity becomes fully open
        // is there a better way?
        delay(10.milliseconds)
        dialogState.show()
    }
    val closeDialog = dialogState::hide
    ResponsiveDialog(
        dialogState, closeDialog
    ) {
        itemState?.let { downloadItemState ->
            val spacious = isBottomStartFree && LocalConfiguration.current.screenHeightDp >= 800
            val runningDialog = spacious && downloadItemState is ProcessingDownloadItemState
            SheetUI(glass = true, floatingOffset = if (runningDialog) (-12).dp else 0.dp, header = {
                SheetHeader(
                    headerTitle = {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                            MyIcon(singleDownloadComponent.fileIconProvider.rememberIcon(downloadItemState.name),
                                null, Modifier.size(53.dp).hyperGetGlass(15.dp, surface = GlassSurface.Control).padding(12.dp))
                            Spacer(Modifier.width(16.dp))
                            val status = createStatusString(downloadItemState).rememberString()
                            Text(buildAnnotatedString {
                                if (downloadItemState is ProcessingDownloadItemState) {
                                    downloadItemState.downloadFraction()?.let { fraction ->
                                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                                            append("${(fraction * 100).toInt()}% ")
                                        }
                                    }
                                }
                                append(status)
                            }, fontSize = if (spacious) myTextSizes.x3l else myTextSizes.x2l, maxLines = 2)
                        }
                    },
                    headerActions = {
                        if (onRequestFloat != null && downloadItemState is ProcessingDownloadItemState) {
                            MyIcon(MyIcons.windowFloating, stringResource(R.string.hyperget_float_enter),
                                Modifier.hyperGetGlass(13.dp, surface = GlassSurface.Control).clickable(onClick = onRequestFloat).padding(12.dp).size(22.dp))
                            Spacer(Modifier.width(8.dp))
                        }
                        if (singleDownloadComponent.comesFromExternalApplication) {
                            MyIcon(MyIcons.externalLink, myStringResource(Res.string.show_downloads),
                                Modifier.hyperGetGlass(13.dp, surface = GlassSurface.Control).clickable(onClick = onRequestShowInDownloads).padding(12.dp).size(22.dp))
                            Spacer(Modifier.width(8.dp))
                        }
                        MyIcon(MyIcons.close, myStringResource(Res.string.close),
                            Modifier.hyperGetGlass(13.dp, surface = GlassSurface.Control).clickable(onClick = closeDialog).padding(12.dp).size(22.dp))
                    }
                )
            }) {
                AnimatedContent(
                    targetState = downloadItemState,
                    contentKey = {
                        when (it) {
                            is CompletedDownloadItemState -> 0
                            is ProcessingDownloadItemState -> 1
                        }
                    }
                ) { downloadItemState ->
                    when (downloadItemState) {
                        is CompletedDownloadItemState -> {
                            CompletedDownloadPage(
                                singleDownloadComponent,
                                downloadItemState,
                            )
                        }

                        is ProcessingDownloadItemState -> {
                            ProgressDownloadPage(
                                singleDownloadComponent,
                                downloadItemState,
                                spacious,
                            )
                        }
                    }
                }

            }
        }
    }

}



