package com.abdownloadmanager.android.pages.home

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import com.abdownloadmanager.android.action.createOpenBrowserAction
import com.abdownloadmanager.android.pages.enterurl.AndroidEnterNewURLComponent
import com.abdownloadmanager.android.pages.home.sections.sort.DownloadSortBy
import com.abdownloadmanager.android.storage.HomePageStorage
import com.abdownloadmanager.android.util.AppInfo
import com.abdownloadmanager.android.util.pagemanager.IBrowserPageManager
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.action.createCheckForUpdateAction
import com.abdownloadmanager.shared.action.createDownloadFromClipboardAction
import com.abdownloadmanager.shared.action.createDummyExceptionAction
import com.abdownloadmanager.shared.action.createDummyMessageAction
import com.abdownloadmanager.shared.action.createNewDownloadAction
import com.abdownloadmanager.shared.action.createOpenAboutPage
import com.abdownloadmanager.shared.action.createOpenBatchDownloadAction
import com.abdownloadmanager.shared.action.createOpenOpenSourceThirdPartyLibrariesPage
import com.abdownloadmanager.shared.action.createOpenSettingsAction
import com.abdownloadmanager.shared.action.createOpenTranslatorsPageAction
import com.abdownloadmanager.shared.action.createPerHostSettingsPage
import com.abdownloadmanager.shared.action.createStartQueueGroupAction
import com.abdownloadmanager.shared.action.createStopAllAction
import com.abdownloadmanager.shared.action.createStopQueueGroupAction
import com.abdownloadmanager.shared.util.SharedConstants
import ir.amirab.util.URLOpener
import com.abdownloadmanager.shared.downloaderinui.DownloaderInUiRegistry
import com.abdownloadmanager.shared.pagemanager.AboutPageManager
import com.abdownloadmanager.shared.pagemanager.AddDownloadDialogManager
import com.abdownloadmanager.shared.pagemanager.BatchDownloadPageManager
import com.abdownloadmanager.shared.pagemanager.CategoryDialogManager
import com.abdownloadmanager.shared.pagemanager.DownloadDialogManager
import com.abdownloadmanager.shared.pagemanager.EditDownloadDialogManager
import com.abdownloadmanager.shared.pagemanager.EnterNewURLDialogManager
import com.abdownloadmanager.shared.pagemanager.FileChecksumDialogManager
import com.abdownloadmanager.shared.pagemanager.NotificationSender
import com.abdownloadmanager.shared.pagemanager.OpenSourceLibrariesPageManager
import com.abdownloadmanager.shared.pagemanager.PerHostSettingsPageManager
import com.abdownloadmanager.shared.pagemanager.QueuePageManager
import com.abdownloadmanager.shared.pagemanager.SettingsPageManager
import com.abdownloadmanager.shared.pagemanager.TranslatorsPageManager
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadCredentialsInUiProps
import com.abdownloadmanager.shared.pages.home.BaseHomeComponent
import com.abdownloadmanager.shared.pages.home.category.DefinedStatusCategories
import com.abdownloadmanager.shared.pages.home.category.DownloadStatusCategoryFilter
import com.abdownloadmanager.shared.pages.updater.UpdateComponent
import com.abdownloadmanager.shared.ui.widget.sort.Sort
import com.abdownloadmanager.shared.ui.widget.sort.sorted
import com.abdownloadmanager.shared.util.DownloadItemOpener
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.FileIconProvider
import com.abdownloadmanager.shared.util.category.Category
import com.abdownloadmanager.shared.util.category.CategoryManager
import com.abdownloadmanager.shared.util.category.DefaultCategories
import com.abdownloadmanager.shared.util.subscribeAsStateFlow
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.SlotNavigation
import com.arkivanov.decompose.router.slot.activate
import com.arkivanov.decompose.router.slot.childSlot
import com.arkivanov.decompose.router.slot.dismiss
import ir.amirab.SelectionUtil
import ir.amirab.downloader.db.QueueModel
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.monitor.CompletedDownloadItemState
import ir.amirab.downloader.monitor.IDownloadItemState
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import ir.amirab.downloader.queue.DownloadQueue
import ir.amirab.downloader.queue.QueueManager
import ir.amirab.downloader.queue.activeQueuesFlow
import ir.amirab.util.compose.action.buildMenu
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.flow.mapStateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import kotlin.collections.plus

class HomeComponent(
    componentContext: ComponentContext,
    downloadItemOpener: DownloadItemOpener,
    downloadDialogManager: DownloadDialogManager,
    editDownloadDialogManager: EditDownloadDialogManager,
    addDownloadDialogManager: AddDownloadDialogManager,
    fileChecksumDialogManager: FileChecksumDialogManager,
    queuePageManager: QueuePageManager,
    categoryDialogManager: CategoryDialogManager,
    notificationSender: NotificationSender,
    downloadSystem: DownloadSystem,
    categoryManager: CategoryManager,
    queueManager: QueueManager,
    openSourceLibrariesPageManager: OpenSourceLibrariesPageManager,
    translatorsPageManager: TranslatorsPageManager,
    private val settingsPageManager: SettingsPageManager,
    perHostSettingsPageManager: PerHostSettingsPageManager,
    private val browserPageManager: IBrowserPageManager,
    private val aboutPageManager: AboutPageManager,
    batchDownloadPageManager: BatchDownloadPageManager,
    defaultCategories: DefaultCategories,
    fileIconProvider: FileIconProvider,
    private val downloaderInUiRegistry: DownloaderInUiRegistry,
    private val updateComponent: UpdateComponent,
    private val homePageStorage: HomePageStorage,
) : BaseHomeComponent(
    componentContext,
    downloadItemOpener,
    downloadDialogManager,
    editDownloadDialogManager,
    addDownloadDialogManager,
    fileChecksumDialogManager,
    queuePageManager,
    categoryDialogManager,
    notificationSender,
    downloadSystem,
    categoryManager,
    queueManager,
    defaultCategories,
    fileIconProvider,
), EnterNewURLDialogManager {
    private val enterNewLinkNavigation = SlotNavigation<AndroidEnterNewURLComponent.Config>()
    val enterNewLinkSlot = childSlot(
        source = enterNewLinkNavigation,
        serializer = null,
        key = "enterNewLinkSlot",
        childFactory = { configuration, context ->
            AndroidEnterNewURLComponent(
                ctx = context,
                config = configuration,
                downloaderInUiRegistry = downloaderInUiRegistry,
                onCloseRequest = {
                    closeEnterNewURLWindow()
                },
                onRequestFinished = {
                    addDownloadDialogManager.openAddDownloadDialog(
                        links = listOf(AddDownloadCredentialsInUiProps(it))
                    )
                }
            )
        }
    ).subscribeAsStateFlow()

    override fun closeEnterNewURLWindow() {
        scope.launch {
            enterNewLinkNavigation.dismiss()
        }
    }

    override fun openEnterNewURLWindow() {
        scope.launch {
            enterNewLinkNavigation.activate(AndroidEnterNewURLComponent.Config)
        }
    }

    val downloadActions = AndroidDownloadActions(
        scope = scope,
        downloadSystem = downloadSystem,
        downloadDialogManager = downloadDialogManager,
        editDownloadDialogManager = editDownloadDialogManager,
        fileChecksumDialogManager = fileChecksumDialogManager,
        selections = selectionListItems,
        mainItem = selectionList.mapStateFlow {
            if (it.size == 1) it[0]
            else null
        },
        queueManager = queueManager,
        categoryManager = categoryManager,
        openFile = ::openFile,
        openWith = ::openWith,
        requestDelete = ::requestOwnerDelete,
        onRequestShareFiles = ::shareFiles,
        onResumeDownload = ::resumeDownload,
        onRestartDownloads = ::requestOwnerRestart,
        onEditDownload = ::requestOwnerEdit,
    )

    private suspend fun hasProtectedDownloads(ids: List<Long>): Boolean = ids.any { id ->
        (downloadSystem.getDownloadItemById(id) as? ir.amirab.downloader.downloaditem.http.HttpDownloadItem)?.continuityProtectionId != null
    }

    private fun requestOwnerDelete(ids: List<Long>) {
        scope.launch {
            if (hasProtectedDownloads(ids)) sendEffect(Effects.OwnerOverride("Delete protected downloads?", "Other devices may lose access to their saved parts.") { requestDelete(ids) })
            else requestDelete(ids)
        }
    }

    override suspend fun beforeConfirmedDelete(id: Long) {
        downloadSystem.releaseTransferProtectionForUser(id)
    }

    private fun requestOwnerRestart(ids: List<Long>) {
        scope.launch {
            val action: () -> Unit = { scope.launch {
                for (id in ids) {
                    downloadSystem.releaseTransferProtectionForUser(id)
                    downloadSystem.reset(id)
                    downloadSystem.userManualResume(id)
                }
            }; Unit }
            if (hasProtectedDownloads(ids)) sendEffect(Effects.OwnerOverride("Restart protected downloads?", "Restart discards existing progress. Other devices may lose access to those parts.", action))
            else action()
        }
    }

    private fun requestOwnerEdit(id: Long) {
        scope.launch {
            val action: () -> Unit = { scope.launch {
                downloadSystem.releaseTransferProtectionForUser(id)
                editDownloadDialogManager.openEditDownloadDialog(id)
            }; Unit }
            if (hasProtectedDownloads(listOf(id))) sendEffect(Effects.OwnerOverride("Edit protected download?", "Changing its source or location may invalidate the transfer on other devices.", action))
            else action()
        }
    }

    private fun shareFiles(finishedDownloads: List<CompletedDownloadItemState>) {
        finishedDownloads.mapNotNull {
            File(it.folder, it.name).takeIf { file -> file.exists() }
        }.takeIf { it.isNotEmpty() }?.let {
            sendEffect(Effects.ShareFiles(it))
        }

    }

    fun openBrowser() = browserPageManager.openBrowser(null)

    fun openSettings() = settingsPageManager.openSettings()

    fun openAbout() = aboutPageManager.openAboutPage()

    fun showDownloadDetails(item: IDownloadItemState) {
        if (item is ProcessingDownloadItemState) {
            scope.launch {
                if (!openProtectedDownload(item.id)) downloadDialogManager.openDownloadDialog(item.id)
            }
        } else {
            onItemClicked(item)
        }
    }

    fun showDownloads(status: DownloadStatusCategoryFilter) {
        filterState.queueFilter = null
        filterState.typeCategoryFilter = null
        filterState.statusFilter = status
        setIsShowingSearch(false)
    }

    fun onItemClicked(itemState: IDownloadItemState) {
        scope.launch {
            if (itemState is ProcessingDownloadItemState) {
                toggleDownload(itemState)
                return@launch
            }
            downloadItemOpener.openDownloadItem(itemState.id)
        }
    }

    suspend fun toggleDownload(dItem: ProcessingDownloadItemState) {
        when {
            dItem.canBeResumed() -> resumeDownload(dItem.id)
            dItem.canBePaused() -> downloadSystem.manualPause(dItem.id)
        }
    }

    private suspend fun resumeDownload(id: Long) {
        if (!openProtectedDownload(id, resume = true)) downloadSystem.userManualResume(id)
    }

    fun resumeOrdinaryDownload(id: Long) {
        scope.launch {
            downloadSystem.releaseTransferProtectionForUser(id)
            downloadSystem.userManualResume(id)
        }
    }

    private suspend fun openProtectedDownload(id: Long, resume: Boolean = false): Boolean {
        val item = downloadSystem.getDownloadItemById(id)
            as? ir.amirab.downloader.downloaditem.http.HttpDownloadItem ?: return false
        val transferId = item.continuityProtectionId ?: return false
        clearSelection()
        sendEffect(Effects.ResumeProtectedDownload(id, item.name, transferId, resume))
        return true
    }

    private val _selectedSort = homePageStorage.sortBy
    val selectedSort = _selectedSort.asStateFlow()
    fun setSelectedSort(
        sort: Sort<DownloadSortBy>
    ) {
        if (sort.cell in possibleSorts) {
            _selectedSort.value = sort
        }
    }

    val filterMode = derivedStateOf {
        val queueFilter = filterState.queueFilter
        val statusFilter = filterState.statusFilter
        val categoryFilter = filterState.typeCategoryFilter
        if (queueFilter != null) {
            FilterMode.Queue(queueFilter)
        } else {
            FilterMode.Status(statusFilter, categoryFilter)
        }
    }

    val sortedDownloadList = combine(
        downloadList,
        selectedSort,
        snapshotFlow { filterMode.value },
    ) { downloadList, sortBy, filterMode ->
        when (filterMode) {
            is FilterMode.Status -> {
                sortBy.sorted(downloadList)
            }

            is FilterMode.Queue -> {
                val byId = downloadList.associateBy { it.id }
                filterMode.queue.queueItems.mapNotNull { byId[it] }
            }
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    fun onRequestSelectInside(visible: List<IDownloadItemState>) {
        SelectionUtil.toggleSelectInside(
            selectionList = selectionList.value,
            fullSortedList = visible,
            getId = {
                it.id
            }
        )?.let {
            newSelection(it)
        }
    }

    fun onRequestInvertSelection(visible: List<IDownloadItemState>) {
        val selected = selectionList.value.toHashSet()
        newSelection(visible.mapNotNull { if (it.id in selected) null else it.id })
    }

    val allStatuseFilters = DefinedStatusCategories.values()
    val currentStatusIndexInList by derivedStateOf {
        allStatuseFilters.indexOf(filterState.statusFilter)
    }

    fun switchToNewStatus(value: Int) {
        filterState.statusFilter = allStatuseFilters[
            value.coerceIn(allStatuseFilters.indices)
        ]
    }

    private val _isShowingSearch: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isShowingSearch = _isShowingSearch.asStateFlow()
    fun setIsShowingSearch(shown: Boolean) {
        if (!shown) {
            filterState.textToSearch = ""
        } else {
            closePopups()
        }
        _isShowingSearch.value = shown
    }

    private val currentActivePopup = MutableStateFlow<HomePopups?>(null)
    fun onOverlayClicked() {
        closePopups()
    }

    fun closePopups() {
        currentActivePopup.value = null
    }

    val isMainMenuShowing = currentActivePopup.mapStateFlow {
        it == HomePopups.MainMenu
    }

    fun setIsMainMenuShowing(value: Boolean) {
        currentActivePopup.value = HomePopups.MainMenu.takeIf { value }
    }

    val isCategoryFilterShowing = currentActivePopup.mapStateFlow {
        it == HomePopups.FilterMenu
    }

    fun setIsCategoryFilterShowing(value: Boolean) {
        currentActivePopup.value = HomePopups.FilterMenu.takeIf { value }
    }

    val isSortMenuShowing = currentActivePopup.mapStateFlow {
        it == HomePopups.SortMenu
    }

    fun setIsSortMenuShowing(value: Boolean) {
        currentActivePopup.value = HomePopups.SortMenu.takeIf { value }
    }

    val isAddMenuShowing = currentActivePopup.mapStateFlow {
        it == HomePopups.AddMenu
    }

    fun setIsAddMenuShowing(value: Boolean) {
        currentActivePopup.value = HomePopups.AddMenu.takeIf { value }
    }


    val activeQueuesFlow = queueManager.activeQueuesFlow()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val helpMenu = buildMenu {
        item("Developer · GitHub".asStringSource(), MyIcons.info) {
            URLOpener.openUrl("https://github.com/amroalhamedi2022-hue")
        }
        item(Res.string.hyperget_project_help.asStringSource(), MyIcons.question) {
            URLOpener.openUrl("https://github.com/amroalhamedi2022-hue/personal-download-manager")
        }
        item(Res.string.hyperget_report_feedback.asStringSource(), MyIcons.info) {
            URLOpener.openUrl(SharedConstants.projectSourceCode.trimEnd('/') + "/issues")
        }
        separator()
        +createOpenOpenSourceThirdPartyLibrariesPage(openSourceLibrariesPageManager = openSourceLibrariesPageManager)
        +createOpenTranslatorsPageAction(opeTranslatorsPageManager = translatorsPageManager)

        separator()
        +createCheckForUpdateAction(updateComponent)
        +createOpenAboutPage(aboutPageManager)
    }

    val mainMenu = buildMenu {
        +createOpenBrowserAction(browserPageManager = browserPageManager)
        separator()
        +createStopAllAction(scope, downloadSystem, {}, activeQueuesFlow)
        separator()
        subMenu(
            title = Res.string.delete.asStringSource(),
            icon = MyIcons.remove
        ) {
            item(Res.string.all_missing_files.asStringSource()) {
                requestDelete(downloadSystem.getListOfDownloadThatMissingFileOrHaveNotProgress().map { it.id })
            }
            item(Res.string.all_finished.asStringSource()) {
                requestDelete(downloadSystem.getFinishedDownloadIds())
            }
            item(Res.string.all_unfinished.asStringSource()) {
                requestDelete(downloadSystem.getUnfinishedDownloadIds())
            }
            item(Res.string.entire_list.asStringSource()) {
                requestDelete(downloadSystem.getAllDownloadIds())
            }
        }
        separator()
        +createStartQueueGroupAction(scope, queueManager)
        +createStopQueueGroupAction(scope, activeQueuesFlow)
        if (AppInfo.isInDebugMode) {
            separator()
            +createDummyMessageAction(notificationSender)
            +createDummyExceptionAction()
        }
        separator()
        +createPerHostSettingsPage(perHostSettingsPageManager = perHostSettingsPageManager)
        +createOpenSettingsAction(settingsPageManager = settingsPageManager)
        separator()
        subMenu(Res.string.help.asStringSource(), MyIcons.question) {
            item("Developer · GitHub".asStringSource(), MyIcons.info) {
                URLOpener.openUrl("https://github.com/amroalhamedi2022-hue")
            }
            item(Res.string.hyperget_project_help.asStringSource(), MyIcons.question) {
                URLOpener.openUrl(SharedConstants.projectSourceCode)
            }
            item(Res.string.hyperget_report_feedback.asStringSource(), MyIcons.info) {
                URLOpener.openUrl(SharedConstants.projectSourceCode.trimEnd('/') + "/issues")
            }
            separator()
            +createOpenOpenSourceThirdPartyLibrariesPage(openSourceLibrariesPageManager = openSourceLibrariesPageManager)
            +createOpenTranslatorsPageAction(opeTranslatorsPageManager = translatorsPageManager)

            separator()
            +createCheckForUpdateAction(updateComponent)
            +createOpenAboutPage(aboutPageManager)
        }
    }
    private val _bulkLinksVisible = MutableStateFlow(false)
    val bulkLinksVisible = _bulkLinksVisible.asStateFlow()

    fun openBulkLinks() {
        closePopups()
        _bulkLinksVisible.value = true
    }

    fun closeBulkLinks() {
        _bulkLinksVisible.value = false
    }

    fun reviewBulkLinks(links: List<String>) {
        val downloads = links.mapNotNull { link ->
            downloaderInUiRegistry.bestMatchForThisLink(link)
                ?.createMinimumCredentials(link)
                ?.let { AddDownloadCredentialsInUiProps(it) }
        }
        closeBulkLinks()
        this.addDownloadDialogManager.openAddDownloadDialog(downloads)
    }

    val addMenu = buildMenu {
        item(Res.string.hyperget_bulk_links.asStringSource(), MyIcons.link) {
            openBulkLinks()
        }
        +createDownloadFromClipboardAction(addDownloadDialogManager = addDownloadDialogManager)
        +createNewDownloadAction(enterNewURLDialogManager = enterNewURLDialogManager)
        +createOpenBatchDownloadAction(batchDownloadPageManager = batchDownloadPageManager)
    }

    val isOverlayVisible = currentActivePopup.mapStateFlow {
        it != null
    }

    val possibleSorts = listOf(
        DownloadSortBy.DataAdded,
        DownloadSortBy.Name,
        DownloadSortBy.Size,
        DownloadSortBy.Status,
    )

    fun startQueue(id: Long) {
        scope.launch {
            queueManager.getQueue(id).start()
        }
    }

    fun stopQueue(id: Long) {
        scope.launch {
            queueManager.getQueue(id).stop()
        }
    }

    private fun getCurrentDownloadQueue(): DownloadQueue? {
        val queueId = (filterMode.value as? FilterMode.Queue)?.queue?.id ?: return null
        return runCatching { queueManager.getQueue(queueId) }.getOrNull()
    }

    fun reorderQueueItemsUp() {
        val downloadQueue = getCurrentDownloadQueue() ?: return
        val itemsToMove = selectionList.value
        downloadQueue.moveUp(itemsToMove)
        val queueItems = downloadQueue.queueModel.value.queueItems
        val firstItemId = queueItems.firstOrNull { itemsToMove.contains(it) }
        firstItemId?.let {
            scope.launch {
                sendEffect(BaseHomeComponent.Effects.Common.ScrollToDownloadItem(it, true))
            }
        }
    }

    fun reorderQueueItemsDown() {
        val downloadQueue = getCurrentDownloadQueue() ?: return
        val itemsToMove = selectionList.value
        downloadQueue.moveDown(itemsToMove)
        val queueItems = downloadQueue.queueModel.value.queueItems
        val lastItemId = queueItems.lastOrNull { itemsToMove.contains(it) }
        lastItemId?.let {
            sendEffect(BaseHomeComponent.Effects.Common.ScrollToDownloadItem(it, true))
        }
    }

    fun reorderQueueItems(fromIndex: Int, toIndex: Int) {
        val downloadQueue = getCurrentDownloadQueue() ?: return
        val currentDraggingItem = runCatching {
            downloadQueue.getQueueItemFromOrder(fromIndex)
        }.getOrNull()
        val listOfIds = selectionList.value
            .let {
                if (currentDraggingItem != null && !it.contains(currentDraggingItem)) {
                    it.plus(currentDraggingItem)
                } else {
                    it
                }
            }

        val delta = toIndex - fromIndex
        downloadQueue.move(
            listOfIds, delta
        )
        val queueItems = downloadQueue.queueModel.value.queueItems
        val itemToScroll = if (delta > 0) {
            queueItems.lastOrNull { listOfIds.contains(it) }
        } else {
            queueItems.firstOrNull { listOfIds.contains(it) }
        }
        itemToScroll?.let {
            sendEffect(BaseHomeComponent.Effects.Common.ScrollToDownloadItem(it))
        }
    }

    fun removeQueueItems() {
        val downloadQueue = getCurrentDownloadQueue() ?: return
        val itemsToRemove = selectionList.value
        downloadQueue.removeFromQueue(itemsToRemove)
    }

    fun revealItem(downloadId: Long) {
        scope.launch {
            sendEffect(BaseHomeComponent.Effects.Common.ScrollToDownloadItem(downloadId))
        }
    }

    override val enterNewURLDialogManager: EnterNewURLDialogManager
        get() = this

    sealed interface FilterMode {
        data class Status(
            val downloadStatus: DownloadStatusCategoryFilter,
            val category: Category?,
        ) : FilterMode

        data class Queue(
            val queue: QueueModel,
        ) : FilterMode
    }

    sealed interface Effects : BaseHomeComponent.Effects.PlatformEffects {
        data class OwnerOverride(val title: String, val warning: String, val proceed: () -> Unit) : Effects
        data class ResumeProtectedDownload(val id: Long, val name: String, val transferId: String, val resume: Boolean = false) : Effects
        data class ShareFiles(
            val files: List<File>,
        ) : Effects
    }
}

sealed interface HomePopups {
    data object AddMenu : HomePopups
    data object MainMenu : HomePopups
    data object SortMenu : HomePopups
    data object FilterMenu : HomePopups
}
