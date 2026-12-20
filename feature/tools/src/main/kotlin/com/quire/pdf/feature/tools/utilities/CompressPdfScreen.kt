package com.quire.pdf.feature.tools.utilities

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.CompressionOutcome
import com.quire.pdf.core.model.CompressionPreset
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.ui.components.ConfirmDiscardOrSaveSheet
import com.quire.pdf.core.ui.components.OperationProgressDialog
import com.quire.pdf.core.ui.components.PdfPasswordDialog
import com.quire.pdf.core.ui.components.QuireEmptyState
import com.quire.pdf.core.ui.components.QuireScaffold
import com.quire.pdf.core.ui.components.RecoverableErrorPanel
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.formatFileSize
import com.quire.pdf.core.ui.util.toUserMessage

@Composable
fun CompressPdfRouteEntry(
    initialUriString: String?,
    mutationEngine: PdfMutationEngine,
    stagingStore: StagingAndPendingStore,
    safUriHelper: SafUriHelper,
    dispatchers: QuireDispatchers,
    onNavigateBack: () -> Unit,
    onOpenDocument: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val factory = remember(mutationEngine, stagingStore, safUriHelper, dispatchers, initialUriString) {
        CompressPdfViewModel.factory(
            mutationEngine = mutationEngine,
            stagingStore = stagingStore,
            safUriHelper = safUriHelper,
            dispatchers = dispatchers,
            initialUriString = initialUriString,
        )
    }
    val viewModel: CompressPdfViewModel = viewModel(
        key = "compress_pdf_${initialUriString.orEmpty()}",
        factory = factory,
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.selectSource(uri.toString())
        }
    }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportPendingToUri(uri.toString())
        }
    }

    CompressPdfScreen(
        state = state,
        onNavigateBack = onNavigateBack,
        onPickPdf = { openDocumentLauncher.launch(arrayOf("application/pdf")) },
        onSelectPreset = viewModel::selectPreset,
        onCompress = { viewModel.compress() },
        onSubmitPassword = viewModel::compress,
        onDismissPassword = viewModel::dismissPasswordPrompt,
        onCancelOperation = viewModel::cancelActiveOperation,
        onSaveCopy = {
            val suggested = state.pendingOutput?.suggestedFileName ?: "Compressed.pdf"
            saveDocumentLauncher.launch(suggested)
        },
        onDiscardPending = viewModel::discardPendingOutput,
        onDismissError = viewModel::clearError,
        onOpenDocument = onOpenDocument,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CompressPdfScreen(
    state: CompressPdfUiState,
    onNavigateBack: () -> Unit,
    onPickPdf: () -> Unit,
    onSelectPreset: (CompressionPreset) -> Unit,
    onCompress: () -> Unit,
    onSubmitPassword: (PdfPassword) -> Unit,
    onDismissPassword: () -> Unit,
    onCancelOperation: () -> Unit,
    onSaveCopy: () -> Unit,
    onDiscardPending: () -> Unit,
    onDismissError: () -> Unit,
    onOpenDocument: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showDiscardSheet by remember { mutableStateOf(false) }

    val handleBackNavigation = {
        if (state.hasUnsavedPendingOutput) {
            showDiscardSheet = true
        } else {
            onNavigateBack()
        }
    }

    BackHandler(enabled = state.hasUnsavedPendingOutput) {
        showDiscardSheet = true
    }

    LaunchedEffect(state.error) {
        if (state.error == PdfError.Cancelled) {
            snackbarHostState.showSnackbar("Compression cancelled.")
            onDismissError()
        }
    }

    QuireScaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = "Compress PDF") },
                navigationIcon = {
                    IconButton(onClick = handleBackNavigation) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Navigate back",
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        if (!state.hasSource) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                QuireEmptyState(
                    icon = Icons.Outlined.Compress,
                    title = "Shrink PDF size offline",
                    description = "Downsamples embedded images on-device while keeping selectable text and vector lines crisp. Your original file is never modified.",
                    primaryActionLabel = "Select PDF",
                    onPrimaryAction = onPickPdf,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    modifier = Modifier.widthIn(max = 600.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    SourcePdfSummaryCard(
                        displayName = state.sourceDisplayName ?: "Selected PDF",
                        byteSize = state.originalSizeBytes,
                        isLoading = state.isLoadingSource,
                        enabled = !state.isBusy,
                        onChangePdf = onPickPdf,
                    )

                    HonestCompressionScopeNote()

                    if (state.exportedBytes != null) {
                        ExportedSuccessCard(
                            title = "Compressed copy saved",
                            subtitle = "Saved ${formatFileSize(state.exportedBytes)}. Original PDF remains untouched.",
                            exportedUriString = state.exportedUriString,
                            onOpenDocument = onOpenDocument,
                            onChooseAnother = onPickPdf,
                        )
                    }

                    state.outcome?.let { outcome ->
                        CompressionOutcomeCard(
                            outcome = outcome,
                            warnings = state.warnings,
                            selectedPreset = state.selectedPreset,
                            enabled = !state.isBusy,
                            onSaveCopy = onSaveCopy,
                            onDiscard = onDiscardPending,
                            onTrySmallerPreset = {
                                onSelectPreset(CompressionPreset.SMALLER_FILE)
                                onCompress()
                            },
                        )
                    }

                    val activeError = state.error
                    if (activeError != null && activeError != PdfError.Cancelled) {
                        if (state.hasUnsavedPendingOutput) {
                            RecoverableErrorPanel(
                                error = activeError,
                                title = "Could not finish saving copy",
                                primaryActionLabel = "Retry Save",
                                onPrimaryAction = onSaveCopy,
                                secondaryActionLabel = "Discard",
                                onSecondaryAction = onDiscardPending,
                            )
                        } else {
                            RecoverableErrorPanel(
                                error = activeError,
                                primaryActionLabel = "Try again",
                                onPrimaryAction = {
                                    onDismissError()
                                    onCompress()
                                },
                                secondaryActionLabel = "Dismiss",
                                onSecondaryAction = onDismissError,
                            )
                        }
                    }

                    Text(
                        text = "Compression preset",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )

                    Column(
                        modifier = Modifier.selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CompressionPreset.entries.forEach { preset ->
                            CompressionPresetCard(
                                preset = preset,
                                selected = state.selectedPreset == preset,
                                enabled = !state.isBusy,
                                onSelect = { onSelectPreset(preset) },
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Button(
                        onClick = onCompress,
                        enabled = !state.isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Compress,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (state.outcome != null) "Compress Again" else "Compress PDF",
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }

    val progress = state.operationProgress
    if (progress != null) {
        OperationProgressDialog(
            progress = progress,
            title = state.activeOperationTitle ?: "Compressing PDF",
            onCancel = onCancelOperation,
        )
    }

    if (state.requiresPasswordPrompt) {
        PdfPasswordDialog(
            onSubmit = onSubmitPassword,
            onDismiss = onDismissPassword,
            documentName = state.sourceDisplayName,
            errorMessage = state.passwordPromptError?.toUserMessage(),
            confirmLabel = "Compress",
        )
    }

    if (showDiscardSheet) {
        ConfirmDiscardOrSaveSheet(
            title = "Unsaved compressed copy",
            message = "Your compressed PDF is ready locally. Save it as a new copy, or discard it. Your original file will stay untouched.",
            onSaveCopy = {
                showDiscardSheet = false
                onSaveCopy()
            },
            onDiscard = {
                showDiscardSheet = false
                onDiscardPending()
                onNavigateBack()
            },
            onKeepEditing = { showDiscardSheet = false },
        )
    }
}

@Composable
private fun SourcePdfSummaryCard(
    displayName: String,
    byteSize: Long?,
    isLoading: Boolean,
    enabled: Boolean,
    onChangePdf: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.PictureAsPdf,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sizeText = if (byteSize != null && byteSize > 0L) {
                        "Original size: ${formatFileSize(byteSize)}"
                    } else if (isLoading) {
                        "Reading file details..."
                    } else {
                        "Original size unavailable"
                    }
                    Text(
                        text = sizeText,
                        style = QuireMonoTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = onChangePdf,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = "Change")
                }
            }
            if (isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun HonestCompressionScopeNote() {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "Image-only offline optimization: embedded photos are downsampled and re-encoded while selectable text and vector graphics remain sharp. Text-only PDFs may already be as small as possible.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun CompressionPresetCard(
    preset: CompressionPreset,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    val (title, subtitle) = when (preset) {
        CompressionPreset.HIGH_QUALITY ->
            "High Quality" to "200 DPI • 85% JPEG quality. Best for detailed scans while preserving selectable text."
        CompressionPreset.BALANCED ->
            "Balanced" to "150 DPI • 70% JPEG quality. Recommended everyday size reduction; text stays selectable."
        CompressionPreset.SMALLER_FILE ->
            "Smaller File" to "100 DPI • 50% JPEG quality. Strongest image compression for sharing; text stays selectable."
    }

    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onSelect,
            ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLowest
            },
        ),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RadioButton(
                selected = selected,
                onClick = null,
                enabled = enabled,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${preset.targetDpi} DPI",
                        style = QuireMonoTextStyle,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompressionOutcomeCard(
    outcome: CompressionOutcome,
    warnings: List<String>,
    selectedPreset: CompressionPreset,
    enabled: Boolean,
    onSaveCopy: () -> Unit,
    onDiscard: () -> Unit,
    onTrySmallerPreset: () -> Unit,
) {
    val pending = outcome.pendingOutput
    if (outcome.wasReduced && pending != null) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Ready to save compressed copy",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                Text(
                    text = "${formatFileSize(outcome.originalBytes)} \u2192 ${formatFileSize(pending.byteSize)} \u2022 Saved ${outcome.savedPercent}%",
                    style = QuireMonoTextStyle,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Text(
                    text = "Staged locally (${pending.pageCount} ${if (pending.pageCount == 1) "page" else "pages"}). Saving streams this copy directly with zero re-compression.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                warnings.forEach { warning ->
                    WarningInlineRow(text = warning)
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onSaveCopy,
                        enabled = enabled,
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

                    OutlinedButton(
                        onClick = onDiscard,
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = "Discard")
                    }
                }
            }
        }
    } else {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Already compact \u2014 no size reduction",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                Text(
                    text = "This PDF (${formatFileSize(outcome.originalBytes)}) is already well-optimized or contains mostly vector text rather than large images. Quire discarded the larger output instead of saving a bigger file.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (selectedPreset != CompressionPreset.SMALLER_FILE) {
                    OutlinedButton(
                        onClick = onTrySmallerPreset,
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(text = "Try Smaller File (100 DPI)")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExportedSuccessCard(
    title: String,
    subtitle: String,
    exportedUriString: String?,
    onOpenDocument: ((String) -> Unit)?,
    onChooseAnother: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onOpenDocument != null && !exportedUriString.isNullOrBlank()) {
                    Button(
                        onClick = { onOpenDocument(exportedUriString) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "Open Saved Copy")
                    }
                }
                OutlinedButton(
                    onClick = onChooseAnother,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = "Choose Another PDF")
                }
            }
        }
    }
}

@Composable
internal fun WarningInlineRow(text: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
