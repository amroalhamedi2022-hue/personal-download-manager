package com.abdownloadmanager.android.ftp

import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.downloaderinui.*
import com.abdownloadmanager.shared.downloaderinui.add.*
import com.abdownloadmanager.shared.downloaderinui.edit.*
import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.ui.configurable.item.StringConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.ToggleableSpeedLimitConfigurable
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.FilenameFixer
import com.abdownloadmanager.shared.util.SizeAndSpeedUnitProvider
import com.abdownloadmanager.shared.util.convertPositiveSpeedToHumanReadable
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsItem
import ir.amirab.downloader.connection.IResponseInfo
import ir.amirab.downloader.downloaditem.*
import ir.amirab.downloader.ftp.*
import ir.amirab.downloader.monitor.*
import ir.amirab.downloader.part.PartDownloadStatus
import ir.amirab.util.FileNameValidator
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.flow.combineStateFlows
import ir.amirab.util.flow.mapTwoWayStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

data class FtpResponse(val length: Long?) : IResponseInfo {
    override val isSuccessFul = true
    override val requiresAuth = false
    override val requireBasicAuth = false
    // SIZE/MDTM do not guarantee REST; the transport enforces identity before resuming.
    override val resumeSupport = false
    override val isWebPage = false
    override val unsuccessFullException: Throwable? = null
}

class FtpLinkChecker(initial: FtpDownloadCredentials, private val vault: AndroidFtpCredentialVault) :
    LinkChecker<FtpDownloadCredentials, FtpResponse, DownloadSize.Bytes>(initial) {
    override val suggestedName = MutableStateFlow<String?>(null)
    override val downloadSize = MutableStateFlow<DownloadSize.Bytes?>(null)
    override fun acceptsLink(link: String) = runCatching { parseFtpFileUri(link) }.isSuccess
    override fun isValidCredentials(credentials: FtpDownloadCredentials): Boolean =
        super.isValidCredentials(credentials) &&
            (credentials.username == "anonymous" || credentials.credentialRef != null)
    override suspend fun actualCheck(credentials: FtpDownloadCredentials): FtpResponse = withContext(Dispatchers.IO) {
        val login = vault.resolve(credentials)
        FtpResponse(FtpTransferClient().inspectRemote(credentials.link, login.username, login.password).size)
    }
    override fun infoUpdated(responseInfo: FtpResponse?) {
        suggestedName.value = runCatching { parseFtpFileUri(credentials.value.link).path.substringAfterLast('/') }
            .getOrNull()?.let(FilenameFixer::fix)?.takeIf { it.isNotBlank() && it != "." && it != ".." }
        downloadSize.value = responseInfo?.length?.takeIf { it >= 0 }?.let(DownloadSize::Bytes)
    }
}

class FtpNewChecker(initial: FtpDownloadCredentials, factory: LinkCheckerFactory<FtpDownloadCredentials, FtpResponse, DownloadSize.Bytes, FtpLinkChecker>,
    folder: String, name: String, system: DownloadSystem, scope: CoroutineScope) :
    NewDownloadUiChecker<FtpDownloadCredentials, FtpResponse, DownloadSize.Bytes, FtpLinkChecker>(initial, factory, folder, name, system, scope)

object FtpMapper : CredentialAndItemMapper<FtpDownloadCredentials, FtpDownloadItem> {
    override fun itemToCredentials(item: FtpDownloadItem) =
        FtpDownloadCredentials(item.link, item.downloadPage, item.username, item.credentialRef)
    override fun appliedCredentialsToItem(item: FtpDownloadItem, credentials: FtpDownloadCredentials) = item.withCredentials(credentials)
    override fun itemWithEditedName(item: FtpDownloadItem, name: String) = item.copy(name = name)
    override fun credentialsWithEditedLink(credentials: FtpDownloadCredentials, link: String): FtpDownloadCredentials {
        // A new link may address another account/server; do not transfer saved secrets.
        return credentials.copy(link = link.trim(), credentialRef =
            if (FtpEditPolicy.sameFile(link,credentials.link)) credentials.credentialRef else null)
    }
}

private fun ftpSettings(
    credentials: MutableStateFlow<FtpDownloadCredentials>,
    speed: MutableStateFlow<Long>,
    units: SizeAndSpeedUnitProvider,
    vault: AndroidFtpCredentialVault
): List<Configurable<*>> = listOf(
    StringConfigurable(
        Res.string.username.asStringSource(), Res.string.hyperget_ftp_username_info.asStringSource(),
        credentials.mapTwoWayStateFlow(
            map = { it.username },
            unMap = { copy(username = it.ifBlank { "anonymous" }, credentialRef = if (username == it) credentialRef else null) }
        ), describe = { "".asStringSource() },
        validate = { it.length <= 1024 && it.none { char -> char.code < 32 } }
    ),
    StringConfigurable(
        Res.string.password.asStringSource(), Res.string.hyperget_ftp_password_info.asStringSource(),
        credentials.mapTwoWayStateFlow(
            map = { "" }, // Never prefill or reveal an existing saved password.
            unMap = { copy(credentialRef = vault.save(link, username, it)) }
        ), describe = { "".asStringSource() },
        validate = { password -> password.length <= 4096 && password.none { it == '\r' || it == '\n' || it == '\u0000' } &&
            runCatching { parseFtpFileUri(credentials.value.link) }.isSuccess },
        isSecret = true
    ),
    ToggleableSpeedLimitConfigurable(
        Res.string.download_item_settings_speed_limit.asStringSource(),
        Res.string.download_item_settings_speed_limit_description.asStringSource(),
        backedBy = speed,
        describe = { if (it == 0L) Res.string.unlimited.asStringSource()
            else convertPositiveSpeedToHumanReadable(it, units.speedUnit.value).asStringSource() }
    )
)

class FtpNewInputs(checker: FtpNewChecker, private val units: SizeAndSpeedUnitProvider, vault: AndroidFtpCredentialVault) :
    NewDownloadInputs<FtpDownloadItem, FtpDownloadCredentials, FtpResponse, DownloadSize.Bytes, FtpLinkChecker>(checker) {
    private val speed = MutableStateFlow(0L)
    override val downloadItem: StateFlow<FtpDownloadItem> = combineStateFlows(credentials, folder, name, downloadSize, speed) { c, f, n, size, rate ->
        FtpDownloadItem(id = -1, folder = f, name = n, link = c.link, downloadPage = c.downloadPage,
            username = c.username, credentialRef = c.credentialRef,
            contentLength = size?.bytes ?: IDownloadItem.LENGTH_UNKNOWN, dateAdded = openedTime,
            preferredConnectionCount = 1, speedLimit = rate)
    }
    override val downloadJobConfig: StateFlow<DownloadJobExtraConfig?> = MutableStateFlow(null)
    override val configurableList = ftpSettings(credentials, speed, units, vault)
    override fun applyHostSettingsToExtraConfig(extraConfig: PerHostSettingsItem) {
        extraConfig.speedLimit?.let { speed.value = it.coerceAtLeast(0) }
    }
    override fun downloadSizeToStringSource(downloadSize: DownloadSize.Bytes) = downloadSize.asStringSource(units.sizeUnit.value)
}

class FtpEditChecker(current: MutableStateFlow<FtpDownloadItem>, edited: MutableStateFlow<FtpDownloadItem>,
    checker: FtpLinkChecker, conflict: DownloadConflictDetector, scope: CoroutineScope) :
    EditDownloadChecker<FtpDownloadItem, FtpDownloadCredentials, FtpResponse, DownloadSize.Bytes, FtpLinkChecker>(
        current, edited, checker, conflict, scope
    ) {
    override fun check() {
        val old = currentDownloadItem.value
        val new = editedDownloadItem.value
        _canEditResult.value = when {
            old == new -> CanEditDownloadResult.NothingChanged
            !linkChecker.isValidCredentials(FtpMapper.itemToCredentials(new)) -> CanEditDownloadResult.InvalidURL
            !FileNameValidator.isValidFileName(new.name) -> CanEditDownloadResult.InvalidFileName
            (old.name != new.name || old.folder != new.folder) && conflictDetector.checkAlreadyExists(old, new) -> CanEditDownloadResult.FileNameAlreadyExists
            else -> CanEditDownloadResult.CanEdit(emptyList())
        }
    }
}

class FtpEditInputs(current: MutableStateFlow<FtpDownloadItem>, edited: MutableStateFlow<FtpDownloadItem>,
    private val units: SizeAndSpeedUnitProvider, vault: AndroidFtpCredentialVault,
    conflict: DownloadConflictDetector, scope: CoroutineScope, factory: FtpDownloaderInUi) :
    EditDownloadInputs<FtpDownloadItem, FtpDownloadCredentials, FtpResponse, DownloadSize.Bytes, FtpLinkChecker, FtpMapper>(
        current, edited, FtpMapper, scope, conflict, factory, factory
    ) {
    override val downloadJobConfig: StateFlow<DownloadJobExtraConfig?> = MutableStateFlow(null)
    val checkedCredentials = linkChecker.checkedCredentials

    /** Human-readable reason separate from URL syntax and network failure. */
    fun editBlockReason(): String? {
        val old = currentDownloadItem.value
        val new = editedDownloadItem.value
        if (runCatching { parseFtpFileUri(new.link) }.isFailure)
            return "Enter a valid FTP file URL, including the file path."
        if (!linkChecker.isValidCredentials(FtpMapper.itemToCredentials(new)))
            return "FTP login required. Enter the username and password in Settings."
        val retained = FtpEditPolicy.requiresRetainedIdentity(old)
        if (retained && !FtpEditPolicy.retainsIdentity(old,new))
            return "This download has retained data. A different FTP server, file, account or destination cannot be verified safely. Keep the original task or create a new download."
        if (FtpMapper.itemToCredentials(old) != FtpMapper.itemToCredentials(new)) {
            if (linkChecker.isLoading.value) return "Checking the FTP server…"
            if (checkedCredentials.value != FtpMapper.itemToCredentials(new) ||
                linkChecker.responseResult.value?.getOrNull()?.isSuccessFul != true)
                return "Verify the new FTP link and login using Refresh before saving."
            val size = linkChecker.downloadSize.value?.bytes
            if (retained && old.contentLength >= 0 && size != old.contentLength)
                return "The remote file size is different or unknown. Existing bytes are protected."
        }
        return null
    }
    override val configurableList = ftpSettings(credentials,
        edited.mapTwoWayStateFlow(map = { it.speedLimit }, unMap = { copy(speedLimit = it) }), units, vault)
    override fun applyEditedItemTo(item: FtpDownloadItem) {
        check(editBlockReason() == null) { "Unsafe FTP edit" }
        val new = editedDownloadItem.value
        if (!FtpEditPolicy.requiresRetainedIdentity(item) &&
            checkedCredentials.value == FtpMapper.itemToCredentials(new)) {
            item.contentLength = linkChecker.downloadSize.value?.bytes ?: IDownloadItem.LENGTH_UNKNOWN
        }
        item.link = new.link
        item.name = new.name
        item.folder = new.folder
        item.username = new.username
        item.credentialRef = new.credentialRef
        item.speedLimit = new.speedLimit
        item.downloadPage = new.downloadPage
    }
    override fun downloadSizeToStringSource(downloadSize: DownloadSize.Bytes) = downloadSize.asStringSource(units.sizeUnit.value)
}

class FtpDownloaderInUi(downloader: FtpDownloader, private val units: SizeAndSpeedUnitProvider,
    private val vault: AndroidFtpCredentialVault) :
    DownloaderInUi<FtpDownloadCredentials, FtpResponse, DownloadSize.Bytes, FtpLinkChecker, FtpDownloadItem,
        FtpNewInputs, FtpEditInputs, FtpMapper, FtpDownloadJob, FtpDownloader>(downloader) {
    override val name: StringSource = "FTP".asStringSource()
    override fun acceptDownloadCredentials(item: IDownloadCredentials) = item is FtpDownloadCredentials || item is FtpDownloadItem
    override fun supportsThisLink(link: String) = runCatching { parseFtpFileUri(link) }.isSuccess
    override fun createMinimumCredentials(link: String) = FtpDownloadCredentials(link.trim())
    override fun createLinkChecker(initialCredentials: FtpDownloadCredentials) = FtpLinkChecker(initialCredentials, vault)
    override fun newDownloadUiChecker(initialCredentials: FtpDownloadCredentials, initialFolder: String,
        initialName: String, downloadSystem: DownloadSystem, scope: CoroutineScope) =
        FtpNewChecker(initialCredentials, this, initialFolder, initialName, downloadSystem, scope)
    override fun createNewDownloadInputs(initialCredentials: FtpDownloadCredentials, initialFolder: String,
        initialName: String, downloadSystem: DownloadSystem, scope: CoroutineScope) =
        FtpNewInputs(newDownloadUiChecker(initialCredentials, initialFolder, initialName, downloadSystem, scope), units, vault)
    override fun createEditDownloadChecker(currentDownloadItem: MutableStateFlow<FtpDownloadItem>,
        editedDownloadItem: MutableStateFlow<FtpDownloadItem>, linkChecker: FtpLinkChecker,
        conflictDetector: DownloadConflictDetector, scope: CoroutineScope) =
        FtpEditChecker(currentDownloadItem, editedDownloadItem, linkChecker, conflictDetector, scope)
    override fun createEditDownloadInputs(currentDownloadItem: MutableStateFlow<FtpDownloadItem>,
        editedDownloadItem: MutableStateFlow<FtpDownloadItem>, conflictDetector: DownloadConflictDetector, scope: CoroutineScope) =
        FtpEditInputs(currentDownloadItem, editedDownloadItem, units, vault, conflictDetector, scope, this)
    override fun createBareDownloadItem(credentials: FtpDownloadCredentials, basicDownloadItem: BasicDownloadItem) =
        FtpDownloadItem(id = -1, folder = basicDownloadItem.folder, name = basicDownloadItem.name,
            link = credentials.link, downloadPage = credentials.downloadPage, username = credentials.username,
            credentialRef = credentials.credentialRef, contentLength = basicDownloadItem.contentLength,
            preferredConnectionCount = 1, speedLimit = basicDownloadItem.speedLimit, fileChecksum = basicDownloadItem.fileChecksum)
    override fun createProcessingDownloadItemState(props: ProcessingDownloadItemFactoryInputs<FtpDownloadJob>): ProcessingDownloadItemState {
        val job = props.downloadJob
        val item = job.downloadItem
        val size = item.contentLength
        val progress = job.getDownloadedSize().coerceAtLeast(0)
        val fraction = if (size > 0) ((progress.toDouble() / size) * 100).toInt().coerceIn(0,100) else null
        return RangeBasedProcessingDownloadItemState(
            id = item.id, folder = item.folder, name = item.name, downloadLink = item.link,
            contentLength = size, saveLocation = item.name, dateAdded = item.dateAdded, startTime = item.startTime ?: -1L,
            completeTime = item.completeTime ?: -1L, status = job.status.value, speed = props.speed,
            parts = listOf(UiRangedPart(id = 0L, status = if (job.isDownloadActive.value) PartDownloadStatus.ReceivingData else PartDownloadStatus.IDLE,
                howMuchProceed = progress, percent = fraction, length = size.takeIf { it >= 0 }, partSpace = 1f)),
            supportResume = null, isWaiting = props.isWaiting)
    }
}
