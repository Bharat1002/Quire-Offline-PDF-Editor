package com.quire.pdf.feature.tools.creation

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.PageMargin
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfPageSize
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.ui.components.ConfirmDiscardOrSaveSheet
import com.quire.pdf.core.ui.components.OperationProgressDialog
import com.quire.pdf.core.ui.components.QuireEmptyState
import com.quire.pdf.core.ui.components.QuireScaffold
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle

private val SUPPORTED_TEXT_PAGE_SIZES = listOf(PdfPageSize.A4, PdfPageSize.LETTER)
private val SUPPORTED_TEXT_MARGINS = listOf(PageMargin.SMALL, PageMargin.NORMAL)

/**
 * Navigation entry point for **Notes / Text to PDF** wired in `:app`'s `QuireNavHost`.
 * Uses manual constructor injection via [TextToPdfViewModelFactory] (zero Hilt).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextToPdfRouteEntry(
    mutationEngine: PdfMutationEngine,
    stagingStore: StagingAndPendingStore,
    dispatchers: QuireDispatchers,
    onNavigateBack: () -> Unit,
    onOpenDocument: (uriString: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val factory = remember(mutationEngine, stagingStore, dispatchers) {
        TextToPdfViewModelFactory(
            mutationEngine = mutationEngine,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
        )
    }
    val viewModel: TextToPdfViewModel = viewModel(factory = factory)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { destinationUri ->
        if (destinationUri != null) {
            viewModel.exportPendingToUri(destinationUri)
        }
    }

    var showDiscardSheet by remember { mutableStateOf(false) }

    val handleBackNavigation: () -> Unit = {
        if (uiState.hasUnsavedPendingOutput) {
            showDiscardSheet = true
        } else {
            onNavigateBack()
        }
    }

    BackHandler(enabled = uiState.hasUnsavedPendingOutput) {
        showDiscardSheet = true
    }

    TextToPdfScreen(
        uiState = uiState,
        onNavigateBack = handleBackNavigation,
        onTitleChange = viewModel::updateTitle,
        onBodyTextChange = viewModel::updateBodyText,
        onApplyFormat = viewModel::applyFormat,
        onSelectTab = viewModel::selectTab,
        onSelectPageSize = viewModel::setPageSize,
        onSelectMargin = viewModel::setMargin,
        onGeneratePdf = viewModel::generatePdf,
        onCancelOperation = viewModel::cancelOperation,
        onSaveCopy = {
            val fileName = uiState.pendingOutput?.suggestedFileName ?: uiState.suggestedFileName
            createDocumentLauncher.launch(fileName)
        },
        onOpenInQuire = onOpenDocument,
        onShareSaved = { savedUri ->
            shareSavedPdfUri(context, savedUri, chooserTitle = "Share PDF")
        },
        onDiscardPending = viewModel::discardPendingOutput,
        onReturnToEditing = viewModel::returnToEditing,
        onDismissError = viewModel::dismissError,
        modifier = modifier,
    )

    if (showDiscardSheet) {
        ConfirmDiscardOrSaveSheet(
            title = "Unsaved PDF copy",
            message = "Your generated note PDF has not been saved yet. Save a copy to keep it, or discard it.",
            onSaveCopy = {
                showDiscardSheet = false
                val fileName = uiState.pendingOutput?.suggestedFileName ?: uiState.suggestedFileName
                createDocumentLauncher.launch(fileName)
            },
            onDiscard = {
                showDiscardSheet = false
                viewModel.discardPendingOutput()
                onNavigateBack()
            },
            onKeepEditing = { showDiscardSheet = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TextToPdfScreen(
    uiState: TextToPdfUiState,
    onNavigateBack: () -> Unit,
    onTitleChange: (String) -> Unit,
    onBodyTextChange: (String) -> Unit,
    onApplyFormat: (TextFormatAction, Int, Int) -> TextFormatResult,
    onSelectTab: (TextEditorTab) -> Unit,
    onSelectPageSize: (PdfPageSize) -> Unit,
    onSelectMargin: (PageMargin) -> Unit,
    onGeneratePdf: () -> Unit,
    onCancelOperation: () -> Unit,
    onSaveCopy: () -> Unit,
    onOpenInQuire: (String) -> Unit,
    onShareSaved: (String) -> Unit,
    onDiscardPending: () -> Unit,
    onReturnToEditing: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var bodyFieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = uiState.bodyText,
                selection = TextRange(uiState.bodyText.length),
            ),
        )
    }

    // Keep local selection state aligned when ViewModel updates bodyText externally
    if (bodyFieldValue.text != uiState.bodyText) {
        val clampedStart = bodyFieldValue.selection.start.coerceIn(0, uiState.bodyText.length)
        val clampedEnd = bodyFieldValue.selection.end.coerceIn(0, uiState.bodyText.length)
        bodyFieldValue = bodyFieldValue.copy(
            text = uiState.bodyText,
            selection = TextRange(clampedStart, clampedEnd),
        )
    }

    val handleFormatClick: (TextFormatAction) -> Unit = { action ->
        val result = onApplyFormat(
            action,
            bodyFieldValue.selection.start,
            bodyFieldValue.selection.end,
        )
        bodyFieldValue = TextFieldValue(
            text = result.text,
            selection = TextRange(result.selectionStart, result.selectionEnd),
        )
    }

    QuireScaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Notes to PDF",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Navigate back",
                        )
                    }
                },
                actions = {
                    if (uiState.pendingOutput == null) {
                        TextButton(
                            onClick = onGeneratePdf,
                            enabled = uiState.canGenerate,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PictureAsPdf,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = "Create PDF")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (uiState.pendingOutput == null) {
                when (uiState.activeTab) {
                    TextEditorTab.WRITE -> {
                        FormattingToolbar(
                            onAction = handleFormatClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .imePadding(),
                        )
                    }

                    TextEditorTab.PREVIEW -> {
                        Surface(
                            tonalElevation = 2.dp,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                Button(
                                    onClick = onGeneratePdf,
                                    enabled = uiState.canGenerate,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.PictureAsPdf,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(text = "Create PDF")
                                }
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        val pendingOutput = uiState.pendingOutput
        if (pendingOutput != null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState()),
            ) {
                CreationResultCard(
                    pendingOutput = pendingOutput,
                    savedUriString = uiState.savedUriString,
                    exportError = uiState.exportError,
                    onSaveCopy = onSaveCopy,
                    onOpenInQuire = onOpenInQuire,
                    onShareSaved = onShareSaved,
                    onDiscard = onDiscardPending,
                    onCreateAnother = onReturnToEditing,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                PrimaryTabRow(selectedTabIndex = uiState.activeTab.ordinal) {
                    Tab(
                        selected = uiState.activeTab == TextEditorTab.WRITE,
                        onClick = { onSelectTab(TextEditorTab.WRITE) },
                        text = { Text(text = "Write") },
                    )
                    Tab(
                        selected = uiState.activeTab == TextEditorTab.PREVIEW,
                        onClick = { onSelectTab(TextEditorTab.PREVIEW) },
                        text = { Text(text = "Preview") },
                    )
                }

                // Compact page size & margin strip
                PageLayoutOptionsStrip(
                    pageSize = uiState.pageSize,
                    margin = uiState.margin,
                    onSelectPageSize = onSelectPageSize,
                    onSelectMargin = onSelectMargin,
                )

                val activeError = uiState.error
                if (activeError != null) {
                    InlineErrorBanner(
                        error = activeError,
                        onDismiss = onDismissError,
                        onRetry = if (activeError != PdfError.Cancelled && uiState.hasContent) {
                            onGeneratePdf
                        } else {
                            null
                        },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }

                when (uiState.activeTab) {
                    TextEditorTab.WRITE -> {
                        WriteEditorPane(
                            title = uiState.title,
                            bodyValue = bodyFieldValue,
                            onTitleChange = onTitleChange,
                            onBodyValueChange = { updated ->
                                bodyFieldValue = updated
                                onBodyTextChange(updated.text)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )
                    }

                    TextEditorTab.PREVIEW -> {
                        NotePreviewPane(
                            title = uiState.title,
                            bodyText = uiState.bodyText,
                            pageSize = uiState.pageSize,
                            margin = uiState.margin,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    val activeProgress = uiState.progress
    if ((uiState.isGenerating || uiState.isExporting) && activeProgress != null) {
        OperationProgressDialog(
            progress = activeProgress,
            title = if (uiState.isExporting) "Saving copy" else "Creating PDF",
            onCancel = onCancelOperation,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PageLayoutOptionsStrip(
    pageSize: PdfPageSize,
    margin: PageMargin,
    onSelectPageSize: (PdfPageSize) -> Unit,
    onSelectMargin: (PageMargin) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SUPPORTED_TEXT_PAGE_SIZES.forEach { size ->
                FilterChip(
                    selected = pageSize == size,
                    onClick = { onSelectPageSize(size) },
                    label = { Text(text = size.toDisplayLabel()) },
                )
            }
            SUPPORTED_TEXT_MARGINS.forEach { option ->
                FilterChip(
                    selected = margin == option,
                    onClick = { onSelectMargin(option) },
                    label = { Text(text = "${option.toDisplayLabel()} margins") },
                )
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun WriteEditorPane(
    title: String,
    bodyValue: TextFieldValue,
    onTitleChange: (String) -> Unit,
    onBodyValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = title,
            onValueChange = onTitleChange,
            label = { Text(text = "Title") },
            placeholder = { Text(text = "Meeting Notes, Study Guide...") },
            singleLine = true,
            textStyle = MaterialTheme.typography.titleMedium,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = bodyValue,
            onValueChange = onBodyValueChange,
            label = { Text(text = "Note content") },
            placeholder = {
                Text(
                    text = "Write freely in any script...\nUse # Heading, **bold**, *italic*, - bullets, 1. lists, or --- dividers.",
                )
            },
            textStyle = MaterialTheme.typography.bodyLarge,
            minLines = 10,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 240.dp),
        )
    }
}

@Composable
private fun FormattingToolbar(
    onAction: (TextFormatAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FormatTextButton(
                    label = "H1",
                    contentDescription = "Heading 1",
                    onClick = { onAction(TextFormatAction.HEADING_1) },
                )
                FormatTextButton(
                    label = "H2",
                    contentDescription = "Heading 2",
                    onClick = { onAction(TextFormatAction.HEADING_2) },
                )
                IconButton(
                    onClick = { onAction(TextFormatAction.BOLD) },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FormatBold,
                        contentDescription = "Bold",
                    )
                }
                IconButton(
                    onClick = { onAction(TextFormatAction.ITALIC) },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FormatItalic,
                        contentDescription = "Italic",
                    )
                }
                IconButton(
                    onClick = { onAction(TextFormatAction.BULLET_LIST) },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.FormatListBulleted,
                        contentDescription = "Bullet list",
                    )
                }
                IconButton(
                    onClick = { onAction(TextFormatAction.NUMBERED_LIST) },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FormatListNumbered,
                        contentDescription = "Numbered list",
                    )
                }
                IconButton(
                    onClick = { onAction(TextFormatAction.DIVIDER) },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.HorizontalRule,
                        contentDescription = "Insert horizontal divider",
                    )
                }
            }
        }
    }
}

@Composable
private fun FormatTextButton(
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        )
    }
}

@Composable
private fun NotePreviewPane(
    title: String,
    bodyText: String,
    pageSize: PdfPageSize,
    margin: PageMargin,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(title, bodyText) {
        parseNotePreviewBlocks(title, bodyText)
    }

    if (blocks.isEmpty()) {
        Box(
            modifier = modifier.verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center,
        ) {
            QuireEmptyState(
                icon = Icons.Outlined.Description,
                title = "Nothing to preview yet",
                description = "Switch to Write to add a title or notes. Headings, emphasis, lists, and Indic/Unicode scripts render natively offline.",
            )
        }
        return
    }

    val paperPadding = if (margin == PageMargin.SMALL) 16.dp else 26.dp

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "${pageSize.toDisplayLabel()} · ${margin.toDisplayLabel()} margins",
            style = QuireMonoTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            tonalElevation = 1.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(paperPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                blocks.forEach { block ->
                    when (block) {
                        is NotePreviewBlock.Title -> {
                            Text(
                                text = block.text,
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        is NotePreviewBlock.Heading1 -> {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = block.text,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        is NotePreviewBlock.Heading2 -> {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = block.text,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        NotePreviewBlock.Divider -> {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 6.dp),
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                        }

                        is NotePreviewBlock.BulletItem -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = "•",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = block.runs.toAnnotatedString(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        is NotePreviewBlock.NumberedItem -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = block.numberLabel,
                                    style = QuireMonoTextStyle,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = block.runs.toAnnotatedString(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        is NotePreviewBlock.Paragraph -> {
                            Text(
                                text = block.runs.toAnnotatedString(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        NotePreviewBlock.Spacer -> {
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun List<NotePreviewInlineRun>.toAnnotatedString(): AnnotatedString = buildAnnotatedString {
    for (run in this@toAnnotatedString) {
        val style = SpanStyle(
            fontWeight = if (run.isBold) FontWeight.Bold else null,
            fontStyle = if (run.isItalic) FontStyle.Italic else null,
        )
        pushStyle(style)
        append(run.text)
        pop()
    }
}
