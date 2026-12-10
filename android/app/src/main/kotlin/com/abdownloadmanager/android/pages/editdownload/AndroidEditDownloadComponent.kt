package com.abdownloadmanager.android.pages.editdownload

import com.abdownloadmanager.shared.downloaderinui.DownloaderInUiRegistry
import com.abdownloadmanager.shared.downloaderinui.http.edit.HttpEditDownloadInputs
import com.abdownloadmanager.shared.downloaderinui.edit.TAEditDownloadInputs
import com.abdownloadmanager.shared.pagemanager.DownloadErrorDialogManager
import com.abdownloadmanager.shared.pages.editdownload.BaseEditDownloadComponent
import com.abdownloadmanager.shared.util.mvi.ContainsEffects
import com.abdownloadmanager.shared.util.mvi.supportEffects
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.FileIconProvider
import com.arkivanov.decompose.ComponentContext
import ir.amirab.downloader.downloaditem.DownloadJobExtraConfig
import ir.amirab.downloader.downloaditem.IDownloadItem
import kotlinx.coroutines.flow.*

class AndroidEditDownloadComponent(
    ctx: ComponentContext,
    onRequestClose: () -> Unit,
    downloadId: Long,
    acceptEdit: StateFlow<Boolean>,
    onEdited: ((IDownloadItem) -> Unit, DownloadJobExtraConfig?) -> Unit,
    downloadSystem: DownloadSystem,
    downloaderInUiRegistry: DownloaderInUiRegistry,
    iconProvider: FileIconProvider,
    downloadErrorDialogManager: DownloadErrorDialogManager,
) : BaseEditDownloadComponent(
    ctx = ctx,
    downloadSystem = downloadSystem,
    downloaderInUiRegistry = downloaderInUiRegistry,
    iconProvider = iconProvider,
    onEdited = onEdited,
    onRequestClose = onRequestClose,
    downloadId = downloadId,
    acceptEdit = acceptEdit,
    downloadErrorDialogManager = downloadErrorDialogManager,
),
    ContainsEffects<AndroidEditDownloadComponent.Effects> by supportEffects() {
    override fun onRequestEdit() {
        val inputs: TAEditDownloadInputs = editDownloadInputsFlow.value ?: return
        if (!inputs.canEdit.value) return
        if (inputs is HttpEditDownloadInputs && !inputs.isSafeRetainedLinkChange()) return
        if (inputs is com.abdownloadmanager.android.ftp.FtpEditInputs && inputs.editBlockReason() != null) return
        super.onRequestEdit()
    }

    sealed interface Effects {
    }
}
