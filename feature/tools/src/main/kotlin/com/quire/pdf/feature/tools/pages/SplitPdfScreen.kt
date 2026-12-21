package com.quire.pdf.feature.tools.pages

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.pdfengine.PageRangeParser
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.ui.components.OperationProgressDialog
import com.quire.pdf.core.ui.components.PdfPasswordDialog
import com.quire.pdf.core.ui.components.QuireEmptyState
import com.quire.pdf.core.ui.components.QuireScaffold
import com.quire.pdf.core.ui.components.RecoverableErrorPanel
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.formatFileSize
import com.quire.pdf.core.ui.util.toUserMessage

/**
 * Navigation entry point for the Split PDF tool (`QuireRoute.SplitPdf`).
 */
@Composable
fun SplitPdfRouteEntry(
    initialUriString: String?,
    sourceResolver: PdfSourceResolver,
    readEngine: PdfReadEngine,
    mutationEngine: PdfMutationEngine,
    pageRangeParser: PageRangeParser,
    stagingStore: StagingAndPendingStore,
    safUriHelper: SafUriHelper,
    dispatchers: QuireDispatchers,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val appContext = LocalContext.current.applicationContext
    val factory = remember(initialUriString) {
        SplitPdfViewModel.provideFactory(
            initialUriString = initialUriString,
            sourceResolver = sourceResolver,
            readEngine = readEngine,
            mutationEngine = mutationEngine,
            pageRangeParser = pageRangeParser,
            stagingStore = stagingStore,
            safUriHelper = safUriHelper,
            treeDocumentCreator = DocumentsContractTreeCreator(appContext),
            dispatchers = dispatchers,
        )
    }
    val viewModel: SplitPdfViewModel = viewModel(
        key = "split_pdf_${initialUriString ?: "picker"}",
        factory = factory,
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var lastAutoLaunchedBatchId by remember { mutableStateOf<String?>(null) }
    var awaitingFolderPicker by remember { mutableStateOf(false) }

    val openPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.selectSourceDocument(uri)
        }
    }

    val openFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        awaitingFolderPicker = false
        if (treeUri != null) {
            viewModel.exportPendingToFolder(treeUri)
        }
    }

    val batch = uiState.exportBatch
    LaunchedEffect(batch?.batchId) {
        val activeBatch = batch ?: return@LaunchedEffect
        if (!activeBatch.hasAttemptedExport &&
            activeBatch.remainingPending.isNotEmpty() &&
            lastAutoLaunchedBatchId != activeBatch.batchId
        ) {
            lastAutoLaunchedBatchId = activeBatch.batchId
            awaitingFolderPicker = true
            openFolderLauncher.launch(null)
        }
    }

    SplitPdfScreen(
        uiState = uiState,
        onNavigateBack = onNavigateBack,
        onPickSourcePdf = { openPdfLauncher.launch(arrayOf("application/pdf")) },
        onRetryLoad = viewModel::retryLoadSource,
        onSubmitPassword = viewModel::submitPassword,
        onDismissPassword = viewModel::dismissPasswordPrompt,
        onSelectMode = viewModel::selectMode,
        onRangeExpressionChange = viewModel::updateCustomRangeExpression,
        onIncrementEveryN = viewModel::incrementEveryNPages,
        onDecrementEveryN = viewModel::decrementEveryNPages,
        onStartSplit = viewModel::startSplit,
        onCancelOperation = viewModel::cancelActiveOperation,
        onChooseExportFolder = {
            awaitingFolderPicker = true
            openFolderLauncher.launch(null)
        },
        onDiscardRemaining = viewModel::discardRemainingPendingExports,
        onDismissBatchSummary = viewModel::dismissExportBatchSummary,
        showBatchDialog = batch != null && uiState.activeProgress == null && !awaitingFolderPicker,
        onConsumeSnackbar = viewModel::consumeSnackbar,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SplitPdfScreen(
    uiState: SplitPdfUiState,
    onNavigateBack: () -> Unit,
    onPickSourcePdf: () -> Unit,
    onRetryLoad: () -> Unit,
    onSubmitPassword: (PdfPassword) -> Unit,
    onDismissPassword: () -> Unit,
    onSelectMode: (SplitMode) -> Unit,
    onRangeExpressionChange: (String) -> Unit,
    onIncrementEveryN: () -> Unit,
    onDecrementEveryN: () -> Unit,
    onStartSplit: () -> Unit,
    onCancelOperation: () -> Unit,
    onChooseExportFolder: () -> Unit,
    onDiscardRemaining: () -> Unit,
    onDismissBatchSummary: () -> Unit,
    showBatchDialog: Boolean,
    onConsumeSnackbar: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.snackbarMessage?.id) {
        val message = uiState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message.text)
        onConsumeSnackbar(message.id)
    }

    QuireScaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = "Split PDF") },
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
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (uiState.hasLoadedSource) {
                SplitBottomBar(
                    partCount = uiState.previewParts.size,
                    canSplit = uiState.canSplit,
                    onStartSplit = onStartSplit,
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                uiState.sourceUriString == null -> {
                    QuireEmptyState(
                        icon = Icons.AutoMirrored.Outlined.CallSplit,
                        title = "Split a PDF into parts",
                        description = "Choose a PDF to split by custom page ranges or every N pages. Output files are exported as new copies into a folder you pick.",
                        primaryActionLabel = "Choose PDF",
                        onPrimaryAction = onPickSourcePdf,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                uiState.isLoadingSource -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = "Inspecting PDF...",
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
                        secondaryActionLabel = "Choose another PDF",
                        onSecondaryAction = onPickSourcePdf,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        SourceDocumentCard(
                            displayName = uiState.sourceDisplayName,
                            fileSizeBytes = uiState.sourceFileSizeBytes,
                            totalPages = uiState.totalPages,
                            onChangeClick = onPickSourcePdf,
                        )

                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            SegmentedButton(
                                selected = uiState.mode == SplitMode.CUSTOM_RANGES,
                                onClick = { onSelectMode(SplitMode.CUSTOM_RANGES) },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            ) {
                                Text(text = "Custom Ranges")
                            }
                            SegmentedButton(
                                selected = uiState.mode == SplitMode.SPLIT_EVERY_N,
                                onClick = { onSelectMode(SplitMode.SPLIT_EVERY_N) },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            ) {
                                Text(text = "Every N Pages")
                            }
                        }

                        when (uiState.mode) {
                            SplitMode.CUSTOM_RANGES -> {
                                CustomRangesSection(
                                    expression = uiState.customRangeExpression,
                                    totalPages = uiState.totalPages,
                                    validationError = uiState.rangeValidationError,
                                    onExpressionChange = onRangeExpressionChange,
                                )
                            }

                            SplitMode.SPLIT_EVERY_N -> {
                                SplitEveryNSection(
                                    everyNPages = uiState.everyNPages,
                                    totalPages = uiState.totalPages,
                                    resultingFileCount = uiState.previewParts.size,
                                    onIncrement = onIncrementEveryN,
                                    onDecrement = onDecrementEveryN,
                                )
                            }
                        }

                        if (uiState.previewParts.isNotEmpty()) {
                            SplitPreviewSection(parts = uiState.previewParts)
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
            title = uiState.activeOperationTitle.ifBlank { "Splitting PDF" },
            onCancel = onCancelOperation,
        )
    }

    if (showBatchDialog) {
        uiState.exportBatch?.let { batch ->
            SplitBatchExportDialog(
                batch = batch,
                onChooseFolder = onChooseExportFolder,
                onDiscardRemaining = onDiscardRemaining,
                onDismissComplete = onDismissBatchSummary,
            )
        }
    }
}

@Composable
private fun SourceDocumentCard(
    displayName: String,
    fileSizeBytes: Long?,
    totalPages: Int,
    onChangeClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.PictureAsPdf,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = buildList {
                    add(if (totalPages == 1) "1 page" else "$totalPages pages")
                    fileSizeBytes?.let { add(formatFileSize(it)) }
                }.joinToString(" · ")
                Text(
                    text = meta,
                    style = QuireMonoTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = onChangeClick,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = "Change")
            }
        }
    }
}

@Composable
private fun CustomRangesSection(
    expression: String,
    totalPages: Int,
    validationError: String?,
    onExpressionChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = expression,
            onValueChange = onExpressionChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(text = "Page ranges") },
            placeholder = { Text(text = "e.g. 1-3, 5, 8-10") },
            textStyle = QuireMonoTextStyle,
            singleLine = true,
            isError = validationError != null,
            supportingText = {
                Text(
                    text = validationError
                        ?: "Enter pages between 1 and $totalPages. Separate parts with commas (or semicolons to group multiple ranges).",
                    color = if (validationError != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            },
        )
    }
}

@Composable
private fun SplitEveryNSection(
    everyNPages: Int,
    totalPages: Int,
    resultingFileCount: Int,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Pages per file",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = if (resultingFileCount == 1) {
                            "Creates 1 PDF file"
                        } else {
                            "Creates $resultingFileCount PDF files"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = onDecrement,
                        enabled = everyNPages > 1,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Remove,
                            contentDescription = "Decrease pages per file",
                        )
                    }
                    Text(
                        text = everyNPages.toString(),
                        style = QuireMonoTextStyle,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    IconButton(
                        onClick = onIncrement,
                        enabled = everyNPages < totalPages,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = "Increase pages per file",
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SplitPreviewSection(
    parts: List<SplitPartPreview>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "Split preview (${parts.size} ${if (parts.size == 1) "part" else "parts"})",
            style = MaterialTheme.typography.titleSmall,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            parts.take(MAX_PREVIEW_CHIPS).forEach { part ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = "Part ${part.partNumber}: ${part.rangeSummary}",
                        style = QuireMonoTextStyle,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
            if (parts.size > MAX_PREVIEW_CHIPS) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Text(
                        text = "+${parts.size - MAX_PREVIEW_CHIPS} more",
                        style = QuireMonoTextStyle,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Output files",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                parts.take(MAX_PREVIEW_FILENAMES).forEach { part ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = part.outputFileName,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = part.rangeSummary,
                            style = QuireMonoTextStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (parts.size > MAX_PREVIEW_FILENAMES) {
                    Text(
                        text = "… and ${parts.size - MAX_PREVIEW_FILENAMES} more files",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SplitBottomBar(
    partCount: Int,
    canSplit: Boolean,
    onStartSplit: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = when {
                    partCount <= 0 -> "Configure split options"
                    partCount == 1 -> "1 output PDF"
                    else -> "$partCount output PDFs"
                },
                style = QuireMonoTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
            )

            Button(
                onClick = onStartSplit,
                enabled = canSplit,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.CallSplit,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "Split PDF")
            }
        }
    }
}

@Composable
private fun SplitBatchExportDialog(
    batch: SplitExportBatchState,
    onChooseFolder: () -> Unit,
    onDiscardRemaining: () -> Unit,
    onDismissComplete: () -> Unit,
) {
    val isComplete = batch.isComplete
    val hasFailure = batch.hasPartialOrFullFailure

    AlertDialog(
        onDismissRequest = {
            if (isComplete) onDismissComplete()
        },
        icon = {
            Icon(
                imageVector = when {
                    isComplete -> Icons.Outlined.CheckCircle
                    hasFailure -> Icons.Outlined.Warning
                    else -> Icons.Outlined.FolderOpen
                },
                contentDescription = null,
                tint = when {
                    isComplete -> MaterialTheme.colorScheme.primary
                    hasFailure -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.primary
                },
            )
        },
        title = {
            Text(
                text = when {
                    isComplete -> "Split files saved"
                    hasFailure && batch.exportedFiles.isNotEmpty() -> "Partially saved"
                    hasFailure -> "Couldn't save split files"
                    else -> "Choose destination folder"
                },
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    isComplete -> {
                        Text(
                            text = "Exported ${batch.exportedFiles.size} PDF file(s) to the selected folder. Your original PDF is unchanged.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    hasFailure -> {
                        val summary = if (batch.exportedFiles.isNotEmpty()) {
                            "Saved ${batch.exportedFiles.size} file(s), but ${batch.remainingPending.size} file(s) could not be exported. The unexported files are safely kept locally so you can retry."
                        } else {
                            "Could not export ${batch.remainingPending.size} file(s) to that folder. They are safely kept locally so you can retry with another folder."
                        }
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    else -> {
                        Text(
                            text = "${batch.remainingPending.size} split PDF file(s) are validated and ready. Choose a folder to save them.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (batch.exportedFiles.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        text = "Saved (${batch.exportedFiles.size}):",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    batch.exportedFiles.forEach { file ->
                        Text(
                            text = "✓ ${file.fileName} (${formatFileSize(file.byteSize)})",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                if (batch.failedExports.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        text = "Not saved (${batch.failedExports.size}):",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    batch.failedExports.forEach { failure ->
                        Text(
                            text = "✗ ${failure.pending.suggestedFileName}: ${failure.error.toUserMessage()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                if (batch.warnings.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        text = "Notes:",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    batch.warnings.forEach { warning ->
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
            if (isComplete) {
                Button(
                    onClick = onDismissComplete,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = "Done")
                }
            } else {
                Button(
                    onClick = onChooseFolder,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = if (hasFailure) "Retry Failed Files" else "Choose Folder")
                }
            }
        },
        dismissButton = {
            if (!isComplete) {
                TextButton(
                    onClick = onDiscardRemaining,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = "Discard Remaining")
                }
            }
        },
    )
}

private const val MAX_PREVIEW_CHIPS: Int = 12
private const val MAX_PREVIEW_FILENAMES: Int = 8
