package com.quire.pdf.feature.tools.pages

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.ui.components.OperationProgressDialog
import com.quire.pdf.core.ui.components.PdfPasswordDialog
import com.quire.pdf.core.ui.components.QuireEmptyState
import com.quire.pdf.core.ui.components.QuireScaffold
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.formatFileSize
import com.quire.pdf.core.ui.util.toUserMessage

/**
 * Navigation entry point for the Merge PDFs tool (`QuireRoute.MergePdfs`).
 */
@Composable
fun MergePdfsRouteEntry(
    sourceResolver: PdfSourceResolver,
    readEngine: PdfReadEngine,
    mutationEngine: PdfMutationEngine,
    stagingStore: StagingAndPendingStore,
    safUriHelper: SafUriHelper,
    dispatchers: QuireDispatchers,
    onNavigateBack: () -> Unit,
    onOpenPdf: (uriString: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val factory = remember {
        MergePdfsViewModel.provideFactory(
            sourceResolver = sourceResolver,
            readEngine = readEngine,
            mutationEngine = mutationEngine,
            stagingStore = stagingStore,
            safUriHelper = safUriHelper,
            dispatchers = dispatchers,
        )
    }
    val viewModel: MergePdfsViewModel = viewModel(factory = factory)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var lastAutoLaunchedPendingId by remember { mutableStateOf<String?>(null) }
    var awaitingPickerForPendingId by remember { mutableStateOf<String?>(null) }

    val openMultipleDocumentsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addDocuments(uris)
        }
    }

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
            createDocumentLauncher.launch(pending.output.suggestedFileName)
        }
    }

    MergePdfsScreen(
        uiState = uiState,
        onNavigateBack = onNavigateBack,
        onPickDocuments = {
            openMultipleDocumentsLauncher.launch(arrayOf("application/pdf"))
        },
        onMoveEarlier = viewModel::moveItemEarlier,
        onMoveLater = viewModel::moveItemLater,
        onRemoveItem = viewModel::removeItem,
        onRequestUnlock = viewModel::requestUnlockForItem,
        onSubmitPassword = viewModel::submitItemPassword,
        onDismissPassword = viewModel::dismissPasswordPrompt,
        onStartMerge = viewModel::startMerge,
        onCancelOperation = viewModel::cancelActiveOperation,
        onLaunchPendingSavePicker = { suggestedName ->
            awaitingPickerForPendingId = uiState.pendingExport?.output?.id
            createDocumentLauncher.launch(suggestedName)
        },
        onDiscardPendingExport = viewModel::discardPendingExport,
        showPendingActionDialog = pendingExport != null &&
            uiState.activeProgress == null &&
            awaitingPickerForPendingId != pendingExport.output.id,
        onOpenExportedPdf = { uriStr ->
            viewModel.dismissExportSuccess()
            onOpenPdf(uriStr)
        },
        onDismissExportSuccess = viewModel::dismissExportSuccess,
        onConsumeSnackbar = viewModel::consumeSnackbar,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MergePdfsScreen(
    uiState: MergePdfsUiState,
    onNavigateBack: () -> Unit,
    onPickDocuments: () -> Unit,
    onMoveEarlier: (String) -> Unit,
    onMoveLater: (String) -> Unit,
    onRemoveItem: (String) -> Unit,
    onRequestUnlock: (String) -> Unit,
    onSubmitPassword: (PdfPassword) -> Unit,
    onDismissPassword: () -> Unit,
    onStartMerge: () -> Unit,
    onCancelOperation: () -> Unit,
    onLaunchPendingSavePicker: (String) -> Unit,
    onDiscardPendingExport: () -> Unit,
    showPendingActionDialog: Boolean,
    onOpenExportedPdf: (String) -> Unit,
    onDismissExportSuccess: () -> Unit,
    onConsumeSnackbar: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(uiState.snackbarMessage?.id) {
        val message = uiState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message.text)
        onConsumeSnackbar(message.id)
    }

    QuireScaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = "Merge PDFs") },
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
                    TextButton(
                        onClick = onPickDocuments,
                        enabled = !uiState.isBusy,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "Add PDFs")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (uiState.items.isNotEmpty()) {
                MergeBottomBar(
                    uiState = uiState,
                    onStartMerge = onStartMerge,
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (uiState.items.isEmpty()) {
                QuireEmptyState(
                    icon = Icons.Outlined.PictureAsPdf,
                    title = "Combine PDFs offline",
                    description = "Select two or more PDF files to combine into a single new copy. Your original files are never modified.",
                    primaryActionLabel = "Select PDFs",
                    onPrimaryAction = onPickDocuments,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!uiState.hasMinimumFiles) {
                        item(key = "min_files_hint") {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Add at least one more PDF file (minimum 2 files required to merge).",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                )
                            }
                        }
                    }

                    itemsIndexed(
                        items = uiState.items,
                        key = { _, item -> item.id },
                    ) { index, item ->
                        MergeQueueItemCard(
                            index = index,
                            totalCount = uiState.items.size,
                            item = item,
                            enabled = !uiState.isBusy,
                            onMoveEarlier = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onMoveEarlier(item.id)
                            },
                            onMoveLater = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onMoveLater(item.id)
                            },
                            onRemove = { onRemoveItem(item.id) },
                            onUnlock = { onRequestUnlock(item.id) },
                        )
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
            title = uiState.activeOperationTitle.ifBlank { "Merging PDFs" },
            onCancel = onCancelOperation,
        )
    }

    if (showPendingActionDialog) {
        uiState.pendingExport?.let { pending ->
            MergePendingExportDialog(
                pending = pending,
                onSaveClick = { onLaunchPendingSavePicker(pending.output.suggestedFileName) },
                onDiscardClick = onDiscardPendingExport,
            )
        }
    }

    uiState.exportSuccess?.let { success ->
        MergeExportSuccessDialog(
            success = success,
            onOpenPdf = { onOpenExportedPdf(success.destinationUriString) },
            onDismiss = onDismissExportSuccess,
        )
    }
}

@Composable
private fun MergeQueueItemCard(
    index: Int,
    totalCount: Int,
    item: MergeQueueItem,
    enabled: Boolean,
    onMoveEarlier: () -> Unit,
    onMoveLater: () -> Unit,
    onRemove: () -> Unit,
    onUnlock: () -> Unit,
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
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "${index + 1}",
                        style = QuireMonoTextStyle,
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    item.fileSizeBytes?.let { size ->
                        Text(
                            text = formatFileSize(size),
                            style = QuireMonoTextStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    when (val status = item.status) {
                        MergeItemStatus.Inspecting -> {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 2.dp,
                                )
                                Text(
                                    text = "Checking...",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        is MergeItemStatus.Ready -> {
                            val pageLabel = if (status.pageCount == 1) "1 page" else "${status.pageCount} pages"
                            StatusPill(
                                label = if (item.isUnlocked) "$pageLabel · Unlocked" else pageLabel,
                                isWarning = false,
                                isError = false,
                                leadingIcon = if (item.isUnlocked) Icons.Outlined.LockOpen else null,
                            )
                        }

                        MergeItemStatus.PasswordRequired -> {
                            StatusPill(
                                label = "Password required",
                                isWarning = true,
                                isError = false,
                                leadingIcon = Icons.Outlined.Lock,
                            )
                        }

                        is MergeItemStatus.Error -> {
                            StatusPill(
                                label = "Unreadable",
                                isWarning = false,
                                isError = true,
                                leadingIcon = Icons.Outlined.Warning,
                            )
                        }
                    }
                }

                if (item.status is MergeItemStatus.PasswordRequired) {
                    TextButton(
                        onClick = onUnlock,
                        enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.LockOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "Enter password")
                    }
                } else if (item.status is MergeItemStatus.Error) {
                    Text(
                        text = item.status.error.toUserMessage(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row {
                    IconButton(
                        onClick = onMoveEarlier,
                        enabled = enabled && index > 0,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ArrowUpward,
                            contentDescription = "Move ${item.displayName} earlier",
                        )
                    }
                    IconButton(
                        onClick = onMoveLater,
                        enabled = enabled && index < totalCount - 1,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ArrowDownward,
                            contentDescription = "Move ${item.displayName} later",
                        )
                    }
                    IconButton(
                        onClick = onRemove,
                        enabled = enabled,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Remove ${item.displayName}",
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    isWarning: Boolean,
    isError: Boolean,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val containerColor = when {
        isError -> MaterialTheme.colorScheme.errorContainer
        isWarning -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = when {
        isError -> MaterialTheme.colorScheme.onErrorContainer
        isWarning -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MergeBottomBar(
    uiState: MergePdfsUiState,
    onStartMerge: () -> Unit,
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
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "${uiState.items.size} PDFs selected",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val summaryParts = buildList {
                    if (uiState.totalKnownPages > 0) add("${uiState.totalKnownPages} pages")
                    if (uiState.totalKnownBytes > 0L) add(formatFileSize(uiState.totalKnownBytes))
                }
                if (summaryParts.isNotEmpty()) {
                    Text(
                        text = summaryParts.joinToString(" · "),
                        style = QuireMonoTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Button(
                onClick = onStartMerge,
                enabled = uiState.canMerge,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Save,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "Merge & Save")
            }
        }
    }
}

@Composable
private fun MergePendingExportDialog(
    pending: MergePendingExport,
    onSaveClick: () -> Unit,
    onDiscardClick: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { /* Explicit Save / Discard */ },
        icon = {
            Icon(
                imageVector = if (pending.exportError != null) Icons.Outlined.Warning else Icons.Outlined.Save,
                contentDescription = null,
            )
        },
        title = {
            Text(
                text = if (pending.exportError != null) {
                    "Couldn't finish saving"
                } else {
                    "Merged PDF ready"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = pending.exportError?.toUserMessage()
                        ?: "Your merged ${pending.output.pageCount}-page PDF (${formatFileSize(pending.output.byteSize)}) is validated and kept locally until you save or discard it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (pending.warnings.isNotEmpty()) {
                    Text(
                        text = "Fidelity notes:",
                        style = MaterialTheme.typography.labelMedium,
                    )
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
private fun MergeExportSuccessDialog(
    success: MergeExportSuccess,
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
        title = { Text(text = "Merged copy saved") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "\"${success.fileName}\" (${success.pageCount} pages, ${formatFileSize(success.byteSize)}) was saved. Your original files are untouched.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (success.warnings.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Fidelity notes:",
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
