package com.abdownloadmanager.android.pages.home

import androidx.activity.compose.BackHandler
import com.abdownloadmanager.android.pages.continuity.HomeTransferRunner
import com.abdownloadmanager.android.pages.continuity.AndroidContinuity
import ir.amirab.downloader.continuity.ContinuityQueueStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.abdownloadmanager.android.pages.add.BulkLinksDialog
import com.abdownloadmanager.android.ui.GlassSurface
import com.abdownloadmanager.android.ui.LiquidProgressClock
import com.abdownloadmanager.shared.pages.home.category.DefinedStatusCategories
import com.abdownloadmanager.shared.ui.widget.rememberMyComponentRectPositionProvider
import ir.amirab.util.compose.IconSource
import com.abdownloadmanager.android.ui.hyperGetGlass
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.em
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.roundToInt
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.monitor.statusOrFinished
import ir.amirab.downloader.monitor.IDownloadItemState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.abdownloadmanager.android.pages.enterurl.EnterNewURLPage
import com.abdownloadmanager.android.pages.home.sections.sort.RenderSortMenu
import com.abdownloadmanager.android.ui.menu.RenderMenuInSinglePage
import com.abdownloadmanager.android.ui.page.PageFooter
import com.abdownloadmanager.android.ui.page.PageUi
import com.abdownloadmanager.android.ui.page.PageHeader
import com.abdownloadmanager.android.ui.page.rememberHeaderAlpha
import com.abdownloadmanager.android.util.AndroidIntentUtils
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.pages.home.BaseHomeComponent
import com.abdownloadmanager.shared.pages.home.CategoryDeletePromptState
import com.abdownloadmanager.shared.pages.home.ConfirmPromptState
import com.abdownloadmanager.shared.pages.home.DeletePromptState
import com.abdownloadmanager.shared.ui.widget.rememberMyComponentCustomRectPositionProvider
import com.abdownloadmanager.shared.util.OnFullyDismissed
import com.abdownloadmanager.shared.util.ResponsiveDialog
import com.abdownloadmanager.shared.util.mvi.HandleEffects
import com.abdownloadmanager.shared.util.rememberChild
import com.abdownloadmanager.shared.util.rememberResponsiveDialogState
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.mySpacings
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.modifiers.silentClickable
import ir.amirab.util.compose.resources.myStringResource
import kotlinx.coroutines.launch


@Composable
fun HomePage(component: HomeComponent) {
    val selectionList by component.selectionList.collectAsState()
    val density = LocalDensity.current
    var contentPaddingValues by remember {
        mutableStateOf(PaddingValues.Zero)
    }
    val topPaddingInDp = contentPaddingValues.calculateTopPadding()
    val bottomPaddingInDp = contentPaddingValues.calculateBottomPadding()
    var showDeletePromptState by remember {
        mutableStateOf(null as DeletePromptState?)
    }
    var showDeleteCategoryPromptState by remember {
        mutableStateOf(null as CategoryDeletePromptState?)
    }
    var showConfirmPrompt by remember {
        mutableStateOf(null as ConfirmPromptState?)
    }
    val lazyListState = rememberLazyListState()
    val downloadList by component.sortedDownloadList.collectAsState()
    val unfinished by component.activeDownloadList.collectAsState()
    val completed by component.completedList.collectAsState()
    val history = remember(completed) { CompletedHistory(completed) }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val direction = LocalLayoutDirection.current
    var showContinuity by remember { mutableStateOf(false) }
    var showAssembly by remember { mutableStateOf(false) }
    var selectedContinuityTask by remember { mutableStateOf<String?>(null) }
    var continuitySource by remember { mutableStateOf<Triple<Long,String,String>?>(null) }
    var protectedResume by remember { mutableStateOf<Pair<Long, String>?>(null) }
    val transferActive by HomeTransferRunner.active.collectAsState()
    val transferMessages by HomeTransferRunner.messages.collectAsState()
    val isOverlayVisible by component.isOverlayVisible.collectAsState()
    val drawerOpen by component.isMainMenuShowing.collectAsState()
    var continuitySummary by remember { mutableStateOf<ir.amirab.downloader.continuity.ContinuityQueueSummary?>(null) }
    var importedContinuity by remember { mutableStateOf<List<ir.amirab.downloader.continuity.ContinuityQueueEntry>>(emptyList()) }
    var originalTransferIds by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var resumeContinuityOnOpen by remember { mutableStateOf(false) }
    val continuityRevision by com.abdownloadmanager.android.pages.continuity.AndroidContinuity.revision.collectAsState()
    val transferPreferences = remember(context) { context.getSharedPreferences("continuity_home", 0) }
    var hiddenTransfers by remember(transferPreferences) {
        mutableStateOf(transferPreferences.getStringSet("hidden", emptySet()).orEmpty().toSet())
    }
    // No store creation, background service, polling or hashing on an unused feature.
    // Refresh only when entering Home or closing a Continuity dialog.
    LaunchedEffect(showContinuity, showAssembly, continuityRevision) {
        if (!showContinuity && !showAssembly) {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val store = com.abdownloadmanager.android.pages.continuity.AndroidContinuity.existingStore(context)
                        ?: return@runCatching null
                    val inventory = store.inventory()
                    val summary = ir.amirab.downloader.continuity.ContinuityQueueSummary.from(inventory.tasks,store.deviceId,inventory.unreadableTasks)
                    val importedIds = inventory.tasks.filter {
                        val original = it.originalSource
                        original == null || it.jointPlan != null ||
                            !original.receipts.toHashSet().containsAll(it.passport.manifest.receipts)
                    }.map { it.passport.manifest.downloadId }.toHashSet()
                    val originalIds = inventory.tasks.filter { it.originalSource != null }.mapNotNull { state ->
                        val id = state.passport.manifest.downloadId
                        id.takeIf { it.startsWith(store.deviceId + ":") }?.substringAfterLast(':')
                            ?.toLongOrNull()?.let { id to it }
                    }.toMap()
                    Triple(summary, summary.entries.filter { it.id in importedIds }, originalIds)
                }.getOrNull()
            }
            continuitySummary = result?.first
            importedContinuity = result?.second.orEmpty()
            originalTransferIds = result?.third.orEmpty()
        }
    }
    val homeTransfers = remember(importedContinuity, hiddenTransfers) {
        importedContinuity.filter { it.id !in hiddenTransfers && it.status != ContinuityQueueStatus.SAVED_PREVIOUSLY }
    }
    val representedOriginals = remember(homeTransfers, originalTransferIds) {
        homeTransfers.mapNotNull { originalTransferIds[it.id] }.toSet()
    }
    val overview = remember(history, unfinished, representedOriginals, homeTransfers, transferActive) {
        history.summarize(unfinished, representedOriginals, homeTransfers, transferActive)
    }
    val filter = component.filterMode.value as? HomeComponent.FilterMode.Status
    val status = filter?.takeIf { it.category == null }?.downloadStatus
    val query = component.filterState.textToSearch.trim()
    val visibleTransfers = remember(homeTransfers, status, query) {
        if (status == null || status == DefinedStatusCategories.Finished) emptyList()
        else homeTransfers.filter { it.name.contains(query, ignoreCase = true) }
    }
    val visibleDownloads = remember(downloadList, representedOriginals, status) {
        if (representedOriginals.isEmpty() || status == null) downloadList
        else downloadList.filterNot { it.id in representedOriginals }
    }
    // A transferred item has its own actions. Never include its hidden source
    // in a bulk operation on visible Android downloads.
    LaunchedEffect(representedOriginals, status, selectionList) {
        if (status != null && representedOriginals.isNotEmpty() && selectionList.any { it in representedOriginals }) {
            component.newSelection(selectionList.filterNot { it in representedOriginals })
        }
    }
    val animateVisible by remember(visibleDownloads, lazyListState, visibleTransfers.size, drawerOpen) {
        androidx.compose.runtime.derivedStateOf {
            !showContinuity && !showAssembly && !drawerOpen && lazyListState.layoutInfo.visibleItemsInfo.any { row ->
                val index = row.index - 1 - visibleTransfers.size
                val item = visibleDownloads.getOrNull(index)
                item?.id == row.key && item?.statusOrFinished() == DownloadJobStatus.Downloading
            }
        }
    }
    HandleEffects(component) { effect ->
        when (effect) {
            is BaseHomeComponent.Effects.Common -> {
                when (effect) {
                    is BaseHomeComponent.Effects.Common.DeleteItems -> {
                        if (effect.list.isNotEmpty()) {
                            showDeletePromptState = DeletePromptState(
                                downloadList = effect.list,
                                finishedCount = effect.finishedCount,
                                unfinishedCount = effect.unfinishedCount,
                            )
                        }
                    }

                    is BaseHomeComponent.Effects.Common.DeleteCategory -> {
                        showDeleteCategoryPromptState = CategoryDeletePromptState(effect.category)
                    }

                    is BaseHomeComponent.Effects.Common.AutoCategorize -> {
                        showConfirmPrompt = ConfirmPromptState(
                            title = Res.string.confirm_auto_categorize_downloads_title.asStringSource(),
                            description = Res.string.confirm_auto_categorize_downloads_description.asStringSource(),
                            onConfirm = component::onConfirmAutoCategorize
                        )
                    }

                    is BaseHomeComponent.Effects.Common.ResetCategoriesToDefault -> {
                        showConfirmPrompt = ConfirmPromptState(
                            title = Res.string.confirm_reset_to_default_categories_title.asStringSource(),
                            description = Res.string.confirm_reset_to_default_categories_description.asStringSource(),
                            onConfirm = component::onConfirmResetCategories
                        )
                    }

                    is BaseHomeComponent.Effects.Common.ScrollToDownloadItem -> {
                        val id = effect.downloadId
                        val positionOrNull = visibleDownloads
                            .indexOfFirst { it.id == id }
                            .takeIf { it != -1 }

                        positionOrNull?.let { index ->
                            if (effect.skipIfVisible) {
                                val isVisible = lazyListState.layoutInfo.visibleItemsInfo.any {
                                    it.key == id
                                }
                                if (isVisible) {
                                    return@let
                                }
                            }
                            coroutineScope.launch {
                                lazyListState.scrollToItem(index + 1 + visibleTransfers.size)
                            }
                        }
                    }
                }
            }

            is HomeComponent.Effects -> {
                when (effect) {
                    is HomeComponent.Effects.OwnerOverride -> {
                        showConfirmPrompt = ConfirmPromptState(
                            title = effect.title.asStringSource(),
                            description = effect.warning.asStringSource(),
                            onConfirm = effect.proceed,
                        )
                    }
                    is HomeComponent.Effects.ResumeProtectedDownload -> {
                        if (effect.resume) {
                            coroutineScope.launch {
                                val state = withContext(Dispatchers.IO) {
                                    runCatching { AndroidContinuity.existingStore(context)?.load(effect.transferId) }.getOrNull()
                                }
                                val original = state?.originalSource
                                val remoteOrShared = state?.jointPlan != null ||
                                    (state != null && original != null &&
                                        !original.receipts.toHashSet().containsAll(state.passport.manifest.receipts))
                                if (remoteOrShared) {
                                    HomeTransferRunner.start(context, effect.transferId)
                                } else {
                                    withContext(Dispatchers.IO) {
                                        // Drop only a stale unshared capture; the ordinary partial stays intact.
                                        runCatching { AndroidContinuity.existingStore(context)?.retireUnsharedOriginal(effect.transferId) }
                                    }
                                    component.resumeOrdinaryDownload(effect.id)
                                    AndroidContinuity.notifyChanged()
                                }
                            }
                        } else {
                            selectedContinuityTask = effect.transferId
                            continuitySource = null
                            protectedResume = effect.id to effect.name
                            showContinuity = true
                        }
                    }
                    is HomeComponent.Effects.ShareFiles -> {
                        AndroidIntentUtils.shareFiles(context, effect.files)
                    }
                }
            }
            else -> {}
        }
    }
    var showManagement by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var menuBounds by remember { mutableStateOf(Rect.Zero) }
    var drawerBounds by remember { mutableStateOf(Rect.Zero) }
    BoxWithConstraints(
        Modifier.fillMaxSize()
    ) {
        val tabletDock = maxWidth >= 600.dp
        val drawerWidth = if (tabletDock) (maxWidth * .315f).coerceIn(232.dp, 288.dp)
            else minOf(maxWidth * .78f, 288.dp)
        val drawerHeight = if (tabletDock) (maxHeight - bottomPaddingInDp - 10.dp).coerceAtLeast(0.dp) else maxHeight
        val drawerPx = with(density) { drawerWidth.toPx() }
        val sign = if (direction == LayoutDirection.Ltr) 1f else -1f
        var dragFraction by remember { mutableStateOf<Float?>(null) }
        val fraction by animateFloatAsState(dragFraction ?: if (drawerOpen) 1f else 0f,
            if (dragFraction != null) snap() else spring(
                stiffness = Spring.StiffnessMediumLow,
                dampingRatio = Spring.DampingRatioNoBouncy,
            ), label = "drawer")
        val openFraction = (dragFraction ?: fraction).coerceIn(0f, 1f)
        val dockInset = if (tabletDock) drawerWidth * openFraction else 0.dp
        val wideContent = maxWidth - dockInset >= 600.dp
        // Track gestures on the stationary home surface. The menu button and the
        // drawer both move during a drag, which would shift local pointer coordinates.
        val drawerGestures = Modifier.pointerInput(drawerPx, sign, drawerOpen) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val startInDrawer = drawerOpen && drawerBounds.contains(down.position)
                if (!startInDrawer && !menuBounds.contains(down.position)) return@awaitEachGesture
                val opening = fraction
                val width = drawerPx.coerceAtLeast(1f)
                val touchSlop = viewConfiguration.touchSlop
                var horizontal = false
                try {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes
                            .firstOrNull { it.id == down.id } ?: break
                        val delta = change.position - down.position
                        if (!change.pressed) {
                            if (horizontal || abs(delta.x) > maxOf(touchSlop, abs(delta.y))) {
                                change.consume()
                                component.setIsMainMenuShowing(opening + delta.x * sign / width >= .5f)
                            }
                            break
                        }
                        if (!horizontal) {
                            if (abs(delta.y) > touchSlop && abs(delta.y) >= abs(delta.x)) break
                            horizontal = abs(delta.x) > touchSlop
                        }
                        if (horizontal) {
                            change.consume()
                            dragFraction = (opening + delta.x * sign / width).coerceIn(0f, 1f)
                        }
                    }
                } finally {
                    dragFraction = null
                }
            }
        }
        Box(Modifier.fillMaxSize().homeBackground().then(drawerGestures)) {
            PageUi(
                modifier = Modifier.fillMaxSize(),
                header = {
                    val headerAlpha = rememberHeaderAlpha(
                        lazyListState,
                        density.run {
                            topPaddingInDp.toPx()
                        },
                    ).value * 0.75f
                    PageHeader(
                        modifier = Modifier
                            .padding(start = dockInset)
                            .background(myColors.background.copy(alpha = headerAlpha * .88f))
                            .statusBarsPadding()
                            .padding(horizontal = if (tabletDock) 12.dp else 4.dp)
                            .padding(top = if (tabletDock) 12.dp else 6.dp, bottom = 8.dp),
                        leadingIcon = {
                            MyIcon(
                                MyIcons.menu, myStringResource(Res.string.menu),
                                Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(myColors.onSurface.copy(alpha = .075f))
                                    .onGloballyPositioned { menuBounds = it.boundsInRoot() }
                                    .clickable { component.setIsMainMenuShowing(!drawerOpen) }
                                    .padding(if (tabletDock) 14.dp else 12.dp).size(24.dp),
                            )
                        },
                        headerTitle = {
                            Text("HyperGet", fontSize = if (tabletDock) myTextSizes.x3l else myTextSizes.xl,
                                fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        headerActions = {
                            MyIcon(MyIcons.search, myStringResource(Res.string.search),
                                Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(myColors.onSurface.copy(alpha = .075f))
                                    .clickable { component.setIsShowingSearch(true) }.padding(13.dp).size(22.dp))
                            Spacer(Modifier.width(10.dp))
                            Box {
                                HomeOverflow { showManagement = true }
                                if (showManagement) {
                                    Popup(
                                        popupPositionProvider = rememberMyComponentRectPositionProvider(
                                            anchor = Alignment.BottomEnd, alignment = Alignment.TopStart,
                                        ),
                                        onDismissRequest = { showManagement = false },
                                        properties = PopupProperties(focusable = true),
                                    ) {
                                        RenderMenuInSinglePage(component.mainMenu, { showManagement = false }, Modifier.widthIn(max = 300.dp))
                                    }
                                }
                            }
                        }
                    )
                },
                footer = {
                    PageFooter {
                        Footer(
                            Modifier,
                            component,
                            visibleDownloads,
                            onContinuity = { id, name, mode ->
                                continuitySource = Triple(id,name,mode)
                                selectedContinuityTask = null
                                component.clearSelection()
                                showContinuity = true
                            },
                        )
                    }
                },
            ) { params ->
                contentPaddingValues = params.paddingValues
                Box(Modifier.fillMaxSize().padding(start = dockInset)) {
                    Column(
                        Modifier
                            .fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        LiquidProgressClock(animateVisible) {
                        DownloadList(
                            downloadList = visibleDownloads,
                            selectionList = selectionList,
                            onItemSelectionChange = { id, checked ->
                                component.onItemSelectionChange(id, checked)
                            },
                            onItemClicked = component::showDownloadDetails,
                            onQuickAction = component::onItemClicked,
                            overview = overview,
                            current = status,
                            onStatus = {
                                component.showDownloads(it)
                                coroutineScope.launch { lazyListState.scrollToItem(0) }
                            },
                            onAdd = component::openEnterNewURLWindow,
                            onTransfer = {
                                selectedContinuityTask = null
                                showContinuity = true
                            },
                            tablet = wideContent,
                            filterTitle = when (val filter = component.filterMode.value) {
                                is HomeComponent.FilterMode.Status -> filter.category?.name ?: myStringResource(Res.string.categories)
                                is HomeComponent.FilterMode.Queue -> filter.queue.name
                            },
                            onFilterClick = { component.setIsCategoryFilterShowing(true) },
                            fileIconProvider = component.fileIconProvider,
                            onNewSelection = {
                                component.newSelection(ids = it)
                            },
                            lazyListState = lazyListState,
                            modifier = Modifier
                                .widthIn(max = 920.dp)
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = params.paddingValues,
                            downloadErrorReasons = component.failedDownloads.collectAsState().value,
                            continuityEntries = visibleTransfers,
                            onHideTransfer = { entry ->
                                showConfirmPrompt = ConfirmPromptState(
                                    title = "Delete transfer?".asStringSource(),
                                    description = "Deletes this local transfer and its saved parts. Original and exported files stay.".asStringSource(),
                                    onConfirm = {
                                        coroutineScope.launch {
                                            try {
                                                HomeTransferRunner.pauseAndJoin(entry.id)
                                                withContext(Dispatchers.IO) {
                                                    val store = AndroidContinuity.store(context)
                                                    val task = store.load(entry.id)
                                                    val originalId = entry.id.takeIf {
                                                        task?.originalSource != null && it.startsWith(store.deviceId + ":")
                                                    }?.substringAfterLast(':')?.toLongOrNull()
                                                    if (originalId != null) {
                                                        org.koin.core.context.GlobalContext.get().get<ir.amirab.downloader.DownloadManager>()
                                                            .releaseContinuityProtection(originalId, entry.id)
                                                    }
                                                    store.deleteLocalTask(entry.id)
                                                    HomeTransferRunner.clearError(entry.id)
                                                    com.abdownloadmanager.android.pages.continuity.ContinuitySourceVault(context).delete(entry.id)
                                                }
                                                hiddenTransfers = hiddenTransfers - entry.id
                                                transferPreferences.edit().putStringSet("hidden", hiddenTransfers).apply()
                                            } catch (e: kotlinx.coroutines.CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                android.widget.Toast.makeText(context, "Could not delete transfer", android.widget.Toast.LENGTH_SHORT).show()
                                            } finally {
                                                AndroidContinuity.notifyChanged()
                                            }
                                        }
                                    }
                                )
                            },
                            transferActive = transferActive,
                            transferMessages = transferMessages,
                            onContinuityItem = { entry, resume ->
                                if (resume && entry.id in transferActive) {
                                    HomeTransferRunner.pause(entry.id)
                                } else if (resume && entry.status != ContinuityQueueStatus.AWAITING_ASSEMBLY &&
                                    entry.status != ContinuityQueueStatus.WAITING_FOR_PEER && entry.id !in transferMessages) {
                                    HomeTransferRunner.start(context, entry.id)
                                } else {
                                    selectedContinuityTask = entry.id
                                    continuitySource = null
                                    resumeContinuityOnOpen = false
                                    protectedResume = null
                                    if (entry.status == ContinuityQueueStatus.AWAITING_ASSEMBLY) showAssembly = true
                                    else showContinuity = true
                                }
                            },
                        )
                        }
                    }
                    AnimatedVisibility(
                        isOverlayVisible && !drawerOpen,
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .fillMaxSize()
                                .background(
                                    Color.Black.copy(alpha = 0.5f),
                                )
                                .silentClickable {
                                    component.onOverlayClicked()
                                }
                        )
                    }
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(bottomPaddingInDp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Transparent,
                                        myColors.background,
                                    )
                                )
                            )
                    )
                }
            }
            RenderAboveBottonNavigation(
                component, Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = contentPaddingValues.calculateLeftPadding(direction),
                        end = contentPaddingValues.calculateRightPadding(direction),
                    )
                    .padding(horizontal = 16.dp)
                    .statusBarsPadding()
                    .padding(bottom = bottomPaddingInDp)
            )
            BackHandler(drawerOpen) { component.setIsMainMenuShowing(false) }
            if (openFraction > 0f || dragFraction != null || drawerOpen) {
                if (!tabletDock) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.40f * openFraction))
                        .silentClickable { component.setIsMainMenuShowing(false) })
                }
                Column(
                    Modifier.align(Alignment.TopStart)
                        .offset { IntOffset(((openFraction - 1f) * drawerPx).roundToInt(), 0) }
                        .onGloballyPositioned { drawerBounds = it.boundsInRoot() }
                        .width(drawerWidth)
                        .heightIn(max = drawerHeight)
                        .fillMaxHeight()
                        .hyperGetGlass(34.dp, surface = GlassSurface.Drawer)
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    val closeDrawer = { component.setIsMainMenuShowing(false) }
                    Row(Modifier.fillMaxWidth().padding(top = if (tabletDock) 28.dp else 12.dp),
                        horizontalArrangement = Arrangement.End) {
                        MyIcon(MyIcons.clear, myStringResource(Res.string.close),
                            Modifier.clickable(onClick = closeDrawer).padding(13.dp).size(22.dp))
                    }
                    androidx.compose.foundation.Image(
                        painter = androidx.compose.ui.res.painterResource(com.abdownloadmanager.android.R.drawable.ic_brand_launcher),
                        contentDescription = "HyperGet",
                        modifier = Modifier.padding(start = 14.dp).size(72.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                    )
                    Text("HyperGet", Modifier.padding(start = 14.dp, top = 10.dp),
                        fontSize = myTextSizes.x3l, fontWeight = FontWeight.SemiBold)
                    Text(myStringResource(Res.string.hyperget_drawer_subtitle), Modifier.padding(start = 14.dp, top = 6.dp),
                        fontSize = myTextSizes.sm, color = myColors.onSurface.copy(alpha = .70f),
                        letterSpacing = .14.em)
                    Spacer(Modifier.height(if (tabletDock) 36.dp else 20.dp))
                    DrawerItem(MyIcons.folder, myStringResource(Res.string.hyperget_drawer_home),
                        selected = status == DefinedStatusCategories.All) {
                        closeDrawer()
                        component.showDownloads(DefinedStatusCategories.All)
                    }
                    DrawerItem(MyIcons.earth, myStringResource(Res.string.browser)) {
                        closeDrawer()
                        component.openBrowser()
                    }
                    DrawerItem(MyIcons.queue, myStringResource(Res.string.queues)) {
                        closeDrawer()
                        component.setIsCategoryFilterShowing(true)
                    }
                    DrawerItem(MyIcons.check, myStringResource(Res.string.hyperget_completed),
                        selected = status == DefinedStatusCategories.Finished) {
                        closeDrawer()
                        component.showDownloads(DefinedStatusCategories.Finished)
                    }
                    DrawerItem(MyIcons.settings, myStringResource(Res.string.settings)) {
                        closeDrawer()
                        component.openSettings()
                    }
                    DrawerItem(MyIcons.share, myStringResource(Res.string.hyperget_device_transfer) +
                        (continuitySummary?.unfinished?.takeIf { it > 0 }?.let { " ($it)" } ?: "")) {
                        closeDrawer()
                        selectedContinuityTask = null
                        showContinuity = true
                    }
                    Spacer(Modifier.padding(vertical = 12.dp).fillMaxWidth().height(1.dp)
                        .background(myColors.onSurface.copy(alpha = .18f)))
                    Box {
                        DrawerItem(MyIcons.question, myStringResource(Res.string.hyperget_help_feedback)) { showHelp = true }
                        if (showHelp) {
                            Popup(alignment = Alignment.TopStart, onDismissRequest = { showHelp = false },
                                properties = PopupProperties(focusable = true)) {
                                RenderMenuInSinglePage(component.helpMenu, { showHelp = false }, Modifier.widthIn(max = 300.dp))
                            }
                        }
                    }
                    DrawerItem(MyIcons.info, myStringResource(Res.string.about)) {
                        closeDrawer()
                        component.openAbout()
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    if (showContinuity) {
        com.abdownloadmanager.android.pages.continuity.ContinuityPanel(
            existing = unfinished.filterIsInstance<ir.amirab.downloader.monitor.RangeBasedProcessingDownloadItemState>()
                .filter { it.contentLength > 0 && it.hasProgress && it.supportResume == true &&
                    it.downloadLink.startsWith("http", ignoreCase = true) }
                .map { it.id to it.name },
            protectedResume = protectedResume,
            hiddenFromHome = hiddenTransfers,
            onShowOnHome = { id ->
                hiddenTransfers = hiddenTransfers - id
                transferPreferences.edit().putStringSet("hidden", hiddenTransfers).apply()
            },
            initialTaskId = selectedContinuityTask,
            initialSource = continuitySource,
            resumeOnOpen = resumeContinuityOnOpen,
            onDismiss = {
                showContinuity = false
                continuitySource = null
                protectedResume = null
                resumeContinuityOnOpen = false
            },
        )
    }
    if (showAssembly) {
        com.abdownloadmanager.android.pages.continuity.ContinuityPanel(
            existing = unfinished.filterIsInstance<ir.amirab.downloader.monitor.RangeBasedProcessingDownloadItemState>()
                .filter { it.contentLength > 0 && it.hasProgress && it.supportResume == true &&
                    it.downloadLink.startsWith("http", ignoreCase = true) }
                .map { it.id to it.name },
            assemblyOnly = true,
            hiddenFromHome = hiddenTransfers,
            onShowOnHome = { id ->
                hiddenTransfers = hiddenTransfers - id
                transferPreferences.edit().putStringSet("hidden", hiddenTransfers).apply()
            },
            initialTaskId = selectedContinuityTask,
            onDismiss = { showAssembly = false },
        )
    }
    val bulkLinksVisible by component.bulkLinksVisible.collectAsState()
    if (bulkLinksVisible) {
        BulkLinksDialog(onDismiss = component::closeBulkLinks, onReview = component::reviewBulkLinks)
    }

    val enterNewURLComponent = component.enterNewLinkSlot.rememberChild()
    val state = rememberResponsiveDialogState(false)
    LaunchedEffect(enterNewURLComponent) {
        if (enterNewURLComponent == null) {
            state.hide()
        } else {
            state.show()
        }
    }
    state.OnFullyDismissed {
        component.closeEnterNewURLWindow()
    }
    val onDismissEnterNewURLComponent = {
        state.hide()
    }
    ResponsiveDialog(
        state = state,
        onDismiss = onDismissEnterNewURLComponent
    ) {
        enterNewURLComponent?.let {
            EnterNewURLPage(it, onDismissEnterNewURLComponent)
        }
    }
    RenderPrompts(
        component = component,
        showDeletePromptState = showDeletePromptState,
        showDeleteCategoryPrompt = showDeleteCategoryPromptState,
        showConfirmPrompt = showConfirmPrompt,
        closeConfirmPrompt = {
            showConfirmPrompt = null
        },
        closeDeleteCategoryPrompt = {
            showDeleteCategoryPromptState = null
        },
        closeDeletePrompt = {
            showDeletePromptState = null
        },
    )
}

@Composable
private fun DrawerItem(icon: IconSource, label: String, selected: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp)
            .then(if (selected) Modifier.hyperGetGlass(18.dp, selected = true, surface = GlassSurface.Control) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MyIcon(icon, null, Modifier.size(24.dp))
        Spacer(Modifier.width(20.dp))
        Text(label, fontSize = myTextSizes.lg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Footer(
    modifier: Modifier,
    component: HomeComponent,
    visibleDownloads: List<IDownloadItemState>,
    onContinuity: ((Long,String,String) -> Unit)? = null,
) {
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val selectionList by component.selectionList.collectAsState()
        AnimatedContent(
            selectionList.isNotEmpty(),
            transitionSpec = {
                val enter = slideInVertically(tween()) { it } + fadeIn(tween())
                val exit = slideOutVertically(tween()) { it } + fadeOut(tween())
                enter togetherWith exit
            },
            modifier = Modifier.widthIn(max = 920.dp).fillMaxWidth()
        ) { hasSelection ->
            val commonModifier = Modifier
                .navigationBarsPadding()
                .padding(bottom = 8.dp)
            if (hasSelection) {
                RenderDownloadOptions(
                    modifier = commonModifier,
                    component = component,
                    visibleDownloads = visibleDownloads,
                    onContinuity = onContinuity,
                )
            } else {
                BottomNavigation(
                    commonModifier,
                    component,
                )
            }
        }
    }
}

@Composable
fun RenderAboveBottonNavigation(component: HomeComponent, modifier: Modifier) {
    val enter = fadeIn() + expandIn { IntSize(it.width, 0) }
    val exit = fadeOut() + shrinkOut { IntSize(it.width, 0) }
    RenderSortMenu(component, modifier, enter, exit)
    RenderStatusFilterMenu(component, modifier, enter, exit)
}

@Composable
private fun RenderDownloadOptions(
    modifier: Modifier,
    component: HomeComponent,
    visibleDownloads: List<IDownloadItemState>,
    onContinuity: ((Long,String,String) -> Unit)? = null,
) {
    val selection by component.selectionList.collectAsState()
    val downloadList = visibleDownloads
    val filterMode by component.filterMode
    val selectedQueue = (filterMode as? HomeComponent.FilterMode.Queue)?.queue
    val source = downloadList.firstOrNull { it.id == selection.singleOrNull() }
        as? ir.amirab.downloader.monitor.RangeBasedProcessingDownloadItemState
    Column {
    // A visible, opt-in action for one eligible ordinary HTTP download.
    // Opening the panel alone must never pause or export a task.
    if (onContinuity != null && source != null && source.contentLength > 0 &&
        source.supportResume == true && source.downloadLink.startsWith("http",ignoreCase = true)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Transfer download  ›", Modifier.weight(1f)
                .hyperGetGlass(12.dp,surface = GlassSurface.Control)
                .clickable { onContinuity(source.id,source.name,"choose") }.padding(10.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    SelectionMenuBox(
        modifier = modifier,
        options = component.downloadActions.androidMenu,
        onRequestClose = component::clearSelection,
        renderSubMenu = { optionMenuProps, onRequestClose ->
            val state = rememberResponsiveDialogState(false)
            val onDismiss = {
                state.hide()
            }
            LaunchedEffect(optionMenuProps) {
                if (optionMenuProps == null) {
                    state.hide()
                } else {
                    state.show()
                }
            }
            state.OnFullyDismissed {
                onRequestClose()
            }
            optionMenuProps?.let {
                Popup(
                    popupPositionProvider = rememberMyComponentCustomRectPositionProvider(
                        providedAnchorBounds = it.layoutCoordinates.boundsInWindow().roundToIntRect(),
                        anchor = Alignment.TopEnd,
                        alignment = Alignment.TopStart,
                        offset = DpOffset(0.dp, (-4).dp)
                    ),
                    properties = PopupProperties(
                        focusable = true,
                        dismissOnClickOutside = true,
                    ),
                    onDismissRequest = onDismiss,
                ) {
                    RenderMenuInSinglePage(
                        optionMenuProps.subMenu,
                        onDismiss,
                        Modifier.width(IntrinsicSize.Max)
                    )
                }
            }
        },
        onRequestSelectAll = { component.newSelection(visibleDownloads.map { it.id }) },
        onRequestSelectInside = { component.onRequestSelectInside(visibleDownloads) },
        onRequestInvertSelection = { component.onRequestInvertSelection(visibleDownloads) },
        selectionCount = selection.size,
        total = downloadList.size,
        queueItemsMenu = selectedQueue?.let {
            QueueSelectedItemsMenuProps(
                queueName = it.name,
                onRequestQueueItemsUp = component::reorderQueueItemsUp,
                onRequestQueueItemsDown = component::reorderQueueItemsDown,
                onRequestRemoveItemsFromQueue = component::removeQueueItems,
            )
        }
    )
    }
}
