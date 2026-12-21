package com.quire.pdf.feature.tools.pages

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.database.BookmarkRepository
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.ui.components.ConfirmDiscardOrSaveSheet
import com.quire.pdf.core.ui.components.OperationProgressDialog
import com.quire.pdf.core.ui.components.PageThumbnailCard
import com.quire.pdf.core.ui.components.PdfPasswordDialog
import com.quire.pdf.core.ui.components.QuireEmptyState
import com.quire.pdf.core.ui.components.QuireScaffold
import com.quire.pdf.core.ui.components.RecoverableErrorPanel
import com.quire.pdf.core.ui.components.buildPageThumbnailContentDescription
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.formatFileSize
import com.quire.pdf.core.ui.util.toUserMessage

/**
 * Navigation entry point for the Page Organizer tool (`QuireRoute.PageOrganizer`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageOrganizerRouteEntry(
    uriString: String,
    sourceResolver: PdfSourceResolver,
    readEngine: PdfReadEngine,
    mutationEngine: PdfMutationEngine,
    stagingStore: StagingAndPendingStore,
    safUriHelper: SafUriHelper,
    bookmarkRepository: BookmarkRepository,
    dispatchers: QuireDispatchers,
    onNavigateBack: () -> Unit,
    onOpenPdf: (uriString: String) -> Unit,
    modifier: Modifier = Modifier,
    onBookmarksRemapped: (oldToNewPageMap: Map<Int, Int?>) -> Unit = {},
) {
    val factory = remember(uriString) {
        PageOrganizerViewModel.provideFactory(
            sourceUriString = uriString,
            sourceResolver = sourceResolver,
            readEngine = readEngine,
            mutationEngine = mutationEngine,
            stagingStore = stagingStore,
            safUriHelper = safUriHelper,
            bookmarkRepository = bookmarkRepository,
            dispatchers = dispatchers,
            onBookmarksRemapped = onBookmarksRemapped,
        )
    }
    val viewModel: PageOrganizerViewModel = viewModel(
        key = "page_organizer_$uriString",
        factory = factory,
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var showDiscardSheet by remember { mutableStateOf(false) }
    var lastAutoLaunchedPendingId by remember { mutableStateOf<String?>(null) }
    var awaitingPickerForPendingId by remember { mutableStateOf<String?>(null) }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { destinationUri ->
        awaitingPickerForPendingId = null
        if (destinationUri != null) {
            viewModel.exportPendingToDestination(destinationUri)
        }
    }

    val pendingExport = uiState.pendingExport
    LaunchedEffect(pendingExport?.output?.id) {
        val pending = pendingExport ?: return@LaunchedEffect
        if (pending.exportError == null && lastAutoLaunchedPendingId != pending.output.id) {
            lastAutoLaunchedPendingId = pending.output.id
            awaitingPickerForPendingId = pending.output.id
            createDocumentLauncher.launch(pending.suggestedFileName)
        }
    }

    val handleBack: () -> Unit = {
        if (uiState.reviewSummary.hasChanges && uiState.activeProgress == null) {
            showDiscardSheet = true
        } else {
            onNavigateBack()
        }
    }

    BackHandler(enabled = uiState.reviewSummary.hasChanges && uiState.activeProgress == null) {
        showDiscardSheet = true
    }

    PageOrganizerScreen(
        uiState = uiState,
        onNavigateBack = handleBack,
        onRetryLoad = viewModel::retryLoad,
        onRequestThumbnail = viewModel::requestThumbnail,
        onToggleSelection = viewModel::toggleSelection,
        onSelectAll = viewModel::selectAll,
        onClearSelection = viewModel::clearSelection,
        onMovePageEarlier = viewModel::movePageEarlier,
        onMovePageLater = viewModel::movePageLater,
        onMoveSelectedEarlier = viewModel::moveSelectedEarlier,
        onMoveSelectedLater = viewModel::moveSelectedLater,
        onRotatePageCw = viewModel::rotatePageCw,
        onRotateSelectedCw = viewModel::rotateSelectedCw,
        onRotateSelected180 = viewModel::rotateSelected180,
        onDeleteSelected = viewModel::deleteSelected,
        onUndoDelete = viewModel::undoLastDelete,
        onExtractSelected = viewModel::prepareExtractSelected,
        onSaveCopy = viewModel::prepareOrganizeExport,
        onCancelOperation = viewModel::cancelActiveOperation,
        onSubmitPassword = viewModel::submitPassword,
        onDismissPassword = {
            viewModel.dismissPasswordPrompt()
            if (uiState.pages.isEmpty()) {
                onNavigateBack()
            }
        },
        onConsumeSnackbar = viewModel::consumeSnackbar,
        onLaunchPendingSavePicker = { suggestedName ->
            awaitingPickerForPendingId = uiState.pendingExport?.output?.id
            createDocumentLauncher.launch(suggestedName)
        },
        onDiscardPendingExport = viewModel::discardPendingExport,
        showPendingActionDialog = pendingExport != null &&
            uiState.activeProgress == null &&
            awaitingPickerForPendingId != pendingExport.output.id,
        onOpenExportedPdf = { exportedUri ->
            viewModel.dismissExportSuccess()
            onOpenPdf(exportedUri)
        },
        onDismissExportSuccess = viewModel::dismissExportSuccess,
        modifier = modifier,
    )

    if (showDiscardSheet) {
        ConfirmDiscardOrSaveSheet(
            onSaveCopy = {
                showDiscardSheet = false
                viewModel.prepareOrganizeExport()
            },
            onDiscard = {
                showDiscardSheet = false
                onNavigateBack()
            },
            onKeepEditing = { showDiscardSheet = false },
            title = "Unsaved page changes",
            message = "Save your organized pages as a new PDF copy, or discard your edits. Your original file remains untouched.",
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PageOrganizerScreen(
    uiState: PageOrganizerUiState,
    onNavigateBack: () -> Unit,
    onRetryLoad: () -> Unit,
    onRequestThumbnail: (Int) -> Unit,
    onToggleSelection: (Int) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onMovePageEarlier: (Int) -> Unit,
    onMovePageLater: (Int) -> Unit,
    onMoveSelectedEarlier: () -> Unit,
    onMoveSelectedLater: () -> Unit,
    onRotatePageCw: (Int) -> Unit,
    onRotateSelectedCw: () -> Unit,
    onRotateSelected180: () -> Unit,
    onDeleteSelected: () -> Unit,
    onUndoDelete: () -> Unit,
    onExtractSelected: () -> Unit,
    onSaveCopy: () -> Unit,
    onCancelOperation: () -> Unit,
    onSubmitPassword: (com.quire.pdf.core.model.PdfPassword) -> Unit,
    onDismissPassword: () -> Unit,
    onConsumeSnackbar: (Long) -> Unit,
    onLaunchPendingSavePicker: (String) -> Unit,
    onDiscardPendingExport: () -> Unit,
    showPendingActionDialog: Boolean,
    onOpenExportedPdf: (String) -> Unit,
    onDismissExportSuccess: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(uiState.snackbarMessage?.id) {
        val message = uiState.snackbarMessage ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = message.text,
            actionLabel = message.actionLabel,
            duration = if (message.isUndoDelete) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed && message.isUndoDelete) {
            onUndoDelete()
        }
        onConsumeSnackbar(message.id)
    }

    QuireScaffold(
        modifier = modifier,
        topBar = {
            if (uiState.hasSelection) {
                TopAppBar(
                    title = {
                        Text(
                            text = "${uiState.selectedPageIds.size} selected",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onClearSelection,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Clear selection",
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onSelectAll,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SelectAll,
                                contentDescription = "Select all pages",
                            )
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "Organize Pages",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (uiState.sourceDisplayName.isNotBlank()) {
                                Text(
                                    text = uiState.sourceDisplayName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Navigate back",
                            )
                        }
                    },
                    actions = {
                        if (uiState.pages.isNotEmpty()) {
                            IconButton(
                                onClick = onSelectAll,
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.SelectAll,
                                    contentDescription = "Select all pages",
                                )
                            }
                        }
                    },
                )
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (!uiState.isLoadingDocument && uiState.loadError == null && uiState.pages.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (uiState.hasSelection) {
                        SelectionActionBar(
                            canMoveEarlier = uiState.canMoveSingleSelectedEarlier,
                            canMoveLater = uiState.canMoveSingleSelectedLater,
                            onMoveEarlier = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onMoveSelectedEarlier()
                            },
                            onMoveLater = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onMoveSelectedLater()
                            },
                            onRotateCw = onRotateSelectedCw,
                            onRotate180 = onRotateSelected180,
                            onExtract = onExtractSelected,
                            onDelete = onDeleteSelected,
                        )
                        HorizontalDivider()
                    }
                    ReviewSummaryBar(
                        summary = uiState.reviewSummary,
                        onSaveCopy = onSaveCopy,
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                uiState.isLoadingDocument -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = "Loading pages...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                uiState.loadError != null -> {
                    RecoverableErrorPanel(
                        error = uiState.loadError,
                        title = "Couldn't open PDF",
                        primaryActionLabel = "Try again",
                        onPrimaryAction = onRetryLoad,
                        secondaryActionLabel = "Go back",
                        onSecondaryAction = onNavigateBack,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                uiState.pages.isEmpty() -> {
                    QuireEmptyState(
                        icon = Icons.Outlined.Description,
                        title = "No pages found",
                        description = "This PDF does not contain any pages to organize.",
                        primaryActionLabel = "Go back",
                        onPrimaryAction = onNavigateBack,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                else -> {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val columnCount = if (maxWidth >= 600.dp) 3 else 2
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columnCount),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(
                                items = uiState.pages,
                                key = { _, item -> item.id },
                            ) { index, item ->
                                LaunchedEffect(item.sourcePageIndex) {
                                    onRequestThumbnail(item.sourcePageIndex)
                                }

                                val bitmap = uiState.thumbnails[item.sourcePageIndex]
                                val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
                                val isSelected = item.id in uiState.selectedPageIds
                                val canMoveEarlier = index > 0
                                val canMoveLater = index < uiState.pages.lastIndex

                                val description = buildString {
                                    append(
                                        buildPageThumbnailContentDescription(
                                            pageIndexZeroBased = index,
                                            isSelected = isSelected,
                                            rotationDegrees = item.additionalRotation.degrees,
                                        ),
                                    )
                                    if (item.sourcePageIndex != index) {
                                        append(", originally page ")
                                        append(item.sourcePageIndex + 1)
                                    }
                                }

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .semantics {
                                            customActions = buildList {
                                                if (canMoveEarlier) {
                                                    add(
                                                        CustomAccessibilityAction("Move earlier") {
                                                            onMovePageEarlier(item.id)
                                                            true
                                                        },
                                                    )
                                                }
                                                if (canMoveLater) {
                                                    add(
                                                        CustomAccessibilityAction("Move later") {
                                                            onMovePageLater(item.id)
                                                            true
                                                        },
                                                    )
                                                }
                                                add(
                                                    CustomAccessibilityAction("Rotate 90 degrees clockwise") {
                                                        onRotatePageCw(item.id)
                                                        true
                                                    },
                                                )
                                            }
                                        },
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    PageThumbnailCard(
                                        pageIndexZeroBased = index,
                                        thumbnail = imageBitmap,
                                        isSelected = isSelected,
                                        rotationDegrees = item.additionalRotation.degrees,
                                        onClick = { onToggleSelection(item.id) },
                                        contentDescription = description,
                                    )

                                    if (item.sourcePageIndex != index) {
                                        Text(
                                            text = "Orig. p. ${item.sourcePageIndex + 1}",
                                            style = QuireMonoTextStyle,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.align(Alignment.CenterHorizontally),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    uiState.passwordPrompt?.let { prompt ->
        PdfPasswordDialog(
            onSubmit = onSubmitPassword,
            onDismiss = onDismissPassword,
            documentName = prompt.documentName,
            errorMessage = prompt.errorMessage,
            isSubmitting = prompt.isSubmitting,
        )
    }

    uiState.activeProgress?.let { progress ->
        OperationProgressDialog(
            progress = progress,
            title = uiState.activeOperationTitle.ifBlank { "Processing PDF" },
            onCancel = onCancelOperation,
        )
    }

    if (showPendingActionDialog) {
        uiState.pendingExport?.let { pending ->
            PendingExportDialog(
                pending = pending,
                onSaveClick = { onLaunchPendingSavePicker(pending.suggestedFileName) },
                onDiscardClick = onDiscardPendingExport,
            )
        }
    }

    uiState.exportSuccess?.let { success ->
        ExportSuccessDialog(
            success = success,
            onOpenPdf = { onOpenExportedPdf(success.destinationUriString) },
            onDismiss = onDismissExportSuccess,
        )
    }
}

@Composable
private fun SelectionActionBar(
    canMoveEarlier: Boolean,
    canMoveLater: Boolean,
    onMoveEarlier: () -> Unit,
    onMoveLater: () -> Unit,
    onRotateCw: () -> Unit,
    onRotate180: () -> Unit,
    onExtract: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onMoveEarlier,
                enabled = canMoveEarlier,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = "Earlier")
            }

            TextButton(
                onClick = onMoveLater,
                enabled = canMoveLater,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = "Later")
            }

            TextButton(
                onClick = onRotateCw,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.RotateRight,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = "90°")
            }

            TextButton(
                onClick = onRotate180,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.RotateRight,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = "180°")
            }

            TextButton(
                onClick = onExtract,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = "Extract")
            }

            TextButton(
                onClick = onDelete,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Delete",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun ReviewSummaryBar(
    summary: PageOrganizerReviewSummary,
    onSaveCopy: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 3.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val countText = if (summary.originalPageCount != summary.newPageCount) {
                        "${summary.originalPageCount} → ${summary.newPageCount} pages"
                    } else {
                        if (summary.newPageCount == 1) "1 page" else "${summary.newPageCount} pages"
                    }
                    Text(
                        text = countText,
                        style = QuireMonoTextStyle,
                        color = MaterialTheme.colorScheme.onSurface,
                    )

                    val changeParts = buildList {
                        if (summary.deletedCount > 0) add("${summary.deletedCount} deleted")
                        if (summary.rotatedCount > 0) add("${summary.rotatedCount} rotated")
                        if (summary.isReordered) add("reordered")
                    }
                    Text(
                        text = if (changeParts.isEmpty()) {
                            "Tap pages to select, reorder, rotate, delete, or extract"
                        } else {
                            changeParts.joinToString(" · ")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Button(
                    onClick = onSaveCopy,
                    enabled = summary.newPageCount > 0,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Save,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = "Save a Copy")
                }
            }

            summary.bookmarkRemapNotice?.let { notice ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PendingExportDialog(
    pending: OrganizerPendingExport,
    onSaveClick: () -> Unit,
    onDiscardClick: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { /* Keep explicit Save / Discard choice */ },
        icon = {
            Icon(
                imageVector = if (pending.exportError != null) {
                    Icons.Outlined.Warning
                } else {
                    Icons.Outlined.Save
                },
                contentDescription = null,
            )
        },
        title = {
            Text(
                text = if (pending.exportError != null) {
                    "Couldn't finish saving"
                } else if (pending.isExtract) {
                    "Extracted PDF ready"
                } else {
                    "Organized PDF ready"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = pending.exportError?.toUserMessage()
                        ?: "Your new ${pending.output.pageCount}-page copy (${formatFileSize(pending.output.byteSize)}) is validated and kept locally until you save or discard it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (pending.warnings.isNotEmpty()) {
                    pending.warnings.forEach { warning ->
                        Text(
                            text = "• $warning",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSaveClick,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = if (pending.exportError != null) "Retry Save" else "Choose Location")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDiscardClick,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = "Discard")
            }
        },
    )
}

@Composable
private fun ExportSuccessDialog(
    success: OrganizerExportSuccess,
    onOpenPdf: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text(
                text = if (success.isExtract) "Extracted copy saved" else "Organized copy saved",
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "\"${success.fileName}\" (${success.pageCount} pages, ${formatFileSize(success.byteSize)}) was saved. Your original file is unchanged.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (success.bookmarkRemapped) {
                    Text(
                        text = "Bookmarks were remapped to match the new page order.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (success.warnings.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Notes:",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    success.warnings.forEach { warning ->
                        Text(
                            text = "• $warning",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onOpenPdf,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = "Open PDF")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = "Done")
            }
        },
    )
}
