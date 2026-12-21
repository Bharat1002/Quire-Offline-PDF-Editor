package com.quire.pdf.feature.tools.scanner

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.ImageToPdfItem
import com.quire.pdf.core.model.ImagesToPdfRequest
import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.PageMargin
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPageSize
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.RotationDegrees
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class ScanSessionStage {
    CAPTURE,
    ADJUST_CORNERS,
    REVIEW_TRAY,
}

data class ScannedPageItem(
    val id: String = UUID.randomUUID().toString(),
    val processedFile: File,
    val filter: ScanFilter,
    val rotation: RotationDegrees,
) {
    val fileUriString: String get() = Uri.fromFile(processedFile).toString()
}

data class PendingRawCapture(
    val sourceUri: Uri,
    val ownsTempFile: File? = null,
    val corners: QuadCorners = QuadCorners(),
    val filter: ScanFilter = ScanFilter.MAGIC_COLOR,
    val rotation: RotationDegrees = RotationDegrees.DEG_0,
)

data class DocumentScannerUiState(
    val stage: ScanSessionStage = ScanSessionStage.CAPTURE,
    val flashEnabled: Boolean = false,
    val activeCapture: PendingRawCapture? = null,
    val scannedPages: List<ScannedPageItem> = emptyList(),
    val isProcessingPage: Boolean = false,
    val activeProgress: PdfOperationProgress? = null,
    val activeOperationTitle: String = "",
    val pendingOutput: PendingPdfOutput? = null,
    val savedDestinationUri: String? = null,
    val exportError: PdfError? = null,
    val error: PdfError? = null,
) {
    val hasUnsavedWork: Boolean
        get() = scannedPages.isNotEmpty() || pendingOutput != null || activeCapture != null
}

class DocumentScannerViewModel(
    private val processor: DocumentScanImageProcessor,
    private val mutationEngine: PdfMutationEngine,
    private val stagingStore: StagingAndPendingStore,
    private val dispatchers: QuireDispatchers,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DocumentScannerUiState())
    val uiState: StateFlow<DocumentScannerUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private val trackedScratchFiles = mutableSetOf<File>()

    fun toggleFlash() {
        _uiState.update { it.copy(flashEnabled = !it.flashEnabled) }
    }

    fun onPhotoCaptured(file: File) {
        trackedScratchFiles += file
        _uiState.update {
            it.copy(
                stage = ScanSessionStage.ADJUST_CORNERS,
                activeCapture = PendingRawCapture(
                    sourceUri = Uri.fromFile(file),
                    ownsTempFile = file,
                ),
                error = null,
            )
        }
    }

    fun onExternalPhotoPicked(uri: Uri) {
        _uiState.update {
            it.copy(
                stage = ScanSessionStage.ADJUST_CORNERS,
                activeCapture = PendingRawCapture(
                    sourceUri = uri,
                    ownsTempFile = null,
                ),
                error = null,
            )
        }
    }

    fun updateCorner(cornerIndex: Int, point: NormalizedPoint) {
        val clamped = point.clamped()
        _uiState.update { state ->
            val cap = state.activeCapture ?: return@update state
            val c = cap.corners
            val updated = when (cornerIndex) {
                0 -> c.copy(topLeft = clamped)
                1 -> c.copy(topRight = clamped)
                2 -> c.copy(bottomRight = clamped)
                3 -> c.copy(bottomLeft = clamped)
                else -> c
            }
            state.copy(activeCapture = cap.copy(corners = updated))
        }
    }

    fun resetCornersFullFrame() {
        _uiState.update { state ->
            val cap = state.activeCapture ?: return@update state
            state.copy(activeCapture = cap.copy(corners = QuadCorners.FullFrame))
        }
    }

    fun selectFilter(filter: ScanFilter) {
        _uiState.update { state ->
            val cap = state.activeCapture ?: return@update state
            state.copy(activeCapture = cap.copy(filter = filter))
        }
    }

    fun rotateActiveCaptureCw() {
        _uiState.update { state ->
            val cap = state.activeCapture ?: return@update state
            state.copy(activeCapture = cap.copy(rotation = cap.rotation.rotatedCw()))
        }
    }

    fun discardActiveCapture() {
        val owned = _uiState.value.activeCapture?.ownsTempFile
        if (owned != null) {
            processor.deleteScratchFiles(listOf(owned))
            trackedScratchFiles -= owned
        }
        _uiState.update { state ->
            state.copy(
                activeCapture = null,
                stage = if (state.scannedPages.isEmpty()) ScanSessionStage.CAPTURE else ScanSessionStage.REVIEW_TRAY,
            )
        }
    }

    fun confirmActiveCapture() {
        val capture = _uiState.value.activeCapture ?: return
        if (_uiState.value.isProcessingPage) return

        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _uiState.update { it.copy(isProcessingPage = true, error = null) }
            val processed = try {
                processor.processScanToFile(
                    sourceUri = capture.sourceUri,
                    corners = capture.corners,
                    filter = capture.filter,
                    rotation = capture.rotation,
                )
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(isProcessingPage = false) }
                throw ce
            }

            if (processed == null) {
                _uiState.update {
                    it.copy(
                        isProcessingPage = false,
                        error = PdfError.Unknown("Could not process scanned page. Please try capturing again."),
                    )
                }
                return@launch
            }

            trackedScratchFiles += processed
            capture.ownsTempFile?.let { raw ->
                processor.deleteScratchFiles(listOf(raw))
                trackedScratchFiles -= raw
            }

            val pageItem = ScannedPageItem(
                processedFile = processed,
                filter = capture.filter,
                rotation = capture.rotation,
            )
            _uiState.update { state ->
                state.copy(
                    isProcessingPage = false,
                    activeCapture = null,
                    scannedPages = state.scannedPages + pageItem,
                    stage = ScanSessionStage.REVIEW_TRAY,
                    pendingOutput = null,
                    savedDestinationUri = null,
                    exportError = null,
                )
            }
        }
    }

    fun openCaptureForNextPage() {
        _uiState.update { it.copy(stage = ScanSessionStage.CAPTURE, error = null) }
    }

    fun openReviewTray() {
        if (_uiState.value.scannedPages.isEmpty()) return
        _uiState.update { it.copy(stage = ScanSessionStage.REVIEW_TRAY) }
    }

    fun movePageEarlier(index: Int) {
        _uiState.update { state ->
            if (index <= 0 || index >= state.scannedPages.size) return@update state
            val list = state.scannedPages.toMutableList()
            val item = list.removeAt(index)
            list.add(index - 1, item)
            state.copy(scannedPages = list, pendingOutput = null)
        }
    }

    fun movePageLater(index: Int) {
        _uiState.update { state ->
            if (index < 0 || index >= state.scannedPages.lastIndex) return@update state
            val list = state.scannedPages.toMutableList()
            val item = list.removeAt(index)
            list.add(index + 1, item)
            state.copy(scannedPages = list, pendingOutput = null)
        }
    }

    fun removePage(id: String) {
        val target = _uiState.value.scannedPages.firstOrNull { it.id == id } ?: return
        processor.deleteScratchFiles(listOf(target.processedFile))
        trackedScratchFiles -= target.processedFile
        _uiState.update { state ->
            val updated = state.scannedPages.filterNot { it.id == id }
            state.copy(
                scannedPages = updated,
                stage = if (updated.isEmpty()) ScanSessionStage.CAPTURE else state.stage,
                pendingOutput = null,
            )
        }
    }

    fun buildScannedPdf(suggestedFileName: String = "Quire_Scan.pdf") {
        val pages = _uiState.value.scannedPages
        if (pages.isEmpty()) return

        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeOperationTitle = "Creating Scanned PDF…",
                    activeProgress = PdfOperationProgress(PdfOperationStage.PREPARING),
                    error = null,
                    exportError = null,
                    savedDestinationUri = null,
                )
            }

            val request = ImagesToPdfRequest(
                items = pages.map { ImageToPdfItem(uriString = it.fileUriString) },
                pageSize = PdfPageSize.A4,
                margin = PageMargin.SMALL,
                jpegQuality = 85,
                suggestedFileName = suggestedFileName,
            )

            val result = try {
                mutationEngine.createFromImages(request) { progress ->
                    _uiState.update { it.copy(activeProgress = progress) }
                }
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(activeProgress = null) }
                throw ce
            }

            when (result) {
                is QuireResult.Success -> {
                    _uiState.update {
                        it.copy(
                            activeProgress = null,
                            pendingOutput = result.data,
                            exportError = null,
                        )
                    }
                }
                is QuireResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            activeProgress = null,
                            error = result.error,
                        )
                    }
                }
            }
        }
    }

    fun exportPendingToUri(destinationUri: Uri) {
        val pending = _uiState.value.pendingOutput ?: return
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeOperationTitle = "Saving Scanned PDF…",
                    activeProgress = PdfOperationProgress(PdfOperationStage.EXPORTING),
                    exportError = null,
                )
            }
            val result = try {
                stagingStore.exportPendingToUri(pending.id, destinationUri) { progress ->
                    _uiState.update { it.copy(activeProgress = progress) }
                }
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(activeProgress = null) }
                throw ce
            }

            when (result) {
                is QuireResult.Success -> {
                    cleanupAllScratchFiles()
                    _uiState.update {
                        it.copy(
                            activeProgress = null,
                            pendingOutput = null,
                            savedDestinationUri = destinationUri.toString(),
                            exportError = null,
                        )
                    }
                }
                is QuireResult.Failure -> {
                    // ADR-004: retain durable pending output for retry!
                    _uiState.update {
                        it.copy(
                            activeProgress = null,
                            exportError = result.error,
                        )
                    }
                }
            }
        }
    }

    fun cancelActiveOperation() {
        activeJob?.cancel()
        activeJob = null
        _uiState.update { it.copy(activeProgress = null, isProcessingPage = false) }
    }

    fun discardPendingOutput() {
        val pending = _uiState.value.pendingOutput ?: return
        viewModelScope.launch(dispatchers.io) {
            runCatching { stagingStore.discardPending(pending.id) }
        }
        _uiState.update { it.copy(pendingOutput = null, exportError = null) }
    }

    fun onCaptureError(safeMessage: String) {
        _uiState.update { it.copy(error = PdfError.Unknown(safeMessage)) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun cleanupAllScratchFiles() {
        val snapshot = trackedScratchFiles.toList()
        trackedScratchFiles.clear()
        processor.deleteScratchFiles(snapshot)
    }

    override fun onCleared() {
        super.onCleared()
        activeJob?.cancel()
        cleanupAllScratchFiles()
    }

    companion object {
        fun factory(
            processor: DocumentScanImageProcessor,
            mutationEngine: PdfMutationEngine,
            stagingStore: StagingAndPendingStore,
            dispatchers: QuireDispatchers,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(DocumentScannerViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return DocumentScannerViewModel(
                    processor = processor,
                    mutationEngine = mutationEngine,
                    stagingStore = stagingStore,
                    dispatchers = dispatchers,
                ) as T
            }
        }
    }
}
