package com.quire.pdf.feature.viewer.reader

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.quire.pdf.core.model.PdfBookmark
import com.quire.pdf.core.model.PdfOutlineItem
import com.quire.pdf.core.model.PdfPageInfo
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.ReadingMode
import com.quire.pdf.core.ui.components.ImmersiveSystemBarsEffect
import com.quire.pdf.core.ui.components.PdfPasswordDialog
import com.quire.pdf.core.ui.components.QuireEmptyState
import com.quire.pdf.core.ui.components.RecoverableErrorPanel
import com.quire.pdf.core.ui.components.applyPageReadingMode
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.formatPageCounter
import com.quire.pdf.core.ui.util.toStageLabel
import com.quire.pdf.feature.viewer.DefaultViewerCoordinateBridge
import com.quire.pdf.feature.viewer.ViewerCoordinateBridge
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs
import kotlin.math.roundToInt

private const val DOUBLE_TAP_ZOOM_SCALE = 2.25f
private val ACTIVE_MATCH_FILL = Color(0x88FF9800)
private val ACTIVE_MATCH_STROKE = Color(0xFFE65100)
private val SECONDARY_MATCH_FILL = Color(0x55FFD54F)

/**
 * ViewModel-bound convenience entry point for [ViewerReaderPane].
 * Automatically hooks Activity lifecycle (`ON_START`/`ON_STOP`) for descriptor hygiene and
 * [ComponentCallbacks2.onTrimMemory] for responsive bitmap cache eviction.
 */
@Composable
fun ViewerReaderPane(
    viewModel: ViewerReaderViewModel,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    interactionEnabled: Boolean = true,
    scrollEnabled: Boolean = true,
    onPasswordDismissed: (() -> Unit)? = null,
    pageOverlaySlot: (@Composable (
        pageIndex: Int,
        pageSlotSizePx: IntSize,
        coordinateBridge: ViewerCoordinateBridge,
    ) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val appContext = LocalContext.current.applicationContext

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onHostStart()
                Lifecycle.Event.ON_STOP -> viewModel.onHostStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(appContext, viewModel) {
        val trimCallback = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                viewModel.onTrimMemory(level)
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() {
                viewModel.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            }
        }
        appContext.registerComponentCallbacks(trimCallback)
        onDispose {
            appContext.unregisterComponentCallbacks(trimCallback)
        }
    }

    ViewerReaderPane(
        uiState = uiState,
        onVisiblePagesChanged = viewModel::onVisiblePagesChanged,
        onCurrentPageChanged = viewModel::onCurrentPageChanged,
        onConsumeJumpNavigation = viewModel::consumeJumpNavigation,
        onSubmitPassword = viewModel::submitPassword,
        onDismissPassword = {
            viewModel.dismissPasswordPrompt()
            onPasswordDismissed?.invoke()
        },
        onRetryLoad = viewModel::retryLoad,
        onToggleImmersive = viewModel::toggleImmersiveMode,
        onZoomScaleChanged = viewModel::onZoomScaleChanged,
        onOpenJumpToPage = viewModel::openJumpToPageDialog,
        onDismissJumpToPage = viewModel::dismissJumpToPageDialog,
        onJumpToOneBasedPage = viewModel::jumpToOneBasedPage,
        onSearchQueryChanged = viewModel::onSearchQueryChanged,
        onNextSearchMatch = viewModel::nextSearchMatch,
        onPreviousSearchMatch = viewModel::previousSearchMatch,
        onCloseSearch = viewModel::closeSearch,
        onSelectOutlineTab = viewModel::selectOutlineSheetTab,
        onDismissOutlineSheet = viewModel::dismissOutlineSheet,
        onNavigateToPage = viewModel::jumpToPage,
        onDeleteBookmark = viewModel::deleteBookmark,
        modifier = modifier,
        contentPadding = contentPadding,
        interactionEnabled = interactionEnabled,
        scrollEnabled = scrollEnabled,
        pageOverlaySlot = pageOverlaySlot,
    )
}

/**
 * Pure, state-hoisted continuous PDF reader pane.
 *
 * - Continuous vertical [LazyColumn] with stable `key = { pageIndex }`.
 * - Pinch-to-zoom (`1x..4x`) & double-tap zoom without fighting vertical scroll/fling.
 * - Applies [Modifier.applyPageReadingMode] strictly to each **page bitmap surface node** so
 *   search highlights, floating pills, dialogs, and enclosing toolbars remain crisp and untinted.
 * - Exposes [pageOverlaySlot] so Agent 09's `AnnotationOverlayHost` aligns accurately over every page.
 */
@Composable
fun ViewerReaderPane(
    uiState: ViewerReaderUiState,
    onVisiblePagesChanged: (visiblePageIndices: List<Int>, targetWidthPx: Int) -> Unit,
    onCurrentPageChanged: (Int) -> Unit,
    onConsumeJumpNavigation: (Long) -> Unit,
    onSubmitPassword: (PdfPassword) -> Unit,
    onDismissPassword: () -> Unit,
    onRetryLoad: () -> Unit,
    onToggleImmersive: () -> Unit,
    onZoomScaleChanged: (Float) -> Unit,
    onOpenJumpToPage: () -> Unit,
    onDismissJumpToPage: () -> Unit,
    onJumpToOneBasedPage: (Int) -> Boolean,
    onSearchQueryChanged: (String) -> Unit,
    onNextSearchMatch: () -> Unit,
    onPreviousSearchMatch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSelectOutlineTab: (OutlineSheetTab) -> Unit,
    onDismissOutlineSheet: () -> Unit,
    onNavigateToPage: (Int) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    interactionEnabled: Boolean = true,
    scrollEnabled: Boolean = true,
    pageOverlaySlot: (@Composable (
        pageIndex: Int,
        pageSlotSizePx: IntSize,
        coordinateBridge: ViewerCoordinateBridge,
    ) -> Unit)? = null,
) {
    ImmersiveSystemBarsEffect(immersive = uiState.isImmersive)
    KeepScreenOnEffect(keepScreenOn = uiState.keepScreenOn && uiState.isReady)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        when (val loadState = uiState.loadState) {
            is DocumentLoadState.Loading -> {
                ReaderLoadingState(
                    progress = loadState.progress,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(contentPadding),
                )
            }

            is DocumentLoadState.PasswordPrompt -> {
                ReaderLoadingState(
                    progress = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(contentPadding),
                )
                PdfPasswordDialog(
                    onSubmit = onSubmitPassword,
                    onDismiss = onDismissPassword,
                    documentName = loadState.documentName,
                    errorMessage = loadState.errorMessage,
                    isSubmitting = loadState.isSubmitting,
                )
            }

            is DocumentLoadState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(contentPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    RecoverableErrorPanel(
                        error = loadState.error,
                        title = "Unable to open PDF",
                        primaryActionLabel = if (loadState.canRetry) "Try again" else null,
                        onPrimaryAction = if (loadState.canRetry) onRetryLoad else null,
                    )
                }
            }

            is DocumentLoadState.Ready -> {
                ReadyDocumentViewport(
                    uiState = uiState,
                    contentPadding = contentPadding,
                    interactionEnabled = interactionEnabled,
                    scrollEnabled = scrollEnabled,
                    onVisiblePagesChanged = onVisiblePagesChanged,
                    onCurrentPageChanged = onCurrentPageChanged,
                    onConsumeJumpNavigation = onConsumeJumpNavigation,
                    onToggleImmersive = onToggleImmersive,
                    onZoomScaleChanged = onZoomScaleChanged,
                    pageOverlaySlot = pageOverlaySlot,
                )

                // Floating Top Search Pill (outside page ReadingMode graphicsLayer)
                AnimatedVisibility(
                    visible = uiState.search.isOpen,
                    enter = fadeIn() + slideInVertically { -it / 2 },
                    exit = fadeOut() + slideOutVertically { -it / 2 },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(contentPadding)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    ViewerSearchBarPill(
                        searchState = uiState.search,
                        onQueryChanged = onSearchQueryChanged,
                        onNextMatch = onNextSearchMatch,
                        onPreviousMatch = onPreviousSearchMatch,
                        onClose = onCloseSearch,
                    )
                }

                // Floating Tabular 1-Based Page Counter Pill (hidden in immersive mode)
                AnimatedVisibility(
                    visible = !uiState.isImmersive && uiState.pageCount > 0,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(contentPadding)
                        .padding(bottom = 16.dp),
                ) {
                    ViewerPageCounterPill(
                        currentPageIndexZeroBased = uiState.currentPageIndex,
                        totalPages = uiState.pageCount,
                        onClick = onOpenJumpToPage,
                    )
                }

                if (uiState.isJumpToPageDialogVisible) {
                    JumpToPageDialog(
                        currentPageIndexZeroBased = uiState.currentPageIndex,
                        pageCount = uiState.pageCount,
                        onDismiss = onDismissJumpToPage,
                        onConfirmOneBasedPage = onJumpToOneBasedPage,
                    )
                }

                if (uiState.outline.isSheetVisible) {
                    OutlineAndBookmarksSheet(
                        outlineState = uiState.outline,
                        bookmarks = uiState.bookmarks,
                        onSelectTab = onSelectOutlineTab,
                        onDismiss = onDismissOutlineSheet,
                        onSelectPage = onNavigateToPage,
                        onDeleteBookmark = onDeleteBookmark,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadyDocumentViewport(
    uiState: ViewerReaderUiState,
    contentPadding: PaddingValues,
    interactionEnabled: Boolean,
    scrollEnabled: Boolean,
    onVisiblePagesChanged: (visiblePageIndices: List<Int>, targetWidthPx: Int) -> Unit,
    onCurrentPageChanged: (Int) -> Unit,
    onConsumeJumpNavigation: (Long) -> Unit,
    onToggleImmersive: () -> Unit,
    onZoomScaleChanged: (Float) -> Unit,
    pageOverlaySlot: (@Composable (
        pageIndex: Int,
        pageSlotSizePx: IntSize,
        coordinateBridge: ViewerCoordinateBridge,
    ) -> Unit)?,
) {
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = uiState.currentPageIndex.coerceIn(0, (uiState.pageCount - 1).coerceAtLeast(0)),
    )
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var zoomScale by remember { mutableFloatStateOf(uiState.zoomScale.coerceIn(1f, 4f)) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    val renderZoomBucket = quantizedZoomBucket(zoomScale)

    // Keep local gesture zoom synchronized if reset externally via ViewModel
    LaunchedEffect(uiState.zoomScale) {
        val target = uiState.zoomScale.coerceIn(
            ViewerReaderViewModel.MIN_ZOOM_SCALE,
            ViewerReaderViewModel.MAX_ZOOM_SCALE,
        )
        if (abs(zoomScale - target) > 0.01f) {
            zoomScale = target
            if (target <= 1.01f) {
                panX = 0f
                panY = 0f
            }
        }
    }

    // Handle one-shot jumps (resume last page, Jump-to-Page, Outline, Bookmarks, Search match)
    LaunchedEffect(uiState.jumpNavigation) {
        val jump = uiState.jumpNavigation ?: return@LaunchedEffect
        val clamped = jump.pageIndex.coerceIn(0, (uiState.pageCount - 1).coerceAtLeast(0))
        listState.scrollToItem(clamped)
        onConsumeJumpNavigation(jump.token)
    }

    // Track visible pages and notify ViewModel with quantized render width
    LaunchedEffect(listState, viewportSize.width, renderZoomBucket, uiState.pageCount, uiState.isReady) {
        if (!uiState.isReady || viewportSize.width <= 0 || uiState.pageCount <= 0) return@LaunchedEffect
        val targetWidthPx = (viewportSize.width * renderZoomBucket)
            .roundToInt()
            .coerceIn(ViewerReaderViewModel.MIN_RENDER_WIDTH_PX, ViewerReaderViewModel.MAX_RENDER_WIDTH_PX)

        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.map { it.index }
        }
            .distinctUntilChanged()
            .collect { visible ->
                if (visible.isNotEmpty()) {
                    onVisiblePagesChanged(visible, targetWidthPx)
                }
            }
    }

    // Track dominant page centered in the viewport for smooth, accurate 1-based counter updates
    LaunchedEffect(listState, uiState.pageCount, uiState.isReady) {
        if (!uiState.isReady || uiState.pageCount <= 0) return@LaunchedEffect
        snapshotFlow { computeDominantPageIndex(listState) }
            .distinctUntilChanged()
            .collect { pageIdx ->
                if (pageIdx in 0 until uiState.pageCount) {
                    onCurrentPageChanged(pageIdx)
                }
            }
    }

    val gestureModifier = if (interactionEnabled) {
        Modifier
            .pointerInput(viewportSize) {
                detectTapGestures(
                    onTap = { onToggleImmersive() },
                    onDoubleTap = { tapOffset ->
                        if (zoomScale > 1.05f) {
                            zoomScale = 1f
                            panX = 0f
                            panY = 0f
                        } else {
                            val newScale = DOUBLE_TAP_ZOOM_SCALE
                            val maxPanX = (viewportSize.width * (newScale - 1f)) / 2f
                            val maxPanY = (viewportSize.height * (newScale - 1f)) / 2f
                            val centerX = viewportSize.width / 2f
                            val centerY = viewportSize.height / 2f
                            zoomScale = newScale
                            panX = ((centerX - tapOffset.x) * (newScale - 1f)).coerceIn(-maxPanX, maxPanX)
                            panY = ((centerY - tapOffset.y) * (newScale - 1f)).coerceIn(-maxPanY, maxPanY)
                        }
                        onZoomScaleChanged(zoomScale)
                    },
                )
            }
            .pointerInput(viewportSize, listState) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount >= 2) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newScale = (zoomScale * zoomChange).coerceIn(
                                ViewerReaderViewModel.MIN_ZOOM_SCALE,
                                ViewerReaderViewModel.MAX_ZOOM_SCALE,
                            )
                            val maxPanX = (viewportSize.width * (newScale - 1f)) / 2f
                            val maxPanY = (viewportSize.height * (newScale - 1f)) / 2f
                            zoomScale = newScale
                            if (newScale <= 1.01f) {
                                zoomScale = 1f
                                panX = 0f
                                panY = 0f
                            } else {
                                panX = (panX + panChange.x).coerceIn(-maxPanX, maxPanX)
                                panY = (panY + panChange.y).coerceIn(-maxPanY, maxPanY)
                            }
                            onZoomScaleChanged(zoomScale)
                            event.changes.forEach { change ->
                                if (change.positionChanged()) change.consume()
                            }
                        } else if (pressedCount == 1 && zoomScale > 1.01f) {
                            val panChange = event.calculatePan()
                            val maxPanX = (viewportSize.width * (zoomScale - 1f)) / 2f
                            val maxPanY = (viewportSize.height * (zoomScale - 1f)) / 2f
                            val horizontalDominant = abs(panChange.x) > abs(panChange.y)
                            val atVerticalEdge = (panChange.y > 0f && !listState.canScrollBackward) ||
                                (panChange.y < 0f && !listState.canScrollForward)

                            if (horizontalDominant && maxPanX > 0f) {
                                val nextPanX = (panX + panChange.x).coerceIn(-maxPanX, maxPanX)
                                if (abs(nextPanX - panX) > 0.5f) {
                                    panX = nextPanX
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) change.consume()
                                    }
                                }
                            } else if (atVerticalEdge && maxPanY > 0f) {
                                val nextPanY = (panY + panChange.y).coerceIn(-maxPanY, maxPanY)
                                if (abs(nextPanY - panY) > 0.5f) {
                                    panY = nextPanY
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) change.consume()
                                    }
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
            .then(gestureModifier),
    ) {
        LazyColumn(
            state = listState,
            userScrollEnabled = scrollEnabled,
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = contentPadding.calculateTopPadding() + 12.dp,
                bottom = contentPadding.calculateBottomPadding() + 72.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoomScale
                    scaleY = zoomScale
                    translationX = panX
                    translationY = panY
                },
        ) {
            items(
                count = uiState.pageCount,
                key = { pageIndex -> pageIndex },
            ) { pageIndex ->
                PdfPageCard(
                    pageIndex = pageIndex,
                    pageCount = uiState.pageCount,
                    pageInfo = uiState.pageInfos[pageIndex],
                    bitmap = uiState.renderedPages[pageIndex],
                    isLoading = pageIndex in uiState.loadingPageIndices,
                    readingMode = uiState.readingMode,
                    searchMatches = uiState.search.matchesByPage[pageIndex].orEmpty(),
                    activeMatchGlobalIndex = uiState.search.activeMatchIndex,
                    pageOverlaySlot = pageOverlaySlot,
                )
            }
        }
    }
}

@Composable
private fun PdfPageCard(
    pageIndex: Int,
    pageCount: Int,
    pageInfo: PdfPageInfo?,
    bitmap: Bitmap?,
    isLoading: Boolean,
    readingMode: ReadingMode,
    searchMatches: List<IndexedSearchMatch>,
    activeMatchGlobalIndex: Int,
    pageOverlaySlot: (@Composable (
        pageIndex: Int,
        pageSlotSizePx: IntSize,
        coordinateBridge: ViewerCoordinateBridge,
    ) -> Unit)?,
) {
    val aspectRatio = ViewportViewerCoordinateBridge.effectiveAspectRatio(pageInfo)
    var pageSlotSizePx by remember { mutableStateOf(IntSize.Zero) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(3.dp),
        shadowElevation = 2.dp,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        color = Color.Transparent,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio)
                .onSizeChanged { pageSlotSizePx = it },
        ) {
            // 1. Page Bitmap Surface ONLY receives ReadingMode GPU RenderEffect
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .applyPageReadingMode(readingMode)
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = "Page ${pageIndex + 1} of $pageCount",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.matchParentSize(),
                    )
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                        Text(
                            text = "Page ${pageIndex + 1}",
                            style = QuireMonoTextStyle,
                            color = Color(0xFF6B6B6B),
                        )
                    }
                }
            }

            // 2. Search Match Highlight Overlay (rendered above & untinted by ReadingMode)
            if (searchMatches.isNotEmpty() && pageSlotSizePx.width > 0 && pageSlotSizePx.height > 0) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    for (indexedMatch in searchMatches) {
                        val isActive = indexedMatch.globalIndex == activeMatchGlobalIndex
                        val fillColor = if (isActive) ACTIVE_MATCH_FILL else SECONDARY_MATCH_FILL
                        for (rect in indexedMatch.match.boundsNormalized) {
                            val (topLeft, bottomRight) = DefaultViewerCoordinateBridge.normalizedRectToScreen(
                                rect = rect,
                                pageSlotSizePx = pageSlotSizePx,
                            )
                            val rectSize = Size(
                                width = (bottomRight.x - topLeft.x).coerceAtLeast(2f),
                                height = (bottomRight.y - topLeft.y).coerceAtLeast(2f),
                            )
                            val radius = CornerRadius(4f, 4f)
                            drawRoundRect(
                                color = fillColor,
                                topLeft = topLeft,
                                size = rectSize,
                                cornerRadius = radius,
                            )
                            if (isActive) {
                                drawRoundRect(
                                    color = ACTIVE_MATCH_STROKE,
                                    topLeft = topLeft,
                                    size = rectSize,
                                    cornerRadius = radius,
                                    style = Stroke(width = 2f),
                                )
                            }
                        }
                    }
                }
            }

            // 3. Optional Annotation Overlay Slot (Agent 09's AnnotationOverlayHost)
            if (pageOverlaySlot != null && pageSlotSizePx.width > 0 && pageSlotSizePx.height > 0) {
                Box(modifier = Modifier.matchParentSize()) {
                    pageOverlaySlot(pageIndex, pageSlotSizePx, DefaultViewerCoordinateBridge)
                }
            }
        }
    }
}

/**
 * Floating 1-based tabular page counter pill (`12 / 48`). Tapping opens the Jump-to-Page dialog.
 */
@Composable
fun ViewerPageCounterPill(
    currentPageIndexZeroBased: Int,
    totalPages: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = formatPageCounter(currentPageIndexZeroBased, totalPages)
    val oneBased = (currentPageIndexZeroBased + 1).coerceIn(1, totalPages.coerceAtLeast(1))
    Surface(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = 48.dp)
            .semantics {
                role = Role.Button
                contentDescription = "Page $oneBased of $totalPages. Tap to jump to a page."
            },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.90f),
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 4.dp,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = QuireMonoTextStyle,
                color = MaterialTheme.colorScheme.inverseOnSurface,
            )
        }
    }
}

/**
 * Floating top in-document search pill with debounced query input, tabular match counter,
 * previous/next navigation, and honest scanned-PDF fallback messaging.
 */
@Composable
fun ViewerSearchBarPill(
    searchState: SearchUiState,
    onQueryChanged: (String) -> Unit,
    onNextMatch: () -> Unit,
    onPreviousMatch: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, end = 6.dp),
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (searchState.query.isEmpty()) {
                        Text(
                            text = if (searchState.isSearchSupported) {
                                "Find in document"
                            } else {
                                "Text search unavailable"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = searchState.query,
                        onValueChange = onQueryChanged,
                        enabled = searchState.isSearchSupported,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onNextMatch() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (searchState.isSearching) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .padding(horizontal = 6.dp)
                            .size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else if (searchState.query.isNotBlank() && searchState.isSearchSupported) {
                    Text(
                        text = searchState.matchCounterLabel,
                        style = QuireMonoTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }

                val hasMatches = searchState.totalMatches > 0
                IconButton(
                    onClick = onPreviousMatch,
                    enabled = hasMatches,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowUp,
                        contentDescription = "Previous match",
                    )
                }

                IconButton(
                    onClick = onNextMatch,
                    enabled = hasMatches,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "Next match",
                    )
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close search",
                    )
                }
            }

            if (!searchState.isSearchSupported) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = "Text search unavailable on image-only PDFs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            } else if (!searchState.errorMessage.isNullOrBlank()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = searchState.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/**
 * 1-based Jump-to-Page dialog validated strictly against `1..pageCount`.
 */
@Composable
fun JumpToPageDialog(
    currentPageIndexZeroBased: Int,
    pageCount: Int,
    onDismiss: () -> Unit,
    onConfirmOneBasedPage: (Int) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val currentOneBased = (currentPageIndexZeroBased + 1).coerceIn(1, pageCount.coerceAtLeast(1))
    var inputText by remember(currentOneBased) { mutableStateOf(currentOneBased.toString()) }
    var validationError by remember { mutableStateOf<String?>(null) }

    fun submit() {
        val parsed = inputText.trim().toIntOrNull()
        if (parsed == null || parsed !in 1..pageCount) {
            validationError = "Enter a page number between 1 and $pageCount."
            return
        }
        if (onConfirmOneBasedPage(parsed)) {
            validationError = null
        } else {
            validationError = "Enter a page number between 1 and $pageCount."
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            Text(
                text = "Go to page",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Enter a page between 1 and $pageCount.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { next ->
                        inputText = next.filter { it.isDigit() }
                        validationError = null
                    },
                    label = { Text(text = "Page number") },
                    singleLine = true,
                    isError = validationError != null,
                    supportingText = validationError?.let { msg ->
                        { Text(text = msg, color = MaterialTheme.colorScheme.error) }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = { submit() },
                        onDone = { submit() },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = ::submit,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = "Go")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = "Cancel")
            }
        },
    )
}

/**
 * Dual-tab ModalBottomSheet for Document Outline (Table of Contents) and user Bookmarks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutlineAndBookmarksSheet(
    outlineState: OutlineUiState,
    bookmarks: List<PdfBookmark>,
    onSelectTab: (OutlineSheetTab) -> Unit,
    onDismiss: () -> Unit,
    onSelectPage: (Int) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val flattenedOutline = remember(outlineState.outlineItems) {
        flattenOutline(outlineState.outlineItems)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 280.dp, max = 560.dp),
        ) {
            PrimaryTabRow(selectedTabIndex = outlineState.selectedTab.ordinal) {
                Tab(
                    selected = outlineState.selectedTab == OutlineSheetTab.OUTLINE,
                    onClick = { onSelectTab(OutlineSheetTab.OUTLINE) },
                    text = { Text(text = "Contents") },
                )
                Tab(
                    selected = outlineState.selectedTab == OutlineSheetTab.BOOKMARKS,
                    onClick = { onSelectTab(OutlineSheetTab.BOOKMARKS) },
                    text = {
                        val suffix = if (bookmarks.isNotEmpty()) " (${bookmarks.size})" else ""
                        Text(text = "Bookmarks$suffix")
                    },
                )
            }

            when (outlineState.selectedTab) {
                OutlineSheetTab.OUTLINE -> {
                    when {
                        outlineState.isLoadingOutline -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                        }

                        outlineState.outlineError != null -> {
                            RecoverableErrorPanel(
                                error = outlineState.outlineError,
                                title = "Couldn't load contents",
                                primaryActionLabel = null,
                            )
                        }

                        flattenedOutline.isEmpty() -> {
                            QuireEmptyState(
                                icon = Icons.AutoMirrored.Outlined.MenuBook,
                                title = "No table of contents",
                                description = "This PDF doesn't include a built-in outline. Use Bookmarks to save key pages.",
                            )
                        }

                        else -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(vertical = 8.dp),
                            ) {
                                items(
                                    items = flattenedOutline,
                                    key = { entry -> "${entry.index}_${entry.item.pageIndex}_${entry.item.title}" },
                                ) { entry ->
                                    OutlineEntryRow(
                                        entry = entry,
                                        onClick = { onSelectPage(entry.item.pageIndex) },
                                    )
                                }
                            }
                        }
                    }
                }

                OutlineSheetTab.BOOKMARKS -> {
                    if (bookmarks.isEmpty()) {
                        QuireEmptyState(
                            icon = Icons.Outlined.Bookmarks,
                            title = "No bookmarks yet",
                            description = "Tap the bookmark icon while reading to save pages for quick access.",
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 8.dp),
                        ) {
                            items(
                                items = bookmarks,
                                key = { it.id },
                            ) { bookmark ->
                                BookmarkRow(
                                    bookmark = bookmark,
                                    onClick = { onSelectPage(bookmark.pageIndex) },
                                    onDelete = { onDeleteBookmark(bookmark.id) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reusable Reading Mode selector row (`STANDARD`, `DARK_SMART_INVERT`, `SEPIA`) exported for
 * the enclosing `ViewerScreen` toolbar/sheet.
 */
@Composable
fun ReadingModeSelectorRow(
    selectedMode: ReadingMode,
    onSelectMode: (ReadingMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ReadingMode.entries.forEach { mode ->
            val selected = mode == selectedMode
            val (label, icon) = when (mode) {
                ReadingMode.STANDARD -> "Standard" to Icons.Outlined.LightMode
                ReadingMode.DARK_SMART_INVERT -> "Dark" to Icons.Outlined.DarkMode
                ReadingMode.SEPIA -> "Sepia" to Icons.Outlined.Contrast
            }
            FilterChip(
                selected = selected,
                onClick = { onSelectMode(mode) },
                label = { Text(text = label) },
                leadingIcon = {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}

@Composable
private fun ReaderLoadingState(
    progress: com.quire.pdf.core.model.PdfOperationProgress?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val fraction = progress?.fraction
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape),
                )
            } else {
                CircularProgressIndicator()
            }
            Text(
                text = progress?.stage?.toStageLabel() ?: "Opening PDF...",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OutlineEntryRow(
    entry: FlattenedOutlineEntry,
    onClick: () -> Unit,
) {
    val indentDp = (entry.depth.coerceAtMost(4) * 16).dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(start = 16.dp + indentDp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = entry.item.title.ifBlank { "Untitled section" },
            style = if (entry.depth == 0) {
                MaterialTheme.typography.bodyLarge
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = "${entry.item.pageIndex + 1}",
            style = QuireMonoTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BookmarkRow(
    bookmark: PdfBookmark,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Bookmark,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = bookmark.label.ifBlank { "Page ${bookmark.pageIndex + 1}" },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Page ${bookmark.pageIndex + 1}",
                style = QuireMonoTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(
            onClick = onDelete,
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = "Remove bookmark on page ${bookmark.pageIndex + 1}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun KeepScreenOnEffect(keepScreenOn: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    DisposableEffect(view, keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose {
            view.keepScreenOn = false
        }
    }
}

private data class FlattenedOutlineEntry(
    val index: Int,
    val depth: Int,
    val item: PdfOutlineItem,
)

private fun flattenOutline(items: List<PdfOutlineItem>): List<FlattenedOutlineEntry> {
    val out = mutableListOf<FlattenedOutlineEntry>()
    fun walk(list: List<PdfOutlineItem>, depth: Int) {
        for (item in list) {
            out += FlattenedOutlineEntry(index = out.size, depth = depth, item = item)
            if (item.children.isNotEmpty()) {
                walk(item.children, depth + 1)
            }
        }
    }
    walk(items, depth = 0)
    return out
}

internal fun quantizedZoomBucket(zoomScale: Float): Float = when {
    zoomScale < 1.25f -> 1.0f
    zoomScale < 1.75f -> 1.5f
    zoomScale < 2.50f -> 2.0f
    zoomScale < 3.50f -> 3.0f
    else -> 4.0f
}

private fun computeDominantPageIndex(listState: LazyListState): Int {
    val layoutInfo = listState.layoutInfo
    val visible = layoutInfo.visibleItemsInfo
    if (visible.isEmpty()) return listState.firstVisibleItemIndex

    val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
    val centeredItem = visible.minByOrNull { item ->
        val itemCenter = item.offset + item.size / 2
        abs(itemCenter - viewportCenter)
    }
    return centeredItem?.index ?: listState.firstVisibleItemIndex
}
