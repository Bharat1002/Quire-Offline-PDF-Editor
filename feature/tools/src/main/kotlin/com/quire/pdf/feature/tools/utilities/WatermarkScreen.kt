package com.quire.pdf.feature.tools.utilities

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.BrandingWatermark
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.pdfengine.PageRangeParser
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.ui.components.ConfirmDiscardOrSaveSheet
import com.quire.pdf.core.ui.components.OperationProgressDialog
import com.quire.pdf.core.ui.components.PdfPasswordDialog
import com.quire.pdf.core.ui.components.QuireEmptyState
import com.quire.pdf.core.ui.components.QuireScaffold
import com.quire.pdf.core.ui.components.RecoverableErrorPanel
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.formatFileSize
import com.quire.pdf.core.ui.util.toUserMessage
import kotlin.math.roundToInt

@Composable
fun WatermarkRouteEntry(
    initialUriString: String?,
    sourceResolver: PdfSourceResolver,
    readEngine: PdfReadEngine,
    mutationEngine: PdfMutationEngine,
    pageRangeParser: PageRangeParser,
    stagingStore: StagingAndPendingStore,
    safUriHelper: SafUriHelper,
    dispatchers: QuireDispatchers,
    onNavigateBack: () -> Unit,
    onOpenDocument: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val factory = remember(
        sourceResolver,
        readEngine,
        mutationEngine,
        pageRangeParser,
        stagingStore,
        safUriHelper,
        dispatchers,
        initialUriString,
    ) {
        WatermarkViewModel.factory(
            sourceResolver = sourceResolver,
            readEngine = readEngine,
            mutationEngine = mutationEngine,
            pageRangeParser = pageRangeParser,
            stagingStore = stagingStore,
            safUriHelper = safUriHelper,
            dispatchers = dispatchers,
            initialUriString = initialUriString,
        )
    }
    val viewModel: WatermarkViewModel = viewModel(
        key = "watermark_pdf_${initialUriString.orEmpty()}",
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

    WatermarkScreen(
        state = state,
        onNavigateBack = onNavigateBack,
        onPickPdf = { openDocumentLauncher.launch(arrayOf("application/pdf")) },
        onUpdateText = viewModel::updateText,
        onUpdateOpacity = viewModel::updateOpacity,
        onUpdateAngle = viewModel::updateAngle,
        onUpdateFontSize = viewModel::updateFontSize,
        onUpdateColor = viewModel::updateColor,
        onUpdatePageScope = viewModel::updatePageScope,
        onUpdateCustomRange = viewModel::updateCustomRange,
        onApplyWatermark = { viewModel.applyWatermark() },
        onSubmitPassword = viewModel::applyWatermark,
        onDismissPassword = viewModel::dismissPasswordPrompt,
        onCancelOperation = viewModel::cancelActiveOperation,
        onSaveCopy = {
            val suggested = state.pendingOutput?.suggestedFileName ?: "Watermarked.pdf"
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
fun WatermarkScreen(
    state: WatermarkUiState,
    onNavigateBack: () -> Unit,
    onPickPdf: () -> Unit,
    onUpdateText: (String) -> Unit,
    onUpdateOpacity: (Float) -> Unit,
    onUpdateAngle: (Float) -> Unit,
    onUpdateFontSize: (Float) -> Unit,
    onUpdateColor: (Int) -> Unit,
    onUpdatePageScope: (WatermarkPageScope) -> Unit,
    onUpdateCustomRange: (String) -> Unit,
    onApplyWatermark: () -> Unit,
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
            snackbarHostState.showSnackbar("Watermark cancelled.")
            onDismissError()
        }
    }

    QuireScaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = "Text Watermark") },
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
                    icon = Icons.AutoMirrored.Outlined.BrandingWatermark,
                    title = "Add a vector text watermark",
                    description = "Stamp crisp translucent text such as CONFIDENTIAL or DRAFT across all pages or a custom range completely offline. Your original file is never modified.",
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
                    WatermarkSourceSummaryCard(
                        displayName = state.sourceDisplayName ?: "Selected PDF",
                        sizeBytes = state.sourceSizeBytes,
                        pageCount = state.pageCount,
                        isPasswordProtected = state.isPasswordProtected,
                        isLoading = state.isLoadingSource,
                        enabled = !state.isBusy,
                        onChangePdf = onPickPdf,
                    )

                    if (state.exportedBytes != null) {
                        ExportedSuccessCard(
                            title = "Watermarked copy saved",
                            subtitle = "Saved ${formatFileSize(state.exportedBytes)}. Original PDF remains untouched.",
                            exportedUriString = state.exportedUriString,
                            onOpenDocument = onOpenDocument,
                            onChooseAnother = onPickPdf,
                        )
                    }

                    state.pendingOutput?.let { pending ->
                        PendingUtilityOutputCard(
                            pending = pending,
                            warnings = state.pendingWarnings,
                            enabled = !state.isBusy,
                            onSaveCopy = onSaveCopy,
                            onDiscard = onDiscardPending,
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
                                primaryActionLabel = "Dismiss",
                                onPrimaryAction = onDismissError,
                            )
                        }
                    }

                    // Live miniature Canvas paper preview
                    WatermarkPaperPreviewCard(
                        text = state.text,
                        opacity = state.opacity,
                        angleDegrees = state.angleDegrees,
                        fontSizePt = state.fontSizePt,
                        argbColor = state.argbColor,
                        pageScope = state.pageScope,
                        pageCount = state.pageCount,
                        customRangeExpression = state.customRangeExpression,
                    )

                    // Watermark text + quick presets
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Watermark text",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        OutlinedTextField(
                            value = state.text,
                            onValueChange = onUpdateText,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !state.isBusy,
                            label = { Text(text = "Label") },
                            placeholder = { Text(text = "CONFIDENTIAL") },
                            singleLine = true,
                            isError = !state.textError.isNullOrBlank(),
                            supportingText = if (!state.textError.isNullOrBlank()) {
                                {
                                    Text(
                                        text = state.textError,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            } else {
                                null
                            },
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            WatermarkDefaults.textPresets.forEach { preset ->
                                FilterChip(
                                    selected = state.text.equals(preset, ignoreCase = false),
                                    onClick = { onUpdateText(preset) },
                                    enabled = !state.isBusy,
                                    label = { Text(text = preset) },
                                )
                            }
                        }
                    }

                    // Opacity slider (0.10..0.80)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Opacity",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${(state.opacity * 100f).roundToInt()}%",
                                style = QuireMonoTextStyle,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Slider(
                            value = state.opacity,
                            onValueChange = onUpdateOpacity,
                            valueRange = WatermarkDefaults.MIN_OPACITY..WatermarkDefaults.MAX_OPACITY,
                            enabled = !state.isBusy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    // Font size slider
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Font size",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${state.fontSizePt.roundToInt()} pt",
                                style = QuireMonoTextStyle,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Slider(
                            value = state.fontSizePt,
                            onValueChange = onUpdateFontSize,
                            valueRange = WatermarkDefaults.MIN_FONT_SIZE_PT..WatermarkDefaults.MAX_FONT_SIZE_PT,
                            enabled = !state.isBusy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    // Angle selector (0 / 30 / 45 / -45)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Angle",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            WatermarkDefaults.anglePresets.forEach { angle ->
                                FilterChip(
                                    selected = state.angleDegrees == angle,
                                    onClick = { onUpdateAngle(angle) },
                                    enabled = !state.isBusy,
                                    label = {
                                        Text(
                                            text = "${angle.roundToInt()}\u00B0",
                                            style = QuireMonoTextStyle,
                                        )
                                    },
                                )
                            }
                        }
                    }

                    // Color chips
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Color",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            WatermarkDefaults.colorOptions.forEach { option ->
                                WatermarkColorChip(
                                    option = option,
                                    isSelected = state.argbColor == option.argb,
                                    enabled = !state.isBusy,
                                    onClick = { onUpdateColor(option.argb) },
                                )
                            }
                        }
                    }

                    // Page scope
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Page scope",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            PageScopeChip(
                                label = "All",
                                selected = state.pageScope == WatermarkPageScope.ALL,
                                enabled = !state.isBusy,
                                onClick = { onUpdatePageScope(WatermarkPageScope.ALL) },
                            )
                            PageScopeChip(
                                label = "Odd",
                                selected = state.pageScope == WatermarkPageScope.ODD,
                                enabled = !state.isBusy,
                                onClick = { onUpdatePageScope(WatermarkPageScope.ODD) },
                            )
                            PageScopeChip(
                                label = "Even",
                                selected = state.pageScope == WatermarkPageScope.EVEN,
                                enabled = !state.isBusy,
                                onClick = { onUpdatePageScope(WatermarkPageScope.EVEN) },
                            )
                            PageScopeChip(
                                label = "Custom Range",
                                selected = state.pageScope == WatermarkPageScope.CUSTOM_RANGE,
                                enabled = !state.isBusy,
                                onClick = { onUpdatePageScope(WatermarkPageScope.CUSTOM_RANGE) },
                            )
                        }

                        if (state.pageScope == WatermarkPageScope.CUSTOM_RANGE) {
                            val rangeHint = state.pageCount?.let { "1-$it (e.g. 1-3, 5)" } ?: "e.g. 1-3, 5"
                            OutlinedTextField(
                                value = state.customRangeExpression,
                                onValueChange = onUpdateCustomRange,
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !state.isBusy,
                                label = { Text(text = "Page range") },
                                placeholder = { Text(text = rangeHint) },
                                singleLine = true,
                                textStyle = QuireMonoTextStyle,
                                isError = !state.customRangeError.isNullOrBlank(),
                                supportingText = if (!state.customRangeError.isNullOrBlank()) {
                                    {
                                        Text(
                                            text = state.customRangeError,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        } else if (!state.customRangeError.isNullOrBlank()) {
                            Text(
                                text = state.customRangeError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Button(
                        onClick = onApplyWatermark,
                        enabled = !state.isBusy && state.text.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.BrandingWatermark,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "Apply Watermark")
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
            title = state.activeOperationTitle ?: "Applying Watermark",
            onCancel = onCancelOperation,
        )
    }

    if (state.requiresPasswordPrompt) {
        PdfPasswordDialog(
            onSubmit = onSubmitPassword,
            onDismiss = onDismissPassword,
            documentName = state.sourceDisplayName,
            errorMessage = state.passwordPromptError?.toUserMessage(),
            confirmLabel = "Apply Watermark",
        )
    }

    if (showDiscardSheet) {
        ConfirmDiscardOrSaveSheet(
            title = "Unsaved watermarked copy",
            message = "Your watermarked PDF is ready locally. Save it as a new copy, or discard it. Your original file will stay untouched.",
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
private fun WatermarkSourceSummaryCard(
    displayName: String,
    sizeBytes: Long?,
    pageCount: Int?,
    isPasswordProtected: Boolean,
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
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                    val meta = buildList {
                        sizeBytes?.takeIf { it > 0L }?.let { add(formatFileSize(it)) }
                        pageCount?.takeIf { it > 0 }?.let {
                            add(if (it == 1) "1 page" else "$it pages")
                        }
                        if (isPasswordProtected) add("Password-protected")
                    }.joinToString(" \u2022 ")
                    Text(
                        text = if (isLoading) "Loading PDF info..." else meta.ifEmpty { "Ready" },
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
private fun WatermarkPaperPreviewCard(
    text: String,
    opacity: Float,
    angleDegrees: Float,
    fontSizePt: Float,
    argbColor: Int,
    pageScope: WatermarkPageScope,
    pageCount: Int?,
    customRangeExpression: String,
) {
    val textMeasurer = rememberTextMeasurer()
    val paperBackground = Color(0xFFFFFFFF)
    val placeholderLineColor = Color(0xFFE3E0D8)
    val watermarkBaseColor = Color(argbColor)

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Live preview",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val scopeSummary = when (pageScope) {
                    WatermarkPageScope.ALL ->
                        pageCount?.let { "All $it ${if (it == 1) "page" else "pages"}" } ?: "All pages"
                    WatermarkPageScope.ODD -> "Odd pages"
                    WatermarkPageScope.EVEN -> "Even pages"
                    WatermarkPageScope.CUSTOM_RANGE ->
                        if (customRangeExpression.isBlank()) "Custom range" else "Pages: $customRangeExpression"
                }
                Text(
                    text = scopeSummary,
                    style = QuireMonoTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = paperBackground,
                shadowElevation = 3.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .width(176.dp)
                    .aspectRatio(595f / 842f),
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(MaterialTheme.shapes.small),
                ) {
                    // Subtle faux document lines so the user can judge legibility and opacity
                    val marginX = size.width * 0.12f
                    val lineWidthFull = size.width * 0.76f
                    val lineHeight = (size.height * 0.018f).coerceAtLeast(2f)
                    val corner = CornerRadius(lineHeight / 2f, lineHeight / 2f)

                    drawRoundRect(
                        color = placeholderLineColor,
                        topLeft = Offset(marginX, size.height * 0.10f),
                        size = Size(lineWidthFull * 0.55f, lineHeight * 1.4f),
                        cornerRadius = corner,
                    )
                    val lineFractions = listOf(1.0f, 0.92f, 0.96f, 0.80f, 0.94f, 0.88f, 0.72f, 0.95f, 0.84f)
                    lineFractions.forEachIndexed { idx, widthFraction ->
                        val topY = size.height * (0.20f + idx * 0.072f)
                        drawRoundRect(
                            color = placeholderLineColor,
                            topLeft = Offset(marginX, topY),
                            size = Size(lineWidthFull * widthFraction, lineHeight),
                            cornerRadius = corner,
                        )
                    }

                    val displayText = text.trim()
                    if (displayText.isNotEmpty()) {
                        val scale = size.width / 595f
                        val scaledFontPx = (fontSizePt * scale).coerceAtLeast(6f)
                        val fontSp = (scaledFontPx / (density * fontScale)).coerceAtLeast(4f).sp
                        val measured = textMeasurer.measure(
                            text = displayText,
                            style = TextStyle(
                                color = watermarkBaseColor.copy(alpha = opacity.coerceIn(0.10f, 0.80f)),
                                fontSize = fontSp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                        // PDF rotation is counter-clockwise (Y-up); negate for Compose Canvas (Y-down).
                        withTransform({
                            rotate(degrees = -angleDegrees, pivot = center)
                        }) {
                            drawText(
                                textLayoutResult = measured,
                                topLeft = Offset(
                                    x = center.x - measured.size.width / 2f,
                                    y = center.y - measured.size.height / 2f,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WatermarkColorChip(
    option: WatermarkColorOption,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val swatchColor = Color(option.argb)
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .semantics {
                contentDescription = option.label
                selected = isSelected
            }
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(4.dp)
            .border(
                width = if (isSelected) 3.dp else 1.dp,
                color = borderColor,
                shape = CircleShape,
            )
            .padding(3.dp)
            .clip(CircleShape)
            .background(swatchColor),
        contentAlignment = Alignment.Center,
    ) {
        if (isSelected) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun PageScopeChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        label = { Text(text = label) },
    )
}
