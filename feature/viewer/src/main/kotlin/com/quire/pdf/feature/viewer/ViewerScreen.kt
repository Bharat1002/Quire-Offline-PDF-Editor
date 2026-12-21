package com.quire.pdf.feature.viewer

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.database.BookmarkRepository
import com.quire.pdf.core.database.PreferencesRepository
import com.quire.pdf.core.database.RecentDocumentRepository
import com.quire.pdf.core.database.SignatureRepository
import com.quire.pdf.core.model.QuireRoute
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.ui.components.QuireScaffold
import com.quire.pdf.core.ui.util.toUserMessage
import com.quire.pdf.feature.viewer.annotation.AnnotationExportState
import com.quire.pdf.feature.viewer.annotation.AnnotationOverlayHost
import com.quire.pdf.feature.viewer.annotation.AnnotationSessionDialogs
import com.quire.pdf.feature.viewer.annotation.AnnotationSessionViewModel
import com.quire.pdf.feature.viewer.annotation.AnnotationToolbar
import com.quire.pdf.feature.viewer.annotation.FormReadOnlyNoticeBanner
import com.quire.pdf.feature.viewer.annotation.PendingExportRetryBanner
import com.quire.pdf.feature.viewer.annotation.rememberSignatureBitmapLoader
import com.quire.pdf.feature.viewer.reader.DocumentLoadState
import com.quire.pdf.feature.viewer.reader.OutlineSheetTab
import com.quire.pdf.feature.viewer.reader.PageBitmapCache
import com.quire.pdf.feature.viewer.reader.ViewerReaderPane
import com.quire.pdf.feature.viewer.reader.ViewerReaderViewModel
import com.quire.pdf.feature.viewer.readaloud.AndroidOfflineTtsBackend
import com.quire.pdf.feature.viewer.readaloud.ReadAloudController
import com.quire.pdf.feature.viewer.readaloud.ReadAloudMiniBar

/**
 * Thin Coordinator shell uniting `:feature:viewer/reader` (Agent 08) and
 * `:feature:viewer/annotation` (Agent 09) without cross-package coupling.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerRouteEntry(
    uriString: String,
    initialPageIndex: Int,
    pdfSourceResolver: PdfSourceResolver,
    pdfReadEngine: PdfReadEngine,
    pdfMutationEngine: PdfMutationEngine,
    stagingStore: StagingAndPendingStore,
    recentDocumentRepository: RecentDocumentRepository,
    bookmarkRepository: BookmarkRepository,
    signatureRepository: SignatureRepository,
    preferencesRepository: PreferencesRepository,
    safUriHelper: SafUriHelper,
    dispatchers: QuireDispatchers,
    pageBitmapCache: PageBitmapCache,
    onNavigateBack: () -> Unit,
    onNavigateToTool: (QuireRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val readerViewModel: ViewerReaderViewModel = viewModel(
        key = "viewer_reader_$uriString",
        factory = ViewerReaderViewModel.factory(
            uriString = uriString,
            initialPageIndex = initialPageIndex,
            pdfSourceResolver = pdfSourceResolver,
            pdfReadEngine = pdfReadEngine,
            recentDocumentRepository = recentDocumentRepository,
            bookmarkRepository = bookmarkRepository,
            preferencesRepository = preferencesRepository,
            safUriHelper = safUriHelper,
            dispatchers = dispatchers,
            pageBitmapCache = pageBitmapCache,
        ),
    )

    val annotationViewModel: AnnotationSessionViewModel = viewModel(
        key = "viewer_annotation_$uriString",
        factory = AnnotationSessionViewModel.factory(
            mutationEngine = pdfMutationEngine,
            stagingStore = stagingStore,
            signatureRepository = signatureRepository,
            dispatchers = dispatchers,
        ),
    )

    val readerState by readerViewModel.uiState.collectAsStateWithLifecycle()
    val annotationState by annotationViewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showOverflowMenu by remember { mutableStateOf(false) }

    val appContext = LocalContext.current.applicationContext
    val readAloudScope = rememberCoroutineScope()
    val readAloudController = remember(uriString, appContext) {
        ReadAloudController(
            scope = readAloudScope,
            ttsBackend = AndroidOfflineTtsBackend(appContext),
            extractPageText = { pageIdx -> readerViewModel.extractPageText(pageIdx) },
            onNavigateToPage = { pageIdx -> readerViewModel.jumpToPage(pageIdx) },
        )
    }
    val readAloudState by readAloudController.uiState.collectAsStateWithLifecycle()
    DisposableEffect(readAloudController) {
        onDispose { readAloudController.shutdown() }
    }

    val readyState = readerState.loadState as? DocumentLoadState.Ready
    LaunchedEffect(uriString, readyState?.info?.formSupport) {
        if (readyState != null) {
            annotationViewModel.bindDocument(uriString, readyState.info.formSupport)
        }
    }

    val createCopyLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { destinationUri ->
        if (destinationUri != null) {
            annotationViewModel.exportPendingCopy(destinationUri)
        }
    }

    // Trigger SAF Save a Copy automatically once annotated output is staged & validated
    LaunchedEffect(annotationState.exportState) {
        when (val export = annotationState.exportState) {
            is AnnotationExportState.ReadyToExport -> {
                createCopyLauncher.launch(export.pending.suggestedFileName)
            }
            is AnnotationExportState.ExportSucceeded -> {
                snackbarHostState.showSnackbar("Saved annotated copy safely.")
                annotationViewModel.acknowledgeExportSuccess()
            }
            else -> Unit
        }
    }

    LaunchedEffect(annotationState.error) {
        val err = annotationState.error ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(err.toUserMessage())
        annotationViewModel.clearError()
    }

    val handleExitRequest = {
        annotationViewModel.onRequestExit(onExitAllowed = onNavigateBack)
    }

    BackHandler(enabled = annotationState.hasUnsavedChanges || annotationState.isEditing) {
        if (annotationState.hasUnsavedChanges) {
            handleExitRequest()
        } else {
            annotationViewModel.setEditing(false)
        }
    }

    val signatureBitmapLoader = rememberSignatureBitmapLoader(
        loadBytes = { key -> annotationViewModel.loadSignatureBytes(key) },
        dispatchers = dispatchers,
    )

    val chromeVisible = !readerState.isImmersive || annotationState.isEditing

    QuireScaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            AnimatedVisibility(visible = chromeVisible, enter = fadeIn(), exit = fadeOut()) {
                TopAppBar(
                    title = {
                        Text(
                            text = readerState.displayName.ifBlank { "Document" },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = handleExitRequest) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    },
                    actions = {
                        if (readyState != null) {
                            IconButton(onClick = { readerViewModel.openSearch() }) {
                                Icon(Icons.Outlined.Search, contentDescription = "Search text")
                            }
                            IconButton(onClick = { readerViewModel.toggleCurrentPageBookmark() }) {
                                Icon(
                                    imageVector = if (readerState.isCurrentPageBookmarked) {
                                        Icons.Outlined.Bookmark
                                    } else {
                                        Icons.Outlined.BookmarkBorder
                                    },
                                    contentDescription = if (readerState.isCurrentPageBookmarked) {
                                        "Remove bookmark"
                                    } else {
                                        "Bookmark page"
                                    },
                                )
                            }
                            IconButton(onClick = { readerViewModel.openOutlineSheet(OutlineSheetTab.OUTLINE) }) {
                                Icon(Icons.AutoMirrored.Outlined.List, contentDescription = "Contents and bookmarks")
                            }
                            IconButton(onClick = { readerViewModel.cycleReadingMode() }) {
                                Icon(Icons.Outlined.Contrast, contentDescription = "Switch reading mode")
                            }
                            IconButton(onClick = { annotationViewModel.toggleEditing() }) {
                                Icon(
                                    imageVector = if (annotationState.isEditing) {
                                        Icons.Outlined.EditOff
                                    } else {
                                        Icons.Outlined.Edit
                                    },
                                    contentDescription = if (annotationState.isEditing) {
                                        "Exit edit mode"
                                    } else {
                                        "Annotate and sign"
                                    },
                                )
                            }
                            Box {
                                IconButton(onClick = { showOverflowMenu = true }) {
                                    Icon(Icons.Outlined.MoreVert, contentDescription = "Document tools")
                                }
                                DropdownMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Read Aloud (Offline)") },
                                        onClick = {
                                            showOverflowMenu = false
                                            annotationViewModel.setEditing(false)
                                            readAloudController.startFromPage(
                                                pageIndex = readerState.currentPageIndex,
                                                totalPages = readerState.pageCount,
                                            )
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Organize Pages") },
                                        onClick = {
                                            showOverflowMenu = false
                                            onNavigateToTool(QuireRoute.PageOrganizer(uriString))
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Split PDF") },
                                        onClick = {
                                            showOverflowMenu = false
                                            onNavigateToTool(QuireRoute.SplitPdf(uriString))
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Compress PDF") },
                                        onClick = {
                                            showOverflowMenu = false
                                            onNavigateToTool(QuireRoute.CompressPdf(uriString))
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Security & Metadata") },
                                        onClick = {
                                            showOverflowMenu = false
                                            onNavigateToTool(QuireRoute.SecurityTools(uriString))
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Add Watermark") },
                                        onClick = {
                                            showOverflowMenu = false
                                            onNavigateToTool(QuireRoute.WatermarkTool(uriString))
                                        },
                                    )
                                }
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (annotationState.isEditing && readyState != null) {
                AnnotationToolbar(
                    uiState = annotationState,
                    onSelectTool = annotationViewModel::selectTool,
                    onSelectColor = annotationViewModel::selectColor,
                    onSelectStrokeWidth = annotationViewModel::selectStrokeWidth,
                    onSelectTextSize = annotationViewModel::selectTextSize,
                    onOpenSignaturePicker = annotationViewModel::openSignatureSheet,
                    onUndo = annotationViewModel::undo,
                    onRedo = annotationViewModel::redo,
                    onSaveCopy = {
                        annotationViewModel.buildAnnotatedCopy(
                            sourceUri = Uri.parse(uriString),
                            password = null,
                        )
                    },
                )
            } else if (readAloudState.isVisible && readyState != null) {
                ReadAloudMiniBar(
                    state = readAloudState,
                    onTogglePlayPause = readAloudController::togglePlayPause,
                    onPreviousPage = readAloudController::previousPage,
                    onNextPage = readAloudController::nextPage,
                    onCycleSpeed = readAloudController::cycleSpeed,
                    onClose = readAloudController::stopAndClose,
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val formNotice = annotationState.formNotice
            if (formNotice != null && !annotationState.isFormNoticeDismissed) {
                FormReadOnlyNoticeBanner(
                    notice = formNotice,
                    onDismiss = annotationViewModel::dismissFormNotice,
                )
            }

            val failedExport = annotationState.exportState as? AnnotationExportState.ExportFailed
            if (failedExport != null) {
                PendingExportRetryBanner(
                    error = failedExport.error,
                    suggestedFileName = failedExport.pending.suggestedFileName,
                    onRetrySave = {
                        createCopyLauncher.launch(failedExport.pending.suggestedFileName)
                    },
                    onDiscardPending = { annotationViewModel.discardSessionAndPending() },
                )
            }

            ViewerReaderPane(
                viewModel = readerViewModel,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(bottom = 16.dp),
                interactionEnabled = !annotationState.isEditing,
                scrollEnabled = !annotationState.isEditing,
                onPasswordDismissed = onNavigateBack,
                pageOverlaySlot = { pageIndex, _, coordinateBridge ->
                    AnnotationOverlayHost(
                        pageIndex = pageIndex,
                        commands = annotationState.commands,
                        isEditing = annotationState.isEditing,
                        activeTool = annotationState.activeTool,
                        activeColorArgb = annotationState.activeColorArgb,
                        activeStrokeWidthFraction = annotationState.activeStrokeWidthFraction,
                        activeSignaturePlacement = annotationState.activeSignaturePlacement,
                        signatureBitmapProvider = signatureBitmapLoader,
                        onCommitStroke = annotationViewModel::addInkStroke,
                        onTapPlaceTextBox = annotationViewModel::openTextBoxDraft,
                        onEraseAt = annotationViewModel::eraseAt,
                        onUpdateSignaturePlacement = annotationViewModel::updateSignaturePlacement,
                        onConfirmSignaturePlacement = annotationViewModel::confirmSignaturePlacement,
                        onCancelSignaturePlacement = annotationViewModel::cancelSignaturePlacement,
                        coordinateBridge = coordinateBridge,
                    )
                },
            )
        }
    }

    val currentPageIndex = readerState.currentPageIndex
    AnnotationSessionDialogs(
        uiState = annotationState,
        currentPageIndex = currentPageIndex,
        signatureBitmapProvider = signatureBitmapLoader,
        onSelectTextColor = annotationViewModel::selectColor,
        onSelectTextSize = annotationViewModel::selectTextSize,
        onCommitTextBox = { text, pageIdx, anchor ->
            annotationViewModel.commitTextBox(
                text = text,
                pageIndex = pageIdx,
                anchorNormalized = anchor,
            )
        },
        onDismissTextBoxDraft = annotationViewModel::dismissTextBoxDraft,
        onSelectSavedSignature = { sig, pageIdx ->
            annotationViewModel.startSignaturePlacement(
                signature = sig,
                pageIndex = pageIdx,
            )
        },
        onSaveNewSignature = { label, pngBytes, aspect ->
            annotationViewModel.saveNewSignature(
                label = label,
                pngBytes = pngBytes,
                aspectRatio = aspect,
                autoPlaceOnPageIndex = currentPageIndex,
            )
        },
        onDeleteSavedSignature = annotationViewModel::deleteSavedSignature,
        onDismissSignatureSheet = annotationViewModel::closeSignatureSheet,
        onCancelOperation = annotationViewModel::cancelActiveOperation,
        onSaveCopyFromDiscardSheet = {
            annotationViewModel.dismissDiscardOrSaveSheet()
            annotationViewModel.buildAnnotatedCopy(sourceUri = Uri.parse(uriString))
        },
        onDiscardAndExit = {
            annotationViewModel.discardSessionAndPending(onDiscarded = onNavigateBack)
        },
        onKeepEditing = annotationViewModel::dismissDiscardOrSaveSheet,
    )
}
