package com.quire.pdf.feature.tools.creation

import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Rotate90DegreesCw
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.NormalizedRect
import com.quire.pdf.core.model.PageMargin
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfPageSize
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.ui.components.ConfirmDiscardOrSaveSheet
import com.quire.pdf.core.ui.components.OperationProgressDialog
import com.quire.pdf.core.ui.components.QuireEmptyState
import com.quire.pdf.core.ui.components.QuireScaffold
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.toUserMessage
import kotlin.math.roundToInt

/**
 * Navigation entry point for **Images to PDF** wired in `:app`'s `QuireNavHost`.
 * Uses manual constructor injection via [ImagesToPdfViewModelFactory] (zero Hilt).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImagesToPdfRouteEntry(
    mutationEngine: PdfMutationEngine,
    stagingStore: StagingAndPendingStore,
    dispatchers: QuireDispatchers,
    initialImageUris: List<String> = emptyList(),
    onNavigateBack: () -> Unit,
    onOpenDocument: (uriString: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val factory = remember(mutationEngine, stagingStore, dispatchers, initialImageUris) {
        ImagesToPdfViewModelFactory(
            mutationEngine = mutationEngine,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
            initialImageUris = initialImageUris,
        )
    }
    val viewModel: ImagesToPdfViewModel = viewModel(factory = factory)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val thumbnailLoader = remember(context.applicationContext, dispatchers) {
        LocalImageThumbnailLoader(
            appContext = context.applicationContext,
            dispatchers = dispatchers,
        )
    }
    DisposableEffect(thumbnailLoader) {
        onDispose { thumbnailLoader.clearCache() }
    }

    val pickerMaxItems = remember {
        runCatching { MediaStore.getPickImagesMaxLimit() }
            .getOrDefault(MAX_IMAGES_TO_PDF)
            .coerceIn(2, MAX_IMAGES_TO_PDF)
    }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(pickerMaxItems),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addImageUris(uris.map { it.toString() })
        }
    }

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

    ImagesToPdfScreen(
        uiState = uiState,
        thumbnailLoader = thumbnailLoader,
        onNavigateBack = handleBackNavigation,
        onPickImages = {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        },
        onMoveImageUp = viewModel::moveImageUp,
        onMoveImageDown = viewModel::moveImageDown,
        onRotateImageCw = viewModel::rotateImageCw,
        onUpdateImageCrop = viewModel::updateImageCrop,
        onRemoveImage = viewModel::removeImage,
        onMarkImageUnreadable = viewModel::markImageUnreadable,
        onSelectPageSize = viewModel::setPageSize,
        onSelectMargin = viewModel::setMargin,
        onChangeJpegQuality = viewModel::setJpegQuality,
        onGeneratePdf = viewModel::generatePdf,
        onCancelOperation = viewModel::cancelOperation,
        onSaveCopy = {
            val fileName = uiState.pendingOutput?.suggestedFileName
                ?: ImagesToPdfUiState.DEFAULT_IMAGES_PDF_NAME
            createDocumentLauncher.launch(fileName)
        },
        onOpenInQuire = onOpenDocument,
        onShareSaved = { savedUri ->
            shareSavedPdfUri(context, savedUri, chooserTitle = "Share PDF")
        },
        onDiscardPending = viewModel::discardPendingOutput,
        onReturnToEditing = viewModel::returnToEditing,
        onDismissError = viewModel::dismissError,
        onDismissSkippedNotice = viewModel::dismissSkippedNotice,
        onDismissLimitNotice = viewModel::dismissLimitNotice,
        modifier = modifier,
    )

    if (showDiscardSheet) {
        ConfirmDiscardOrSaveSheet(
            title = "Unsaved PDF copy",
            message = "Your generated PDF has not been saved yet. Save a copy to keep it, or discard it.",
            onSaveCopy = {
                showDiscardSheet = false
                val fileName = uiState.pendingOutput?.suggestedFileName
                    ?: ImagesToPdfUiState.DEFAULT_IMAGES_PDF_NAME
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
internal fun ImagesToPdfScreen(
    uiState: ImagesToPdfUiState,
    thumbnailLoader: LocalImageThumbnailLoader?,
    onNavigateBack: () -> Unit,
    onPickImages: () -> Unit,
    onMoveImageUp: (Int) -> Unit,
    onMoveImageDown: (Int) -> Unit,
    onRotateImageCw: (Int) -> Unit,
    onUpdateImageCrop: (Int, NormalizedRect?) -> Unit,
    onRemoveImage: (Int) -> Unit,
    onMarkImageUnreadable: (String) -> Unit,
    onSelectPageSize: (PdfPageSize) -> Unit,
    onSelectMargin: (PageMargin) -> Unit,
    onChangeJpegQuality: (Int) -> Unit,
    onGeneratePdf: () -> Unit,
    onCancelOperation: () -> Unit,
    onSaveCopy: () -> Unit,
    onOpenInQuire: (String) -> Unit,
    onShareSaved: (String) -> Unit,
    onDiscardPending: () -> Unit,
    onReturnToEditing: () -> Unit,
    onDismissError: () -> Unit,
    onDismissSkippedNotice: () -> Unit,
    onDismissLimitNotice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var croppingIndex by remember { mutableStateOf<Int?>(null) }

    QuireScaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Images to PDF",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (uiState.items.isNotEmpty() && uiState.pendingOutput == null) {
                            Text(
                                text = "${uiState.items.size} / $MAX_IMAGES_TO_PDF selected",
                                style = QuireMonoTextStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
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
                    if (uiState.pendingOutput == null && uiState.remainingSlots > 0 && uiState.items.isNotEmpty()) {
                        TextButton(
                            onClick = onPickImages,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AddPhotoAlternate,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = "Add")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (uiState.pendingOutput == null && uiState.items.isNotEmpty()) {
                Surface(
                    tonalElevation = 2.dp,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        val countLabel = if (uiState.items.size == 1) "1 page" else "${uiState.items.size} pages"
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
                            Text(text = "Create PDF ($countLabel)")
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        val pendingOutput = uiState.pendingOutput
        when {
            pendingOutput != null -> {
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
            }

            uiState.items.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (uiState.skippedUnsupportedCount > 0) {
                        InlineNoticeBanner(
                            message = buildSkippedNoticeCopy(uiState.skippedUnsupportedCount),
                            onDismiss = onDismissSkippedNotice,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    QuireEmptyState(
                        icon = Icons.Outlined.PhotoLibrary,
                        title = "Turn photos into a PDF",
                        description = "Choose up to $MAX_IMAGES_TO_PDF JPEG, PNG, WebP, HEIC, or AVIF images. Everything runs strictly offline on your device.",
                        primaryActionLabel = "Choose Images",
                        onPrimaryAction = onPickImages,
                    )
                }
            }

            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 156.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (uiState.skippedUnsupportedCount > 0) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "skipped_notice") {
                            InlineNoticeBanner(
                                message = buildSkippedNoticeCopy(uiState.skippedUnsupportedCount),
                                onDismiss = onDismissSkippedNotice,
                            )
                        }
                    }

                    if (!uiState.limitNotice.isNullOrBlank()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "limit_notice") {
                            InlineNoticeBanner(
                                message = uiState.limitNotice,
                                onDismiss = onDismissLimitNotice,
                            )
                        }
                    }

                    val activeError = uiState.error
                    if (activeError != null) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "error_banner") {
                            InlineErrorBanner(
                                error = activeError,
                                onDismiss = onDismissError,
                                onRetry = if (activeError != PdfError.Cancelled) onGeneratePdf else null,
                            )
                        }
                    }

                    itemsIndexed(
                        items = uiState.items,
                        key = { _, item -> item.id },
                    ) { index, item ->
                        StagedImageCard(
                            index = index,
                            totalCount = uiState.items.size,
                            item = item,
                            thumbnailLoader = thumbnailLoader,
                            onMoveUp = { onMoveImageUp(index) },
                            onMoveDown = { onMoveImageDown(index) },
                            onRotateCw = { onRotateImageCw(index) },
                            onOpenCrop = { croppingIndex = index },
                            onRemove = { onRemoveImage(index) },
                            onUnreadable = { onMarkImageUnreadable(item.id) },
                        )
                    }

                    item(span = { GridItemSpan(maxLineSpan) }, key = "export_options") {
                        ImagesExportControlsCard(
                            pageSize = uiState.pageSize,
                            margin = uiState.margin,
                            jpegQuality = uiState.jpegQuality,
                            onSelectPageSize = onSelectPageSize,
                            onSelectMargin = onSelectMargin,
                            onChangeJpegQuality = onChangeJpegQuality,
                            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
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

    val cropIdx = croppingIndex
    if (cropIdx != null && cropIdx in uiState.items.indices) {
        val targetItem = uiState.items[cropIdx]
        ImageCropBottomSheet(
            pageNumberOneBased = cropIdx + 1,
            initialCrop = targetItem.cropNormalized,
            onApply = { updatedCrop ->
                onUpdateImageCrop(cropIdx, updatedCrop)
                croppingIndex = null
            },
            onDismiss = { croppingIndex = null },
        )
    }
}

@Composable
private fun StagedImageCard(
    index: Int,
    totalCount: Int,
    item: StagedImageItem,
    thumbnailLoader: LocalImageThumbnailLoader?,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRotateCw: () -> Unit,
    onOpenCrop: () -> Unit,
    onRemove: () -> Unit,
    onUnreadable: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var thumbnail by remember(item.uriString) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(item.uriString, thumbnailLoader) {
        if (thumbnailLoader == null) return@LaunchedEffect
        when (val decoded = thumbnailLoader.loadThumbnail(item.uriString)) {
            is ThumbnailDecodeResult.Ready -> thumbnail = decoded.bitmap.asImageBitmap()
            ThumbnailDecodeResult.UnsupportedOrCorrupt -> onUnreadable()
        }
    }

    val pageNumber = index + 1
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = thumbnail
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = "Page $pageNumber image preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp)
                            .graphicsLayer {
                                rotationZ = item.rotation.degrees.toFloat()
                            },
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.PhotoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(32.dp),
                    )
                }

                // 1-based page order badge
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.88f),
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                ) {
                    Text(
                        text = pageNumber.toString(),
                        style = QuireMonoTextStyle,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
                    )
                }

                // Remove button
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp),
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.9f),
                ) {
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Remove image $pageNumber",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                // Status badges (rotation / crop)
                if (item.rotation.degrees != 0 || item.cropNormalized != null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (item.rotation.degrees != 0) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ) {
                                Text(
                                    text = "${item.rotation.degrees}°",
                                    style = QuireMonoTextStyle,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        if (item.cropNormalized != null) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            ) {
                                Text(
                                    text = "Cropped",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Accessible action row: Move Up, Move Down, Rotate 90 CW, Crop
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onMoveUp,
                    enabled = index > 0,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowUp,
                        contentDescription = "Move image $pageNumber earlier",
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = onMoveDown,
                    enabled = index < totalCount - 1,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "Move image $pageNumber later",
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = onRotateCw,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Rotate90DegreesCw,
                        contentDescription = "Rotate image $pageNumber 90 degrees clockwise",
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = onOpenCrop,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Crop,
                        contentDescription = "Crop image $pageNumber",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImagesExportControlsCard(
    pageSize: PdfPageSize,
    margin: PageMargin,
    jpegQuality: Int,
    onSelectPageSize: (PdfPageSize) -> Unit,
    onSelectMargin: (PageMargin) -> Unit,
    onChangeJpegQuality: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "PDF Options",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            // Page size
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Page size",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PdfPageSize.entries.forEach { size ->
                        FilterChip(
                            selected = pageSize == size,
                            onClick = { onSelectPageSize(size) },
                            label = { Text(text = size.toDisplayLabel()) },
                        )
                    }
                }
            }

            // Margins
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Margins",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PageMargin.entries.forEach { option ->
                        FilterChip(
                            selected = margin == option,
                            onClick = { onSelectMargin(option) },
                            label = { Text(text = option.toDisplayLabel()) },
                        )
                    }
                }
            }

            // JPEG Quality
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Image quality",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "$jpegQuality%",
                        style = QuireMonoTextStyle,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Slider(
                    value = jpegQuality.toFloat(),
                    onValueChange = { onChangeJpegQuality(it.roundToInt()) },
                    valueRange = MIN_JPEG_QUALITY.toFloat()..MAX_JPEG_QUALITY.toFloat(),
                    modifier = Modifier.semantics {
                        contentDescription = "JPEG quality $jpegQuality percent"
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Smaller file",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Higher detail",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageCropBottomSheet(
    pageNumberOneBased: Int,
    initialCrop: NormalizedRect?,
    onApply: (NormalizedRect?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var leftInset by remember(initialCrop) { mutableFloatStateOf(initialCrop?.left ?: 0f) }
    var rightInset by remember(initialCrop) { mutableFloatStateOf(1f - (initialCrop?.right ?: 1f)) }
    var topInset by remember(initialCrop) { mutableFloatStateOf(initialCrop?.top ?: 0f) }
    var bottomInset by remember(initialCrop) { mutableFloatStateOf(1f - (initialCrop?.bottom ?: 1f)) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Crop image $pageNumberOneBased",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Trim edges from the image before embedding it on the PDF page.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            CropInsetSlider(
                label = "Top",
                value = topInset,
                onValueChange = { topInset = it.coerceAtMost(0.4f) },
            )
            CropInsetSlider(
                label = "Bottom",
                value = bottomInset,
                onValueChange = { bottomInset = it.coerceAtMost(0.4f) },
            )
            CropInsetSlider(
                label = "Left",
                value = leftInset,
                onValueChange = { leftInset = it.coerceAtMost(0.4f) },
            )
            CropInsetSlider(
                label = "Right",
                value = rightInset,
                onValueChange = { rightInset = it.coerceAtMost(0.4f) },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = { onApply(null) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text(text = "Reset")
                }
                Button(
                    onClick = {
                        val isUncropped = leftInset <= 0.005f &&
                            rightInset <= 0.005f &&
                            topInset <= 0.005f &&
                            bottomInset <= 0.005f
                        if (isUncropped) {
                            onApply(null)
                        } else {
                            onApply(
                                NormalizedRect(
                                    left = leftInset,
                                    top = topInset,
                                    right = (1f - rightInset).coerceAtLeast(leftInset + 0.1f),
                                    bottom = (1f - bottomInset).coerceAtLeast(topInset + 0.1f),
                                ).clamped(),
                            )
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text(text = "Apply Crop")
                }
            }
        }
    }
}

@Composable
private fun CropInsetSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "${(value * 100f).roundToInt()}%",
                style = QuireMonoTextStyle,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 0f..0.4f,
        )
    }
}

@Composable
internal fun InlineNoticeBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Dismiss notice",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun InlineErrorBanner(
    error: PdfError,
    onDismiss: () -> Unit,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = error.toUserMessage(),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            if (onRetry != null) {
                TextButton(onClick = onRetry) {
                    Text(text = "Retry")
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Dismiss error",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private fun buildSkippedNoticeCopy(skippedCount: Int): String = if (skippedCount == 1) {
    "1 unsupported or damaged image was skipped. Supported formats: JPEG, PNG, WebP, HEIC, and AVIF."
} else {
    "$skippedCount unsupported or damaged images were skipped. Supported formats: JPEG, PNG, WebP, HEIC, and AVIF."
}

internal fun PdfPageSize.toDisplayLabel(): String = when (this) {
    PdfPageSize.A4 -> "A4"
    PdfPageSize.LETTER -> "Letter"
    PdfPageSize.FIT_TO_IMAGE -> "Fit to Image"
}

internal fun PageMargin.toDisplayLabel(): String = when (this) {
    PageMargin.NONE -> "None"
    PageMargin.SMALL -> "Small"
    PageMargin.NORMAL -> "Normal"
}
