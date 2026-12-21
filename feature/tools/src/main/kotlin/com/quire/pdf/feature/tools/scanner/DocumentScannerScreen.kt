package com.quire.pdf.feature.tools.scanner

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quire.pdf.core.common.PlatformImageDecoder
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.ui.components.ConfirmDiscardOrSaveSheet
import com.quire.pdf.core.ui.components.OperationProgressDialog
import com.quire.pdf.core.ui.components.QuireEmptyState
import com.quire.pdf.core.ui.components.QuireScaffold
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.toUserMessage
import com.quire.pdf.feature.tools.creation.CreationResultCard
import com.quire.pdf.feature.tools.creation.shareSavedPdfUri
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.hypot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentScannerRouteEntry(
    mutationEngine: PdfMutationEngine,
    stagingStore: StagingAndPendingStore,
    dispatchers: QuireDispatchers,
    onNavigateBack: () -> Unit,
    onOpenDocument: (uriString: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val processor = remember(appContext, stagingStore, dispatchers) {
        PlatformDocumentScanProcessor(appContext, stagingStore, dispatchers)
    }
    val vm: DocumentScannerViewModel = viewModel(
        factory = DocumentScannerViewModel.factory(processor, mutationEngine, stagingStore, dispatchers),
    )
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showExitConfirm by remember { mutableStateOf(false) }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            vm.onExternalPhotoPicked(uri)
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { destUri ->
        if (destUri != null) {
            vm.exportPendingToUri(destUri)
        }
    }

    LaunchedEffect(state.error) {
        val err = state.error ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(err.toUserMessage())
        vm.clearError()
    }

    val handleBack = {
        when {
            state.stage == ScanSessionStage.ADJUST_CORNERS -> vm.discardActiveCapture()
            state.hasUnsavedWork && state.savedDestinationUri == null -> showExitConfirm = true
            else -> onNavigateBack()
        }
    }

    BackHandler(onBack = handleBack)

    QuireScaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when (state.stage) {
                            ScanSessionStage.CAPTURE -> "Offline Document Scanner"
                            ScanSessionStage.ADJUST_CORNERS -> "Crop & Enhance"
                            ScanSessionStage.REVIEW_TRAY -> "Scanned Pages (${state.scannedPages.size})"
                        },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = handleBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (state.stage == ScanSessionStage.CAPTURE && hasCameraPermission) {
                        IconButton(onClick = vm::toggleFlash) {
                            Icon(
                                imageVector = if (state.flashEnabled) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                                contentDescription = if (state.flashEnabled) "Disable flash" else "Enable flash",
                            )
                        }
                    }
                    if (state.stage == ScanSessionStage.CAPTURE && state.scannedPages.isNotEmpty()) {
                        TextButton(onClick = vm::openReviewTray) {
                            Text("Review (${state.scannedPages.size})")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (state.stage) {
                ScanSessionStage.CAPTURE -> {
                    if (hasCameraPermission) {
                        CameraCapturePane(
                            flashEnabled = state.flashEnabled,
                            scannedCount = state.scannedPages.size,
                            scratchDir = stagingStore.scratchDir(),
                            onPhotoCaptured = vm::onPhotoCaptured,
                            onPickFromGallery = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            onOpenReview = vm::openReviewTray,
                            onCaptureError = vm::onCaptureError,
                        )
                    } else {
                        CameraPermissionExplanationPane(
                            onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                            onPickPhotoInstead = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                        )
                    }
                }

                ScanSessionStage.ADJUST_CORNERS -> {
                    val capture = state.activeCapture
                    if (capture != null) {
                        AdjustCornersPane(
                            capture = capture,
                            isProcessing = state.isProcessingPage,
                            dispatchers = dispatchers,
                            onUpdateCorner = vm::updateCorner,
                            onResetFullFrame = vm::resetCornersFullFrame,
                            onSelectFilter = vm::selectFilter,
                            onRotateCw = vm::rotateActiveCaptureCw,
                            onRetake = vm::discardActiveCapture,
                            onConfirm = vm::confirmActiveCapture,
                        )
                    }
                }

                ScanSessionStage.REVIEW_TRAY -> {
                    ReviewScannedPagesPane(
                        state = state,
                        dispatchers = dispatchers,
                        onAddPage = vm::openCaptureForNextPage,
                        onMoveEarlier = vm::movePageEarlier,
                        onMoveLater = vm::movePageLater,
                        onRemovePage = vm::removePage,
                        onCreatePdf = { vm.buildScannedPdf() },
                        onSaveCopy = {
                            val name = state.pendingOutput?.suggestedFileName ?: "Quire_Scan.pdf"
                            createDocumentLauncher.launch(name)
                        },
                        onDiscardPending = vm::discardPendingOutput,
                        onOpenSaved = { uri -> onOpenDocument(uri) },
                        onShareSaved = { uri -> shareSavedPdfUri(context, uri) },
                    )
                }
            }
        }
    }

    val progress = state.activeProgress
    if (progress != null) {
        OperationProgressDialog(
            progress = progress,
            title = state.activeOperationTitle,
            onCancel = vm::cancelActiveOperation,
        )
    }

    if (showExitConfirm) {
        ConfirmDiscardOrSaveSheet(
            onSaveCopy = {
                showExitConfirm = false
                if (state.pendingOutput != null) {
                    createDocumentLauncher.launch(state.pendingOutput!!.suggestedFileName)
                } else if (state.scannedPages.isNotEmpty()) {
                    vm.buildScannedPdf()
                }
            },
            onDiscard = {
                showExitConfirm = false
                vm.discardPendingOutput()
                onNavigateBack()
            },
            onKeepEditing = { showExitConfirm = false },
        )
    }
}

@Composable
private fun CameraPermissionExplanationPane(
    onRequestPermission: () -> Unit,
    onPickPhotoInstead: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        QuireEmptyState(
            icon = Icons.Outlined.CameraAlt,
            title = "Camera access for offline scanning",
            description = "Quire uses your camera strictly on-device to capture paper pages and crop them into PDFs. Photos never leave your phone.",
            primaryActionLabel = "Allow Camera",
            onPrimaryAction = onRequestPermission,
        )
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedButton(
            onClick = onPickPhotoInstead,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Import Existing Photo Instead")
        }
    }
}

@Composable
private fun CameraCapturePane(
    flashEnabled: Boolean,
    scannedCount: Int,
    scratchDir: File,
    onPhotoCaptured: (File) -> Unit,
    onPickFromGallery: () -> Unit,
    onOpenReview: () -> Unit,
    onCaptureError: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val previewView = remember(context) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
    }
    var isCapturing by remember { mutableStateOf(false) }
    var isCameraBound by remember { mutableStateOf(false) }

    LaunchedEffect(flashEnabled) {
        imageCapture.flashMode = if (flashEnabled) {
            ImageCapture.FLASH_MODE_ON
        } else {
            ImageCapture.FLASH_MODE_OFF
        }
    }

    DisposableEffect(lifecycleOwner, previewView, imageCapture) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var boundProvider: ProcessCameraProvider? = null
        providerFuture.addListener(
            {
                runCatching {
                    val provider = providerFuture.get()
                    boundProvider = provider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        imageCapture,
                    )
                    isCameraBound = true
                }.onFailure {
                    isCameraBound = false
                    onCaptureError("Camera preview unavailable on this device. You can still import a photo from Gallery.")
                }
            },
            mainExecutor,
        )
        onDispose {
            isCameraBound = false
            runCatching { boundProvider?.unbindAll() }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize(),
        )

        // Subtle framing guide overlay
        Canvas(modifier = Modifier.fillMaxSize()) {
            val padX = size.width * 0.08f
            val padY = size.height * 0.12f
            drawRect(
                color = Color.White.copy(alpha = 0.55f),
                topLeft = Offset(padX, padY),
                size = androidx.compose.ui.geometry.Size(size.width - padX * 2, size.height - padY * 2.5f),
                style = Stroke(width = 3f),
            )
        }

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = onPickFromGallery,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(Icons.Outlined.PhotoLibrary, contentDescription = "Pick photo from gallery")
                }

                FloatingActionButton(
                    onClick = {
                        if (isCapturing) return@FloatingActionButton
                        if (!isCameraBound) {
                            onCaptureError("Camera is still initializing. Please try again.")
                            return@FloatingActionButton
                        }
                        isCapturing = true
                        val dir = File(scratchDir, "scans").apply { mkdirs() }
                        val outFile = File(dir, "raw_${UUID.randomUUID()}.jpg")
                        val options = ImageCapture.OutputFileOptions.Builder(outFile).build()
                        imageCapture.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
                        runCatching {
                            imageCapture.takePicture(
                                options,
                                mainExecutor,
                                object : ImageCapture.OnImageSavedCallback {
                                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                        isCapturing = false
                                        if (outFile.exists() && outFile.length() > 0L) {
                                            onPhotoCaptured(outFile)
                                        } else {
                                            runCatching { outFile.delete() }
                                            onCaptureError("Captured photo was empty. Please try again.")
                                        }
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        isCapturing = false
                                        runCatching { outFile.delete() }
                                        onCaptureError("Capture failed. Please try again.")
                                    }
                                },
                            )
                        }.onFailure {
                            isCapturing = false
                            runCatching { outFile.delete() }
                            onCaptureError("Capture failed. Please try again.")
                        }
                    },
                    shape = CircleShape,
                ) {
                    if (isCapturing) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    } else {
                        Icon(Icons.Outlined.CameraAlt, contentDescription = "Capture document page")
                    }
                }

                if (scannedCount > 0) {
                    OutlinedButton(
                        onClick = onOpenReview,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("$scannedCount", style = QuireMonoTextStyle)
                    }
                } else {
                    Spacer(modifier = Modifier.size(48.dp))
                }
            }
        }
    }
}

private sealed interface ScanPreviewState {
    data object Loading : ScanPreviewState
    data class Ready(val bitmap: Bitmap) : ScanPreviewState
    data object Failed : ScanPreviewState
}

@Composable
private fun AdjustCornersPane(
    capture: PendingRawCapture,
    isProcessing: Boolean,
    dispatchers: QuireDispatchers,
    onUpdateCorner: (Int, NormalizedPoint) -> Unit,
    onResetFullFrame: () -> Unit,
    onSelectFilter: (ScanFilter) -> Unit,
    onRotateCw: () -> Unit,
    onRetake: () -> Unit,
    onConfirm: () -> Unit,
) {
    val context = LocalContext.current
    val previewState by produceState<ScanPreviewState>(initialValue = ScanPreviewState.Loading, capture.sourceUri) {
        val decoded = withContext(dispatchers.io) {
            PlatformImageDecoder.decodeSoftwareBitmap(
                context = context.applicationContext,
                uri = capture.sourceUri,
                maxEdgePx = 1280,
            )
        }
        value = if (decoded != null) ScanPreviewState.Ready(decoded) else ScanPreviewState.Failed
    }

    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var activeHandle by remember { mutableIntStateOf(-1) }
    val primaryColor = MaterialTheme.colorScheme.primary

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            when (val currentPreview = previewState) {
                ScanPreviewState.Loading -> {
                    CircularProgressIndicator()
                }

                ScanPreviewState.Failed -> {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Could not load this image for scanning.",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                        OutlinedButton(onClick = onRetake) {
                            Text("Retake / Choose Another")
                        }
                    }
                }

                is ScanPreviewState.Ready -> {
                    val bmp = currentPreview.bitmap
                    val imageAspect = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat())
                        .coerceIn(0.25f, 4f)
                    val filterMatrix = remember(capture.filter) {
                        PlatformDocumentScanProcessor.buildFilterColorMatrix(capture.filter)
                    }

                    Box(
                        modifier = Modifier
                            .aspectRatio(imageAspect)
                            .onSizeChanged { boxSize = it }
                            .pointerInput(capture.corners, boxSize) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        if (boxSize.width <= 0 || boxSize.height <= 0) return@detectDragGestures
                                        val pts = listOf(
                                            capture.corners.topLeft,
                                            capture.corners.topRight,
                                            capture.corners.bottomRight,
                                            capture.corners.bottomLeft,
                                        )
                                        var bestIdx = -1
                                        var bestDist = Float.MAX_VALUE
                                        pts.forEachIndexed { idx, np ->
                                            val px = np.x * boxSize.width
                                            val py = np.y * boxSize.height
                                            val d = hypot(offset.x - px, offset.y - py)
                                            if (d < bestDist && d < 120f) {
                                                bestDist = d
                                                bestIdx = idx
                                            }
                                        }
                                        activeHandle = bestIdx
                                    },
                                    onDragEnd = { activeHandle = -1 },
                                    onDragCancel = { activeHandle = -1 },
                                    onDrag = { change, _ ->
                                        if (activeHandle in 0..3 && boxSize.width > 0 && boxSize.height > 0) {
                                            change.consume()
                                            val nx = (change.position.x / boxSize.width).coerceIn(0f, 1f)
                                            val ny = (change.position.y / boxSize.height).coerceIn(0f, 1f)
                                            onUpdateCorner(activeHandle, NormalizedPoint(nx, ny))
                                        }
                                    },
                                )
                            },
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Captured page preview",
                            contentScale = ContentScale.FillBounds,
                            colorFilter = filterMatrix?.let { ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(it.array)) },
                            modifier = Modifier.fillMaxSize(),
                        )

                        // Draggable 4-corner quad overlay aligned 1:1 with the upright image bounds
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val tl = Offset(capture.corners.topLeft.x * size.width, capture.corners.topLeft.y * size.height)
                            val tr = Offset(capture.corners.topRight.x * size.width, capture.corners.topRight.y * size.height)
                            val br = Offset(capture.corners.bottomRight.x * size.width, capture.corners.bottomRight.y * size.height)
                            val bl = Offset(capture.corners.bottomLeft.x * size.width, capture.corners.bottomLeft.y * size.height)
                            val path = Path().apply {
                                moveTo(tl.x, tl.y)
                                lineTo(tr.x, tr.y)
                                lineTo(br.x, br.y)
                                lineTo(bl.x, bl.y)
                                close()
                            }
                            drawPath(path = path, color = primaryColor, style = Stroke(width = 5f))
                            listOf(tl, tr, br, bl).forEach { corner ->
                                drawCircle(color = Color.White, radius = 22f, center = corner)
                                drawCircle(color = primaryColor, radius = 14f, center = corner)
                            }
                        }

                        if (capture.rotation.degrees != 0) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp),
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ) {
                                Text(
                                    text = "Output ${capture.rotation.degrees}°",
                                    style = QuireMonoTextStyle,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        Surface(tonalElevation = 2.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ScanFilter.entries) { filter ->
                        FilterChip(
                            selected = capture.filter == filter,
                            onClick = { onSelectFilter(filter) },
                            label = { Text(filter.label) },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row {
                        IconButton(onClick = onResetFullFrame, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Outlined.CropFree, contentDescription = "Reset crop to full frame")
                        }
                        IconButton(onClick = onRotateCw, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Outlined.RotateRight, contentDescription = "Rotate 90 degrees")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onRetake,
                            enabled = !isProcessing,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("Retake")
                        }
                        Button(
                            onClick = onConfirm,
                            enabled = !isProcessing && previewState is ScanPreviewState.Ready,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            if (isProcessing) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Keep Page")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewScannedPagesPane(
    state: DocumentScannerUiState,
    dispatchers: QuireDispatchers,
    onAddPage: () -> Unit,
    onMoveEarlier: (Int) -> Unit,
    onMoveLater: (Int) -> Unit,
    onRemovePage: (String) -> Unit,
    onCreatePdf: () -> Unit,
    onSaveCopy: () -> Unit,
    onDiscardPending: () -> Unit,
    onOpenSaved: (String) -> Unit,
    onShareSaved: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        val pending = state.pendingOutput
        if (pending != null) {
            CreationResultCard(
                pendingOutput = pending,
                savedUriString = state.savedDestinationUri,
                exportError = state.exportError,
                onSaveCopy = onSaveCopy,
                onOpenInQuire = onOpenSaved,
                onShareSaved = onShareSaved,
                onDiscard = onDiscardPending,
                onCreateAnother = onAddPage,
                modifier = Modifier.padding(16.dp),
            )
        } else if (state.savedDestinationUri != null) {
            val savedUri = state.savedDestinationUri
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Scanned PDF saved.",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onShareSaved(savedUri) }) { Text("Share") }
                        Button(onClick = { onOpenSaved(savedUri) }) { Text("Open") }
                    }
                }
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 150.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f),
        ) {
            itemsIndexed(items = state.scannedPages, key = { _, item -> item.id }) { index, item ->
                ScannedPageCard(
                    index = index,
                    total = state.scannedPages.size,
                    item = item,
                    dispatchers = dispatchers,
                    onMoveEarlier = { onMoveEarlier(index) },
                    onMoveLater = { onMoveLater(index) },
                    onRemove = { onRemovePage(item.id) },
                )
            }
        }

        Surface(tonalElevation = 2.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onAddPage,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Outlined.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Scan Next")
                }
                Button(
                    onClick = onCreatePdf,
                    enabled = state.scannedPages.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text("Create PDF (${state.scannedPages.size})")
                }
            }
        }
    }
}

@Composable
private fun ScannedPageCard(
    index: Int,
    total: Int,
    item: ScannedPageItem,
    dispatchers: QuireDispatchers,
    onMoveEarlier: () -> Unit,
    onMoveLater: () -> Unit,
    onRemove: () -> Unit,
) {
    val thumb by produceState<Bitmap?>(initialValue = null, item.processedFile) {
        value = withContext(dispatchers.io) {
            PlatformImageDecoder.decodeFileSoftwareBitmap(
                file = item.processedFile,
                maxEdgePx = 512,
            )
        }
    }

    Card(shape = RoundedCornerShape(12.dp)) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f / 1.414f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = thumb
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Scanned page ${index + 1}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp),
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                ) {
                    Text(
                        text = "${index + 1}",
                        style = QuireMonoTextStyle,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = onMoveEarlier, enabled = index > 0, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Move earlier")
                }
                IconButton(onClick = onMoveLater, enabled = index < total - 1, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "Move later")
                }
                IconButton(onClick = onRemove, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove scanned page")
                }
            }
        }
    }
}
