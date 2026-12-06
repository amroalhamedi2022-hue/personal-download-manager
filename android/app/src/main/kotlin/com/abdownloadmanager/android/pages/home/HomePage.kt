package com.abdownloadmanager.android.pages.home

import com.abdownloadmanager.android.ui.LiquidProgressClock
import com.abdownloadmanager.android.ui.hyperGetGlass
import com.abdownloadmanager.android.ui.hyperGetBackdrop
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.monitor.statusOrFinished
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.abdownloadmanager.android.ui.page.PageTitle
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
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val direction = LocalLayoutDirection.current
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
                        val positionOrNull = downloadList
                            .indexOfFirst { it.id == id }
                            .takeIf { it != -1 }

                        positionOrNull?.let { index ->
                            if (effect.skipIfVisible) {
                                val isVisible = lazyListState.layoutInfo.visibleItemsInfo.any {
                                    it.index == index + 1
                                }
                                if (isVisible) {
                                    return@let
                                }
                            }
                            coroutineScope.launch {
                                lazyListState.scrollToItem(index + 1)
                            }
                        }
                    }
                }
            }

            is HomeComponent.Effects -> {
                when (effect) {
                    is HomeComponent.Effects.ShareFiles -> {
                        AndroidIntentUtils.shareFiles(context, effect.files)
                    }
                }
            }
            else -> {}
        }
    }
    val isOverlayVisible by component.isOverlayVisible.collectAsState()
    val drawerOpen by component.isMainMenuShowing.collectAsState()
    BoxWithConstraints(
        Modifier.fillMaxSize()
    ) {
        val tabletDock = maxWidth >= 700.dp
        val drawerWidth = minOf(maxWidth * (if (tabletDock) .36f else .78f), 288.dp)
        val drawerPx = with(density) { drawerWidth.toPx() }
        val sign = if (direction == LayoutDirection.Ltr) 1f else -1f
        var dragFraction by remember { mutableStateOf<Float?>(null) }
        val fraction by animateFloatAsState(dragFraction ?: if (drawerOpen) 1f else 0f,
            if (dragFraction != null) snap() else tween(240), label = "drawer")
        val dragModifier = Modifier.pointerInput(drawerPx, sign, drawerOpen) {
            detectHorizontalDragGestures(
                onDragStart = { dragFraction = if (drawerOpen) 1f else 0f },
                onDragCancel = { dragFraction = null },
                onDragEnd = {
                    component.setIsMainMenuShowing((dragFraction ?: 0f) >= .35f)
                    dragFraction = null
                },
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    dragFraction = ((dragFraction ?: 0f) + amount * sign / drawerPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                }
            )
        }
        PageUi(
            // Blur only the content behind the modal drawer on API 31+.
            // No per-row or continuous scroll blur; older Android uses the scrim.
            modifier = Modifier.fillMaxSize().padding(start = if (tabletDock) drawerWidth * fraction else 0.dp)
                .then(if (!tabletDock && drawerOpen && dragFraction == null && android.os.Build.VERSION.SDK_INT >= 31)
                    Modifier.blur(8.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle) else Modifier),
            header = {
                val headerAlpha = rememberHeaderAlpha(
                    lazyListState,
                    density.run {
                        topPaddingInDp.toPx()
                    },
                ).value * 0.75f
                PageHeader(
                    modifier = Modifier
                        .background(
                            myColors.background.copy(
                                alpha = (0.94f - headerAlpha * 0.10f).coerceIn(0.84f, 0.94f)
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = mySpacings.largeSpace),
                    leadingIcon = {
                        MyIcon(
                            MyIcons.menu,
                            myStringResource(Res.string.menu),
                            Modifier.hyperGetGlass(14.dp).then(dragModifier).clickable { component.setIsMainMenuShowing(!drawerOpen) }.padding(12.dp).size(mySpacings.iconSize),
                        )
                    },
                    headerTitle = {
                        PageTitle(
                            "HyperGet"
                        )
                    },
                    headerActions = {
                        MyIcon(MyIcons.search, myStringResource(Res.string.search),
                            Modifier.hyperGetGlass(14.dp).clickable { component.setIsShowingSearch(true) }.padding(12.dp).size(22.dp))
                    }
                )
            },
            footer = {
                PageFooter {
                    Footer(
                        Modifier,
                        component,
                    )
                }
            },
        ) { params ->
            contentPaddingValues = params.paddingValues
            Box {
                Column(
                    Modifier
                        .fillMaxSize()
                        .hyperGetBackdrop(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LiquidProgressClock(downloadList.any { it.statusOrFinished() == DownloadJobStatus.Downloading }) {
                    DownloadList(
                        downloadList = downloadList,
                        selectionList = selectionList,
                        onItemSelectionChange = { id, checked ->
                            component.onItemSelectionChange(id, checked)
                        },
                        onItemClicked = {
                            component.onItemClicked(it)
                        },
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
                .padding(start = if (tabletDock) drawerWidth * fraction else 0.dp)
                .padding(
                    start = contentPaddingValues.calculateLeftPadding(direction),
                    end = contentPaddingValues.calculateRightPadding(direction),
                )
                .padding(horizontal = 16.dp)
                .statusBarsPadding()
                .padding(bottom = bottomPaddingInDp)
        )
        // The drawer scrim must cover the header and footer too, preventing
        // accidental download actions behind the open navigation panel.
        if (fraction > 0f) {
            if (!tabletDock) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f * fraction))
                .silentClickable { component.setIsMainMenuShowing(false) })
            Column(
                Modifier.align(Alignment.CenterStart)
                    .offset { IntOffset(((fraction - 1f) * drawerPx).roundToInt(), 0) }
                    .then(dragModifier)
                    .width(drawerWidth)
                    .fillMaxHeight()
                    .hyperGetGlass(34.dp)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                        Text("HyperGet", fontSize = myTextSizes.x4l)
                        Text(myStringResource(Res.string.hyperget_drawer_subtitle), fontSize = myTextSizes.sm,
                            color = myColors.onSurface.copy(alpha = .75f))
                    }
                    MyIcon(MyIcons.clear, myStringResource(Res.string.close),
                        Modifier.clickable { component.setIsMainMenuShowing(false) }.padding(12.dp).size(24.dp))
                }
                Spacer(Modifier.height(8.dp))
                MyIcon(MyIcons.download, null, Modifier.padding(start = 12.dp).size(64.dp).hyperGetGlass(19.dp, selected = true).padding(15.dp))
                Spacer(Modifier.height(24.dp))
                Row(Modifier.fillMaxWidth().hyperGetGlass(18.dp, selected = true)
                    .clickable { component.setIsMainMenuShowing(false) }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    MyIcon(MyIcons.check, null, Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(myStringResource(Res.string.hyperget_drawer_home), fontSize = myTextSizes.lg)
                }
                Spacer(Modifier.height(8.dp))
                RenderMenuInSinglePage(
                    menu = component.mainMenu,
                    drawerStyle = true,
                    onDismissRequest = { component.setIsMainMenuShowing(false) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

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
fun Footer(
    modifier: Modifier,
    component: HomeComponent,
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
            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
        ) { hasSelection ->
            val commonModifier = Modifier
                .navigationBarsPadding()
                .padding(bottom = 8.dp)
            if (hasSelection) {
                RenderDownloadOptions(
                    modifier = commonModifier,
                    component = component,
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
) {
    val selection by component.selectionList.collectAsState()
    val downloadList by component.sortedDownloadList.collectAsState()
    val filterMode by component.filterMode
    val selectedQueue = (filterMode as? HomeComponent.FilterMode.Queue)?.queue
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
        onRequestSelectAll = component::selectAll,
        onRequestSelectInside = component::onRequestSelectInside,
        onRequestInvertSelection = component::onRequestInvertSelection,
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
