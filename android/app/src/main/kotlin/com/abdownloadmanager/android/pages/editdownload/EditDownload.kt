package com.abdownloadmanager.android.pages.editdownload

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import com.abdownloadmanager.android.pages.add.shared.ExtraConfig
import com.abdownloadmanager.android.ui.SheetHeader
import com.abdownloadmanager.android.ui.SheetTitle
import com.abdownloadmanager.android.ui.SheetUI
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.downloaderinui.edit.CanEditDownloadResult
import com.abdownloadmanager.shared.downloaderinui.edit.CanEditWarnings
import com.abdownloadmanager.shared.downloaderinui.edit.EditDownloadInputs
import com.abdownloadmanager.shared.downloaderinui.edit.TAEditDownloadInputs
import com.abdownloadmanager.shared.downloaderinui.http.edit.HttpEditDownloadInputs
import com.abdownloadmanager.shared.pages.editdownload.BaseEditDownloadComponent
import com.abdownloadmanager.shared.ui.widget.*
import com.abdownloadmanager.shared.util.*
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.WithContentColor
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.mySpacings
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.downloader.connection.IResponseInfo
import ir.amirab.util.URLOpener
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.ifThen

@Composable
fun EditDownloadSheet(
    component: AndroidEditDownloadComponent?,
    onDismiss: () -> Unit,
) {
    val state = rememberResponsiveDialogState(false)
    state.OnFullyDismissed(onDismiss)
    LaunchedEffect(component) {
        if (component == null) {
            state.hide()
        } else {
            state.show()
        }
    }
    ResponsiveDialog(state, state::hide) {
        component?.let {
            EditDownloadPage(component, state::hide)
        }
    }
}

@Composable
fun ResponsiveDialogScope.EditDownloadPage(
    component: AndroidEditDownloadComponent,
    onDismiss: () -> Unit,
) {
    SheetUI(
        header = {
            SheetHeader(
                headerTitle = {
                    SheetTitle(myStringResource(Res.string.edit_download_title))
                },
                headerActions = {
                    TransparentIconActionButton(
                        MyIcons.close,
                        contentDescription = Res.string.close.asStringSource(),
                        onClick = onDismiss
                    )
                },
            )
        }
    ) {
        component.editDownloadInputsFlow.collectAsState().value?.let { downloadInputs ->
            Column(
                Modifier
                    .padding(mySpacings.mediumSpace)
            ) {
                val canAddResult by downloadInputs.canEditDownloadResult.collectAsState()
                val link by downloadInputs.link.collectAsState()
                val checking by downloadInputs.isLinkLoading.collectAsState()
                val response by downloadInputs.responseResult.collectAsState()
                val original by downloadInputs.currentDownloadItem.collectAsState()
                val context = androidx.compose.ui.platform.LocalContext.current
                val candidate = link.trim()
                val oldFtp = original.link.startsWith("ftp://",true)
                val newFtp = candidate.startsWith("ftp://",true)
                val validAlternate = if (newFtp) runCatching {
                    ir.amirab.downloader.ftp.parseFtpFileUri(candidate)
                }.isSuccess else (candidate.startsWith("http://",true) ||
                    candidate.startsWith("https://",true)) &&
                    ir.amirab.util.HttpUrlUtils.isValidUrl(candidate)
                val differentProtocol = oldFtp != newFtp && validAlternate
                Text("Original source · " + when {
                    original.link.startsWith("ftp://",true) -> "FTP"
                    original.link.startsWith("https://",true) -> "HTTPS"
                    else -> "HTTP / media"
                },fontSize = myTextSizes.sm,color = myColors.onSurface)
                Text("Update the source without discarding existing data. A changed representation must be verified.",
                    fontSize = myTextSizes.sm,color = myColors.onSurface.copy(alpha=.72f))
                Spacer(Modifier.height(8.dp))
                fun setLink(link: String) {
                    downloadInputs.setLink(link)
                }

                val linkFocus = remember { FocusRequester() }
                LaunchedEffect(Unit) {
                    linkFocus.requestFocus()
                }

                UrlTextField(
                    text = link,
                    setText = {
                        setLink(it)
                    },
                    modifier = Modifier.focusRequester(linkFocus),
                    errorText = when (canAddResult) {
                        CanEditDownloadResult.InvalidURL -> if (differentProtocol) null else Res.string.invalid_url
                        else -> null
                    }?.takeIf { link.isNotEmpty() }?.asStringSource()?.rememberString()
                    // ATTENTION DO NOT use composable functions in when branches
                    // it seems buggy (compose won't render ui properly)
                    // stranger part is that in this case if we use ? before takeIf then it will work! (`}.takeIf {` is  buggy but `}?.takeIf {` works!)
                    // maybe there is a bug in compose compiler, or maybe I'm missed something. if you read this ,and you know why! please let me know!
                )
                if (differentProtocol) {
                    Spacer(Modifier.height(6.dp))
                    Text("This is a valid link of a different protocol. Existing downloaded bytes cannot safely be attached to it. The original download will remain unchanged.",
                        color = myColors.warning, fontSize = myTextSizes.sm)
                    ActionButton(
                        text = "Open as a new download",
                        modifier = Modifier.fillMaxWidth(),
                        enabled = true,
                        onClick = {
                            val normalized = if (newFtp) "ftp://" + candidate.substringAfter("://")
                                else candidate
                            val newIntent = android.content.Intent(context,
                                com.abdownloadmanager.android.pages.add.AddDownloadActivity::class.java)
                                .setAction(android.content.Intent.ACTION_VIEW)
                                .setData(android.net.Uri.parse(normalized))
                            context.startActivity(newIntent)
                        },
                    )
                }
                if (link.isNotBlank() && !differentProtocol) {
                    val status = when {
                        checking -> "Checking source…"
                        response?.isFailure == true -> "Source check failed · tap Refresh or inspect error details."
                        response?.getOrNull()?.isSuccessFul == true -> "Source reachable · file identity checked separately."
                        else -> null
                    }
                    status?.let { Text(it,fontSize = myTextSizes.sm,
                        color = if (response?.isFailure == true) myColors.warning else myColors.onSurface) }
                }
                val name by downloadInputs.name.collectAsState()
                Spacer(Modifier.size(8.dp))
                NameTextField(
                    text = name,
                    setText = {
                        downloadInputs.setName(it)
                    },
                    errorText = when (canAddResult) {
                        CanEditDownloadResult.FileNameAlreadyExists -> Res.string.file_name_already_exists
                        CanEditDownloadResult.InvalidFileName -> Res.string.invalid_file_name
                        else -> null
                    }?.takeIf { name.isNotEmpty() }?.asStringSource()?.rememberString()
                )
                Spacer(Modifier.size(8.dp))
                Row(
                    modifier = Modifier,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RenderFileTypeAndSize(component.iconProvider, downloadInputs)
                    RenderResumeSupport(downloadInputs, Modifier.weight(1f))
                    ConfigActionsButtons(downloadInputs, component)
                }
                Spacer(Modifier.size(8.dp))
                MainActionButtons(component, downloadInputs)
                val showMoreSettings by downloadInputs.showMoreSettings.collectAsState()
                ExtraConfig(
                    onDismiss = {
                        downloadInputs.setShowMoreSettings(false)
                    },
                    configurables = downloadInputs.configurableList,
                    isOpened = showMoreSettings,
                )
            }
        }
    }
}

@Composable
fun BrowserImportButton(
    downloadUiState: EditDownloadInputs<*, *, *, *, *, *>,
) {
    val downloadPage = downloadUiState.currentDownloadItem.collectAsState().value.downloadPage
    IconActionButton(
        MyIcons.earth,
        Res.string.edit_download_update_from_download_page.asStringSource(),
        enabled = downloadPage != null,
        onClick = {
            downloadPage?.let {
                URLOpener.openUrl(it)
            }
        }
    )
}

@Composable
private fun RenderResumeSupport(
    editDownloadUiChecker: TAEditDownloadInputs,
    modifier: Modifier,
) {
    val checkResult by editDownloadUiChecker.responseResult.collectAsState()
    val fileInfo = checkResult?.getOrNull()?.takeIf { it.isSuccessFul }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.height(16.dp)
    ) {
        val lineModifier = Modifier
            .weight(1f)
            .height(1.dp)
            .background(myColors.onBackground / 10)
        Box(lineModifier)
        val canEditDownload by editDownloadUiChecker.canEdit.collectAsState()
        AnimatedVisibility(
            visible = canEditDownload && fileInfo != null,
        ) {
            fileInfo?.let { fileInfo ->
                val iconModifier = Modifier.padding(horizontal = 2.dp).size(10.dp)
                MyIcon(
                    icon = if (fileInfo.resumeSupport) MyIcons.check else MyIcons.clear,
                    contentDescription = null,
                    modifier = iconModifier,
                    tint = if (fileInfo.resumeSupport) myColors.success else myColors.error,
                )
            }
        }
        Box(lineModifier)
    }
}

@Composable
private fun MainConfigActionButton(
    text: String,
    modifier: Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    ActionButton(text, modifier, enabled, onClick)
}


@Composable
fun ConfigActionsButtons(
    downloadInputs: TAEditDownloadInputs,
    component: BaseEditDownloadComponent,
) {
    val showMoreSettings by downloadInputs.showMoreSettings.collectAsState()
    val checkResult by downloadInputs.responseResult.collectAsState()
    val lastError by component.lastErrorReason.collectAsState()
    val responseInfo = checkResult?.getOrNull()

    Row {
        IconActionButton(MyIcons.refresh, Res.string.refresh.asStringSource()) {
            downloadInputs.refresh()
        }
        Spacer(Modifier.width(6.dp))
        BrowserImportButton(downloadInputs)
        Spacer(Modifier.width(6.dp))
        IconActionButton(
            MyIcons.settings,
            Res.string.settings.asStringSource(),
            indicateActive = showMoreSettings,
            requiresAttention = responseInfo?.requireBasicAuth ?: false
        ) {
            downloadInputs.setShowMoreSettings(true)
        }
        lastError?.let { lastError ->
            Spacer(Modifier.width(6.dp))
            DownloadErrorInfoButton(
                onClick = component::openDownloadErrorDialog,
                reason = lastError,
                responseInfo = responseInfo,
            )
        }
    }
}

@Composable
private fun DownloadErrorInfoButton(
    onClick: () -> Unit,
    reason: DownloadErrorReason,
    responseInfo: IResponseInfo?,
) {
    val tooltipStringSource = reason.title.asStringSource()
    Tooltip(tooltipStringSource) {
        IconActionButton(
            onClick = {
                onClick()
            },
            contentDescription = tooltipStringSource,
            icon = if (responseInfo?.requireBasicAuth == true) {
                MyIcons.lock
            } else {
                MyIcons.question
            },
            contentColor = myColors.error,
        )
    }
}

@Composable
private fun MainActionButtons(
    component: AndroidEditDownloadComponent,
    editDownloadUiChecker: TAEditDownloadInputs,
) {
    Column(Modifier.fillMaxWidth()) {
        val verifying by component.verifying.collectAsState()
        val progress by component.verificationProgress.collectAsState()
        val verificationError by component.verificationError.collectAsState()
        val safeLink = if (editDownloadUiChecker is HttpEditDownloadInputs) {
            // Read all dependencies as Compose state before evaluating the synchronous guard.
            val current = editDownloadUiChecker.currentDownloadItem.collectAsState().value
            val edited = editDownloadUiChecker.editedDownloadItem.collectAsState().value
            val checked = editDownloadUiChecker.checkedCredentials.collectAsState().value
            val response = editDownloadUiChecker.responseInfo.collectAsState().value
            val loading = editDownloadUiChecker.isLinkLoading.collectAsState().value
            remember(current, edited, checked, response, loading) { editDownloadUiChecker.isSafeRetainedLinkChange() }
        } else if (editDownloadUiChecker is com.abdownloadmanager.android.ftp.FtpEditInputs) {
            val current by editDownloadUiChecker.currentDownloadItem.collectAsState()
            val edited by editDownloadUiChecker.editedDownloadItem.collectAsState()
            val checked by editDownloadUiChecker.checkedCredentials.collectAsState()
            val response by editDownloadUiChecker.responseResult.collectAsState()
            val loading by editDownloadUiChecker.isLinkLoading.collectAsState()
            val reason = remember(current,edited,checked,response,loading) { editDownloadUiChecker.editBlockReason() }
            reason?.let { Text(it,color = myColors.warning,modifier = Modifier.padding(bottom=8.dp)) }
            reason == null
        } else true
        val canVerify = if (editDownloadUiChecker is HttpEditDownloadInputs) {
            val current by editDownloadUiChecker.currentDownloadItem.collectAsState()
            val edited by editDownloadUiChecker.editedDownloadItem.collectAsState()
            val checked by editDownloadUiChecker.checkedCredentials.collectAsState()
            val response by editDownloadUiChecker.responseInfo.collectAsState()
            val loading by editDownloadUiChecker.isLinkLoading.collectAsState()
            remember(current, edited, checked, response, loading) { editDownloadUiChecker.canVerifyReplacement() }
        } else false
        if (verifying) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                LoadingIndicator(Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(progress?.let { "Checking saved bytes… $it%" } ?: "Checking new source…")
            }
        } else if (!safeLink && editDownloadUiChecker is HttpEditDownloadInputs) {
            Text(if (canVerify) "Size matches. Quick check uses at most 32 KiB of saved bytes."
                else "Checking requires a working direct link with the same size and byte-range support.",
                color = myColors.warning, modifier = Modifier.padding(bottom = 8.dp))
        }
        verificationError?.let { Text(it, color = myColors.warning, modifier = Modifier.padding(bottom = 8.dp)) }
        val candidateLink by editDownloadUiChecker.link.collectAsState()
        var moreChecks by remember(candidateLink) { mutableStateOf(false) }
        var confirmSkip by remember(candidateLink) { mutableStateOf(false) }
        val editable by component.acceptEdit.collectAsState()
        val validEdit by editDownloadUiChecker.canEdit.collectAsState()
        if (!safeLink && canVerify && !verifying && editable && validEdit) {
            ActionButton(text = if (moreChecks) "Hide options" else "More options",
                modifier = Modifier.fillMaxWidth(), onClick = { moreChecks = !moreChecks; confirmSkip = false })
            if (moreChecks) {
                ActionButton(text = "Full comparison (uses more data)", modifier = Modifier.fillMaxWidth(),
                    onClick = { component.onVerifyReplacement(full = true) })
                ActionButton(text = "Change without comparison", modifier = Modifier.fillMaxWidth(),
                    onClick = { confirmSkip = true })
                if (confirmSkip) {
                    Text("File identity is not confirmed. If the source differs, the final file may be corrupt.", color = myColors.warning)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton(text = "Cancel", modifier = Modifier.weight(1f), onClick = { confirmSkip = false })
                        ActionButton(text = "Change anyway", modifier = Modifier.weight(1f),
                            onClick = { confirmSkip = false; component.onVerifyReplacement(skip = true) })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        Row {
        val canEditResult by editDownloadUiChecker.canEditDownloadResult.collectAsState()

        val canEdit = run {
            val canBeEdited = editDownloadUiChecker.canEdit.collectAsState().value
            val componentAllowsEdit = component.acceptEdit.collectAsState().value
            canBeEdited && componentAllowsEdit && (safeLink || canVerify) && !verifying
        }
        val warnings = (canEditResult as? CanEditDownloadResult.CanEdit)?.warnings.orEmpty()
        Spacer(Modifier.width(8.dp))
        var showWarningPrompt by remember {
            mutableStateOf(false)
        }
        MainConfigActionButton(
            text = myStringResource(Res.string.cancel),
            modifier = Modifier.weight(1f),
            onClick = {
                component.onRequestClose()
            },
        )
        Spacer(Modifier.width(mySpacings.mediumSpace))
        Box(Modifier.weight(1f)) {
            if (showWarningPrompt) {
                WarningPrompt(
                    warnings = warnings,
                    onClose = {
                        showWarningPrompt = false
                    },
                    onConfirm = {
                        if (canEdit) {
                            component.onRequestEdit()
                        }
                    }
                )
            }
            PrimaryMainActionButton(
                text = if (!safeLink && canVerify) "Quick check & change" else myStringResource(Res.string.change),
                modifier = Modifier.fillMaxWidth(),
                enabled = canEdit,
                onClick = {
                    if (!safeLink && canVerify) {
                        component.onVerifyReplacement()
                    } else if (warnings.isNotEmpty()) {
                        showWarningPrompt = true
                    } else {
                        component.onRequestEdit()
                    }
                },
            )
        }
    }
    }
}

@Composable
fun WarningPrompt(
    warnings: List<CanEditWarnings>,
    onClose: () -> Unit,
    onConfirm: () -> Unit,
) {
    Popup(
        popupPositionProvider = rememberMyComponentRectPositionProvider(
            anchor = Alignment.TopStart,
            alignment = Alignment.TopEnd,
        ),
        onDismissRequest = onClose
    ) {
        val shape = myShapes.defaultRounded
        Box(
            Modifier
                .padding(vertical = 4.dp)
                .widthIn(max = 240.dp)
                .shadow(24.dp)
                .clip(shape)
                .border(1.dp, myColors.surface, shape)
                .background(myColors.menuGradientBackground)
                .padding(8.dp)
        ) {
            WithContentColor(myColors.onSurface) {
                Column {
                    Text(
                        myStringResource(Res.string.warning),
                        fontWeight = FontWeight.Bold,
                        color = myColors.warning
                    )
                    Spacer(Modifier.height(4.dp))
                    warnings.forEach {
                        Text(
                            it.asStringSource().rememberString(),
                            fontSize = myTextSizes.base,
                        )
                    }
                    Text(myStringResource(Res.string.warning_you_may_have_to_restart_the_download_later))
                    Spacer(Modifier.height(8.dp))
                    ActionButton(
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                        text = myStringResource(Res.string.change_anyway),
                        onClick = onConfirm,
                        borderColor = SolidColor(myColors.error),
                        contentColor = myColors.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun RenderFileTypeAndSize(
    iconProvider: FileIconProvider,
    editDownloadUiChecker: TAEditDownloadInputs,
) {
    val isLinkLoading by editDownloadUiChecker.isLinkLoading.collectAsState()
    val fileInfo by editDownloadUiChecker.responseInfo.collectAsState()
    val iconModifier = Modifier.size(mySpacings.iconSize)
    Box(Modifier) {
        AnimatedContent(
            targetState = isLinkLoading,
            transitionSpec = {
                fadeIn() togetherWith fadeOut()
            }
        ) { loading ->
            if (loading) {
                LoadingIndicator(iconModifier)
            } else {
                val icon = iconProvider.rememberIcon(editDownloadUiChecker.name.collectAsState().value)
                AnimatedContent(
                    fileInfo,
                ) { fileInfo ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WithContentAlpha(1f) {
                            if (fileInfo != null) {
                                MyIcon(
                                    icon,
                                    null,
                                    iconModifier
                                )

                                val size by editDownloadUiChecker.lengthStringFlow.collectAsState()
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    size.rememberString(),
                                    fontSize = myTextSizes.sm,
                                )
                            } else {
                                MyIcon(
                                    icon = MyIcons.question,
                                    contentDescription = null,
                                    modifier = iconModifier,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MyTextFieldIcon(
    icon: IconSource,
    onClick: (() -> Unit)? = null,
) {
    MyIcon(
        icon, null, Modifier
            .fillMaxHeight()
            .ifThen(onClick != null) {
                pointerHoverIcon(PointerIcon.Default)
                    .clickable { onClick.invoke() }
            }
            .wrapContentHeight()
            .padding(horizontal = 8.dp)
            .size(16.dp))
}


@Composable
private fun UrlTextField(
    text: String,
    setText: (String) -> Unit,
    modifier: Modifier = Modifier,
    errorText: String? = null,
) {
    MyTextFieldWithIcons(
        text,
        setText,
        myStringResource(Res.string.download_link),
        modifier = modifier.fillMaxWidth(),
        start = {
            MyTextFieldIcon(MyIcons.link)
        },
        end = {
            MyTextFieldIcon(MyIcons.paste) {
                setText(
                    ClipboardUtil.read()
                        .orEmpty()
                )
            }
        },
        errorText = errorText
    )
}

@Composable
private fun NameTextField(
    text: String,
    setText: (String) -> Unit,
    errorText: String? = null,
) {
    MyTextFieldWithIcons(
        text,
        setText,
        myStringResource(Res.string.name),
        modifier = Modifier.fillMaxWidth(),
        errorText = errorText,
    )
}

