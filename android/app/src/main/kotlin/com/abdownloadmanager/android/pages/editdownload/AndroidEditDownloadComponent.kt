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
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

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
    private val _verifying = MutableStateFlow(false)
    val verifying = _verifying.asStateFlow()
    private val _verificationProgress = MutableStateFlow<Int?>(null)
    val verificationProgress = _verificationProgress.asStateFlow()
    private val _verificationError = MutableStateFlow<String?>(null)
    val verificationError = _verificationError.asStateFlow()

    fun onVerifyReplacement(full: Boolean = false, skip: Boolean = false) {
        val inputs = editDownloadInputsFlow.value as? HttpEditDownloadInputs ?: return
        if (_verifying.value || !acceptEdit.value || !inputs.canEdit.value || !inputs.canVerifyReplacement()) return
        _verificationProgress.value = null
        val updater = inputs.verifiedReplacementUpdater(full, skip) { done, total ->
            _verificationProgress.value = if (total > 0) (done.toDouble() / total * 100).toInt().coerceIn(0, 100) else null
        }
        val config = inputs.downloadJobConfig.value
        _verifying.value = true
        _verificationError.value = null
        scope.launch {
            try {
                downloadSystem.editDownload(downloadId, updater, config)
                onRequestClose()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _verificationError.value = when (e.message) {
                    "New link contains different bytes. Existing download kept." -> "The saved bytes do not match this source. Your progress is unchanged."
                    "Saved partial is unavailable." -> "Saved partial is unavailable."
                    "New source does not return the same file size and byte ranges. Existing data kept." -> "The new source does not return the same size and valid ranges."
                    else -> "Could not verify the new source. Existing progress is unchanged."
                }
            } finally {
                _verifying.value = false
            }
        }
    }

    override fun onRequestEdit() {
        if (_verifying.value) return
        val inputs: TAEditDownloadInputs = editDownloadInputsFlow.value ?: return
        if (!inputs.canEdit.value) return
        if (inputs is HttpEditDownloadInputs && !inputs.isSafeRetainedLinkChange()) return
        if (inputs is com.abdownloadmanager.android.ftp.FtpEditInputs && inputs.editBlockReason() != null) return
        super.onRequestEdit()
    }

    sealed interface Effects {
    }
}
