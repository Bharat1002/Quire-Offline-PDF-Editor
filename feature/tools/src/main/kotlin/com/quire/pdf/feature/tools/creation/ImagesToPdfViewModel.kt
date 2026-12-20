package com.quire.pdf.feature.tools.creation

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.ImageToPdfItem
import com.quire.pdf.core.model.ImagesToPdfRequest
import com.quire.pdf.core.model.NormalizedRect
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
import java.util.UUID

const val MAX_IMAGES_TO_PDF: Int = 50
const val MIN_JPEG_QUALITY: Int = 50
const val MAX_JPEG_QUALITY: Int = 95
const val DEFAULT_JPEG_QUALITY: Int = 82

data class StagedImageItem(
    val id: String,
    val uriString: String,
    val rotation: RotationDegrees = RotationDegrees.DEG_0,
    val cropNormalized: NormalizedRect? = null,
) {
    fun toRequestItem(): ImageToPdfItem = ImageToPdfItem(
        uriString = uriString,
        rotation = rotation,
        cropNormalized = cropNormalized?.clamped(),
    )
}

data class ImagesToPdfUiState(
    val items: List<StagedImageItem> = emptyList(),
    val pageSize: PdfPageSize = PdfPageSize.A4,
    val margin: PageMargin = PageMargin.SMALL,
    val jpegQuality: Int = DEFAULT_JPEG_QUALITY,
    val suggestedFileName: String = DEFAULT_IMAGES_PDF_NAME,
    val skippedUnsupportedCount: Int = 0,
    val limitNotice: String? = null,
    val isGenerating: Boolean = false,
    val isExporting: Boolean = false,
    val progress: PdfOperationProgress? = null,
    val pendingOutput: PendingPdfOutput? = null,
    val savedUriString: String? = null,
    val error: PdfError? = null,
    val exportError: PdfError? = null,
) {
    val canGenerate: Boolean
        get() = items.isNotEmpty() && !isGenerating && !isExporting

    val remainingSlots: Int
        get() = (MAX_IMAGES_TO_PDF - items.size).coerceAtLeast(0)

    val hasUnsavedPendingOutput: Boolean
        get() = pendingOutput != null && savedUriString.isNullOrBlank()

    companion object {
        const val DEFAULT_IMAGES_PDF_NAME: String = "Quire_Images.pdf"
    }
}

class ImagesToPdfViewModel(
    private val mutationEngine: PdfMutationEngine,
    private val stagingStore: StagingAndPendingStore,
    private val dispatchers: QuireDispatchers,
    initialImageUris: List<String> = emptyList(),
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {

    private val _uiState = MutableStateFlow(ImagesToPdfUiState())
    val uiState: StateFlow<ImagesToPdfUiState> = _uiState.asStateFlow()

    private var activeOperationJob: Job? = null

    init {
        if (initialImageUris.isNotEmpty()) {
            addImageUris(initialImageUris)
        }
    }

    fun addImageUris(uris: List<String>) {
        val cleaned = uris.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return

        discardStaleUnsavedPendingIfPresent()

        _uiState.update { current ->
            val available = (MAX_IMAGES_TO_PDF - current.items.size).coerceAtLeast(0)
            if (available == 0) {
                return@update current.copy(
                    limitNotice = "You can include up to $MAX_IMAGES_TO_PDF images per PDF.",
                )
            }
            val accepted = cleaned.take(available).map { uri ->
                StagedImageItem(
                    id = idGenerator(),
                    uriString = uri,
                )
            }
            val truncatedCount = (cleaned.size - accepted.size).coerceAtLeast(0)
            val notice = if (truncatedCount > 0) {
                "Added ${accepted.size} images. $truncatedCount skipped due to the $MAX_IMAGES_TO_PDF-image limit."
            } else {
                null
            }
            current.copy(
                items = current.items + accepted,
                limitNotice = notice,
                pendingOutput = null,
                savedUriString = null,
                error = null,
                exportError = null,
            )
        }
    }

    fun markImageUnreadable(itemId: String) {
        _uiState.update { current ->
            val exists = current.items.any { it.id == itemId }
            if (!exists) return@update current
            current.copy(
                items = current.items.filterNot { it.id == itemId },
                skippedUnsupportedCount = current.skippedUnsupportedCount + 1,
            )
        }
    }

    fun dismissSkippedNotice() {
        _uiState.update { it.copy(skippedUnsupportedCount = 0) }
    }

    fun dismissLimitNotice() {
        _uiState.update { it.copy(limitNotice = null) }
    }

    fun moveImage(fromIndex: Int, toIndex: Int) {
        _uiState.update { current ->
            if (fromIndex !in current.items.indices || toIndex !in current.items.indices || fromIndex == toIndex) {
                return@update current
            }
            val mutable = current.items.toMutableList()
            val moved = mutable.removeAt(fromIndex)
            mutable.add(toIndex, moved)
            current.copy(items = mutable, error = null)
        }
    }

    fun moveImageUp(index: Int) {
        moveImage(index, index - 1)
    }

    fun moveImageDown(index: Int) {
        moveImage(index, index + 1)
    }

    fun rotateImageCw(index: Int) {
        _uiState.update { current ->
            if (index !in current.items.indices) return@update current
            val updated = current.items.mapIndexed { idx, item ->
                if (idx == index) item.copy(rotation = item.rotation.rotatedCw()) else item
            }
            current.copy(items = updated, error = null)
        }
    }

    fun updateImageCrop(index: Int, crop: NormalizedRect?) {
        _uiState.update { current ->
            if (index !in current.items.indices) return@update current
            val sanitizedCrop = crop?.clamped()?.takeIf { rect ->
                rect.width >= MIN_CROP_DIMENSION && rect.height >= MIN_CROP_DIMENSION
            }
            val updated = current.items.mapIndexed { idx, item ->
                if (idx == index) item.copy(cropNormalized = sanitizedCrop) else item
            }
            current.copy(items = updated, error = null)
        }
    }

    fun removeImage(index: Int) {
        _uiState.update { current ->
            if (index !in current.items.indices) return@update current
            val updated = current.items.toMutableList().apply { removeAt(index) }
            current.copy(items = updated, error = null)
        }
    }

    fun setPageSize(pageSize: PdfPageSize) {
        _uiState.update { it.copy(pageSize = pageSize) }
    }

    fun setMargin(margin: PageMargin) {
        _uiState.update { it.copy(margin = margin) }
    }

    fun setJpegQuality(quality: Int) {
        val clamped = quality.coerceIn(MIN_JPEG_QUALITY, MAX_JPEG_QUALITY)
        _uiState.update { it.copy(jpegQuality = clamped) }
    }

    fun setSuggestedFileName(name: String) {
        _uiState.update { it.copy(suggestedFileName = name) }
    }

    fun generatePdf() {
        val snapshot = _uiState.value
        if (snapshot.isGenerating || snapshot.isExporting) return

        if (snapshot.items.isEmpty()) {
            _uiState.update {
                it.copy(error = PdfError.Unknown("Add at least one image to create a PDF."))
            }
            return
        }

        discardStaleUnsavedPendingIfPresent()

        val request = ImagesToPdfRequest(
            items = snapshot.items.map { it.toRequestItem() },
            pageSize = snapshot.pageSize,
            margin = snapshot.margin,
            jpegQuality = snapshot.jpegQuality.coerceIn(MIN_JPEG_QUALITY, MAX_JPEG_QUALITY),
            suggestedFileName = sanitizeSuggestedPdfFileName(
                rawName = snapshot.suggestedFileName,
                fallback = ImagesToPdfUiState.DEFAULT_IMAGES_PDF_NAME,
            ),
        )

        activeOperationJob?.cancel()
        _uiState.update {
            it.copy(
                isGenerating = true,
                progress = PdfOperationProgress(
                    stage = PdfOperationStage.PREPARING,
                    completed = 0L,
                    total = request.items.size.toLong(),
                ),
                pendingOutput = null,
                savedUriString = null,
                error = null,
                exportError = null,
            )
        }

        activeOperationJob = viewModelScope.launch(dispatchers.io) {
            try {
                val result = mutationEngine.createFromImages(request) { progress ->
                    _uiState.update { state ->
                        if (state.isGenerating) state.copy(progress = progress) else state
                    }
                }
                when (result) {
                    is QuireResult.Success -> {
                        _uiState.update {
                            it.copy(
                                isGenerating = false,
                                progress = null,
                                pendingOutput = result.data,
                                savedUriString = null,
                                error = null,
                                exportError = null,
                            )
                        }
                    }
                    is QuireResult.Failure -> {
                        _uiState.update {
                            it.copy(
                                isGenerating = false,
                                progress = null,
                                error = result.error,
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        progress = null,
                        error = PdfError.Cancelled,
                    )
                }
                throw ce
            }
        }
    }

    fun exportPendingToUri(destinationUri: Uri) {
        val snapshot = _uiState.value
        val pending = snapshot.pendingOutput ?: return
        if (snapshot.isGenerating || snapshot.isExporting) return

        activeOperationJob?.cancel()
        _uiState.update {
            it.copy(
                isExporting = true,
                progress = PdfOperationProgress(stage = PdfOperationStage.EXPORTING),
                exportError = null,
            )
        }

        activeOperationJob = viewModelScope.launch(dispatchers.io) {
            try {
                val result = stagingStore.exportPendingToUri(
                    pendingId = pending.id,
                    destinationUri = destinationUri,
                ) { progress ->
                    _uiState.update { state ->
                        if (state.isExporting) state.copy(progress = progress) else state
                    }
                }
                when (result) {
                    is QuireResult.Success -> {
                        _uiState.update {
                            it.copy(
                                isExporting = false,
                                progress = null,
                                savedUriString = destinationUri.toString(),
                                exportError = null,
                            )
                        }
                    }
                    is QuireResult.Failure -> {
                        // Retain pendingOutput so user can retry saving without regenerating.
                        _uiState.update {
                            it.copy(
                                isExporting = false,
                                progress = null,
                                exportError = result.error,
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                // Retain pendingOutput on export cancellation for retry/discard.
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        progress = null,
                        exportError = PdfError.Cancelled,
                    )
                }
                throw ce
            }
        }
    }

    fun cancelOperation() {
        val wasGenerating = _uiState.value.isGenerating
        val wasExporting = _uiState.value.isExporting
        if (!wasGenerating && !wasExporting) return

        activeOperationJob?.cancel()
        activeOperationJob = null

        _uiState.update {
            it.copy(
                isGenerating = false,
                isExporting = false,
                progress = null,
                error = if (wasGenerating) PdfError.Cancelled else it.error,
                exportError = if (wasExporting) PdfError.Cancelled else it.exportError,
            )
        }
    }

    fun discardPendingOutput() {
        val pending = _uiState.value.pendingOutput
        val wasSaved = !_uiState.value.savedUriString.isNullOrBlank()
        _uiState.update {
            it.copy(
                pendingOutput = null,
                savedUriString = null,
                error = null,
                exportError = null,
            )
        }
        if (pending != null && !wasSaved) {
            viewModelScope.launch(dispatchers.io) {
                stagingStore.discardPending(pending.id)
            }
        }
    }

    fun returnToEditing() {
        discardPendingOutput()
    }

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    fun dismissExportError() {
        _uiState.update { it.copy(exportError = null) }
    }

    private fun discardStaleUnsavedPendingIfPresent() {
        val current = _uiState.value
        val stale = current.pendingOutput
        if (stale != null && current.savedUriString.isNullOrBlank()) {
            viewModelScope.launch(dispatchers.io) {
                stagingStore.discardPending(stale.id)
            }
        }
    }

    override fun onCleared() {
        activeOperationJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val MIN_CROP_DIMENSION: Float = 0.05f
    }
}

class ImagesToPdfViewModelFactory(
    private val mutationEngine: PdfMutationEngine,
    private val stagingStore: StagingAndPendingStore,
    private val dispatchers: QuireDispatchers,
    private val initialImageUris: List<String> = emptyList(),
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(ImagesToPdfViewModel::class.java)) {
            "Unknown ViewModel class: ${modelClass.name}"
        }
        return ImagesToPdfViewModel(
            mutationEngine = mutationEngine,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
            initialImageUris = initialImageUris,
        ) as T
    }
}

internal fun sanitizeSuggestedPdfFileName(rawName: String, fallback: String): String {
    val cleaned = rawName
        .trim()
        .replace(Regex("""[/\\:*?"<>|\r\n]"""), "")
        .replace(Regex("""\s+"""), "_")
        .take(48)
        .trim('_', '.')
    if (cleaned.isEmpty()) return fallback
    return if (cleaned.endsWith(".pdf", ignoreCase = true)) cleaned else "$cleaned.pdf"
}
