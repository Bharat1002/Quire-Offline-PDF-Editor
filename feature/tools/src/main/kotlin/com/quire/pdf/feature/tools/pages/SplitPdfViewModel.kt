package com.quire.pdf.feature.tools.pages

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.pdfengine.PageRangeParser
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.ui.util.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Abstraction for creating a child PDF document inside a user-chosen SAF directory tree URI
 * (`ActivityResultContracts.OpenDocumentTree`).
 */
fun interface SafTreeDocumentCreator {
    fun createPdfDocument(treeUri: Uri, fileName: String): Uri?
}

/**
 * Pure Android SDK (`DocumentsContract`) implementation equivalent to
 * `DocumentFile.fromTreeUri(context, treeUri)?.createFile("application/pdf", fileName)`.
 */
class DocumentsContractTreeCreator(
    context: Context,
) : SafTreeDocumentCreator {
    private val appContext = context.applicationContext

    override fun createPdfDocument(treeUri: Uri, fileName: String): Uri? = try {
        val treeDocId = if (DocumentsContract.isDocumentUri(appContext, treeUri)) {
            DocumentsContract.getDocumentId(treeUri)
        } else {
            DocumentsContract.getTreeDocumentId(treeUri)
        }
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val safeName = fileName.ifBlank { "Quire_Split.pdf" }
        DocumentsContract.createDocument(
            appContext.contentResolver,
            parentDocUri,
            PDF_MIME_TYPE,
            safeName,
        )
    } catch (_: Throwable) {
        null
    }

    companion object {
        private const val PDF_MIME_TYPE: String = "application/pdf"
    }
}

enum class SplitMode {
    CUSTOM_RANGES,
    SPLIT_EVERY_N,
}

data class SplitPartPreview(
    val partNumber: Int,
    val pageIndices: List<Int>,
    val rangeSummary: String,
    val outputFileName: String,
)

data class SplitPasswordPrompt(
    val documentName: String?,
    val errorMessage: String? = null,
    val isSubmitting: Boolean = false,
)

data class SplitExportedFile(
    val fileName: String,
    val destinationUriString: String,
    val byteSize: Long,
    val pageCount: Int,
)

data class SplitFileExportFailure(
    val pending: PendingPdfOutput,
    val error: PdfError,
)

data class SplitExportBatchState(
    val batchId: String,
    val remainingPending: List<PendingPdfOutput> = emptyList(),
    val exportedFiles: List<SplitExportedFile> = emptyList(),
    val failedExports: List<SplitFileExportFailure> = emptyList(),
    val warnings: List<String> = emptyList(),
    val hasAttemptedExport: Boolean = false,
) {
    val isComplete: Boolean
        get() = remainingPending.isEmpty() && exportedFiles.isNotEmpty()
    val hasPartialOrFullFailure: Boolean
        get() = hasAttemptedExport && remainingPending.isNotEmpty()
}

data class SplitSnackbarMessage(
    val id: Long,
    val text: String,
)

data class SplitPdfUiState(
    val sourceUriString: String? = null,
    val sourceDisplayName: String = "",
    val sourceFileSizeBytes: Long? = null,
    val totalPages: Int = 0,
    val isLoadingSource: Boolean = false,
    val loadError: PdfError? = null,
    val passwordPrompt: SplitPasswordPrompt? = null,
    val mode: SplitMode = SplitMode.CUSTOM_RANGES,
    val customRangeExpression: String = "",
    val hasEditedRangeExpression: Boolean = false,
    val rangeValidationError: String? = null,
    val everyNPages: Int = 1,
    val previewParts: List<SplitPartPreview> = emptyList(),
    val activeProgress: PdfOperationProgress? = null,
    val activeOperationTitle: String = "",
    val exportBatch: SplitExportBatchState? = null,
    val snackbarMessage: SplitSnackbarMessage? = null,
) {
    val hasLoadedSource: Boolean
        get() = sourceUriString != null && totalPages > 0 && !isLoadingSource && loadError == null
    val isBusy: Boolean
        get() = activeProgress != null || isLoadingSource
    val canSplit: Boolean
        get() = hasLoadedSource && !isBusy && previewParts.isNotEmpty() &&
            (mode != SplitMode.CUSTOM_RANGES || rangeValidationError == null)
}

/**
 * Formats 0-based page indices into a compact 1-based human label (`p. 5`, `pp. 1–3`, `pp. 1–2, 5`).
 */
fun formatPageGroupSummary(pageIndices: List<Int>): String {
    if (pageIndices.isEmpty()) return ""
    if (pageIndices.size == 1) return "p. ${pageIndices[0] + 1}"

    val segments = mutableListOf<String>()
    var runStart = pageIndices[0]
    var runEnd = pageIndices[0]

    for (i in 1 until pageIndices.size) {
        val current = pageIndices[i]
        if (current == runEnd + 1) {
            runEnd = current
        } else {
            segments += formatRun(runStart, runEnd)
            runStart = current
            runEnd = current
        }
    }
    segments += formatRun(runStart, runEnd)
    return "pp. ${segments.joinToString(", ")}"
}

private fun formatRun(startZeroBased: Int, endZeroBased: Int): String =
    if (startZeroBased == endZeroBased) {
        "${startZeroBased + 1}"
    } else {
        "${startZeroBased + 1}–${endZeroBased + 1}"
    }

class SplitPdfViewModel(
    initialUriString: String?,
    private val sourceResolver: PdfSourceResolver,
    private val readEngine: PdfReadEngine,
    private val mutationEngine: PdfMutationEngine,
    private val pageRangeParser: PageRangeParser,
    private val stagingStore: StagingAndPendingStore,
    private val safUriHelper: SafUriHelper,
    private val treeDocumentCreator: SafTreeDocumentCreator,
    private val dispatchers: QuireDispatchers,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SplitPdfUiState(sourceUriString = initialUriString))
    val uiState: StateFlow<SplitPdfUiState> = _uiState.asStateFlow()

    private var activePassword: PdfPassword? = null
    private var inspectJob: Job? = null
    private var activeOperationJob: Job? = null
    private var nextSnackbarId: Long = 1L
    private var nextBatchSeq: Long = 1L

    init {
        if (!initialUriString.isNullOrBlank()) {
            selectSourceDocument(Uri.parse(initialUriString))
        }
    }

    fun selectSourceDocument(uri: Uri) {
        activePassword?.clear()
        activePassword = null
        inspectSource(uri = uri, password = null)
    }

    fun retryLoadSource() {
        val uriStr = _uiState.value.sourceUriString ?: return
        val pwdCopy = activePassword?.let { PdfPassword(it.asCharArrayCopy()) }
        inspectSource(uri = Uri.parse(uriStr), password = pwdCopy)
    }

    fun submitPassword(password: PdfPassword) {
        val uriStr = _uiState.value.sourceUriString ?: run {
            password.clear()
            return
        }
        _uiState.update { state ->
            state.copy(
                passwordPrompt = state.passwordPrompt?.copy(
                    errorMessage = null,
                    isSubmitting = true,
                ),
            )
        }
        inspectSource(uri = Uri.parse(uriStr), password = password)
    }

    fun dismissPasswordPrompt() {
        _uiState.update { state ->
            state.copy(
                passwordPrompt = null,
                isLoadingSource = false,
                loadError = if (state.totalPages == 0) {
                    PdfError.PasswordRequired(state.sourceDisplayName.ifBlank { null })
                } else {
                    state.loadError
                },
            )
        }
    }

    private fun inspectSource(uri: Uri, password: PdfPassword?) {
        inspectJob?.cancel()
        inspectJob = viewModelScope.launch {
            val uriString = uri.toString()
            val queriedName = withContext(dispatchers.io) { safUriHelper.queryDisplayName(uri) }
            val queriedSize = withContext(dispatchers.io) { safUriHelper.queryFileSizeBytes(uri) }

            _uiState.update {
                it.copy(
                    sourceUriString = uriString,
                    sourceDisplayName = queriedName,
                    sourceFileSizeBytes = queriedSize,
                    isLoadingSource = true,
                    loadError = null,
                    exportBatch = null,
                )
            }

            try {
                val resolvedResult = withContext(dispatchers.io) {
                    sourceResolver.resolveSeekable(uri)
                }
                when (resolvedResult) {
                    is QuireResult.Failure -> {
                        password?.clear()
                        _uiState.update {
                            it.copy(
                                isLoadingSource = false,
                                loadError = resolvedResult.error,
                                passwordPrompt = null,
                            )
                        }
                    }

                    is QuireResult.Success -> {
                        val sessionResult = resolvedResult.data.use { source ->
                            val resolvedName = source.displayName.ifBlank { queriedName }
                            val resolvedSize = source.byteSize ?: queriedSize
                            val result = withContext(dispatchers.io) {
                                readEngine.openSession(source, password)
                            }
                            Triple(resolvedName, resolvedSize, result)
                        }

                        val (displayName, fileSize, openResult) = sessionResult
                        when (openResult) {
                            is QuireResult.Success -> {
                                val pageCount = openResult.data.use { it.info.pageCount.coerceAtLeast(0) }
                                if (password != null) {
                                    activePassword?.clear()
                                    activePassword = password
                                }
                                _uiState.update { state ->
                                    val clampedN = state.everyNPages.coerceIn(1, pageCount.coerceAtLeast(1))
                                    val updated = state.copy(
                                        sourceDisplayName = displayName,
                                        sourceFileSizeBytes = fileSize,
                                        totalPages = pageCount,
                                        isLoadingSource = false,
                                        loadError = null,
                                        passwordPrompt = null,
                                        everyNPages = clampedN,
                                        customRangeExpression = "",
                                        hasEditedRangeExpression = false,
                                        rangeValidationError = null,
                                    )
                                    recalculatePreview(updated)
                                }
                            }

                            is QuireResult.Failure -> {
                                password?.clear()
                                when (val err = openResult.error) {
                                    is PdfError.PasswordRequired -> {
                                        _uiState.update {
                                            it.copy(
                                                sourceDisplayName = displayName,
                                                sourceFileSizeBytes = fileSize,
                                                isLoadingSource = false,
                                                passwordPrompt = SplitPasswordPrompt(
                                                    documentName = err.safeDisplayName ?: displayName,
                                                    errorMessage = null,
                                                    isSubmitting = false,
                                                ),
                                            )
                                        }
                                    }

                                    PdfError.InvalidPassword -> {
                                        _uiState.update {
                                            it.copy(
                                                sourceDisplayName = displayName,
                                                sourceFileSizeBytes = fileSize,
                                                isLoadingSource = false,
                                                passwordPrompt = SplitPasswordPrompt(
                                                    documentName = displayName,
                                                    errorMessage = err.toUserMessage(),
                                                    isSubmitting = false,
                                                ),
                                            )
                                        }
                                    }

                                    else -> {
                                        _uiState.update {
                                            it.copy(
                                                sourceDisplayName = displayName,
                                                sourceFileSizeBytes = fileSize,
                                                isLoadingSource = false,
                                                loadError = err,
                                                passwordPrompt = null,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                password?.clear()
                throw ce
            }
        }
    }

    fun selectMode(mode: SplitMode) {
        _uiState.update { state ->
            recalculatePreview(state.copy(mode = mode))
        }
    }

    fun updateCustomRangeExpression(expression: String) {
        _uiState.update { state ->
            recalculatePreview(
                state.copy(
                    customRangeExpression = expression,
                    hasEditedRangeExpression = true,
                ),
            )
        }
    }

    fun setEveryNPages(chunkSize: Int) {
        _uiState.update { state ->
            val maxN = state.totalPages.coerceAtLeast(1)
            val clamped = chunkSize.coerceIn(1, maxN)
            recalculatePreview(state.copy(everyNPages = clamped))
        }
    }

    fun incrementEveryNPages() {
        setEveryNPages(_uiState.value.everyNPages + 1)
    }

    fun decrementEveryNPages() {
        setEveryNPages(_uiState.value.everyNPages - 1)
    }

    fun startSplit() {
        val state = _uiState.value
        val uriString = state.sourceUriString ?: return
        if (!state.canSplit || activeOperationJob?.isActive == true) return

        val pageGroups = state.previewParts.map { it.pageIndices }
        if (pageGroups.isEmpty()) return
        val baseName = stripPdfExtension(state.sourceDisplayName)

        activeOperationJob?.cancel()
        activeOperationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeOperationTitle = "Splitting into ${pageGroups.size} PDFs",
                    activeProgress = PdfOperationProgress(PdfOperationStage.PREPARING),
                    exportBatch = null,
                )
            }
            val passwordCopy = activePassword?.let { PdfPassword(it.asCharArrayCopy()) }
            try {
                val result = mutationEngine.split(
                    sourceUri = Uri.parse(uriString),
                    pageGroups = pageGroups,
                    baseFileName = baseName,
                    password = passwordCopy,
                    onProgress = { progress ->
                        _uiState.update { it.copy(activeProgress = progress) }
                    },
                )
                when (result) {
                    is QuireResult.Success -> {
                        val outputs = result.data
                        val allWarnings = (result.warnings + outputs.flatMap { it.warnings }).distinct()
                        _uiState.update {
                            it.copy(
                                activeProgress = null,
                                exportBatch = SplitExportBatchState(
                                    batchId = "batch_${nextBatchSeq++}",
                                    remainingPending = outputs,
                                    exportedFiles = emptyList(),
                                    failedExports = emptyList(),
                                    warnings = allWarnings,
                                    hasAttemptedExport = false,
                                ),
                            )
                        }
                    }

                    is QuireResult.Failure -> {
                        _uiState.update {
                            it.copy(
                                activeProgress = null,
                                snackbarMessage = nextSnackbar(result.error.toUserMessage()),
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        activeProgress = null,
                        snackbarMessage = nextSnackbar(PdfError.Cancelled.toUserMessage()),
                    )
                }
            } finally {
                passwordCopy?.clear()
            }
        }
    }

    /**
     * Exports every remaining [PendingPdfOutput] in the current split batch into the user-chosen
     * SAF folder (`OpenDocumentTree`). Reports honest per-file partial failure and retains any
     * failed pending outputs locally so the user can retry or discard them.
     */
    fun exportPendingToFolder(treeUri: Uri) {
        val batch = _uiState.value.exportBatch ?: return
        if (batch.remainingPending.isEmpty() || activeOperationJob?.isActive == true) return

        val itemsToExport = batch.remainingPending
        activeOperationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeOperationTitle = "Saving ${itemsToExport.size} split PDFs",
                    activeProgress = PdfOperationProgress(
                        stage = PdfOperationStage.EXPORTING,
                        completed = 0L,
                        total = itemsToExport.size.toLong(),
                    ),
                )
            }

            val exported = batch.exportedFiles.toMutableList()
            val stillRemaining = mutableListOf<PendingPdfOutput>()
            val failures = mutableListOf<SplitFileExportFailure>()
            var currentIndex = 0

            try {
                for ((index, pending) in itemsToExport.withIndex()) {
                    currentIndex = index
                    currentCoroutineContext().ensureActive()
                    _uiState.update {
                        it.copy(
                            activeProgress = PdfOperationProgress(
                                stage = PdfOperationStage.EXPORTING,
                                completed = index.toLong(),
                                total = itemsToExport.size.toLong(),
                                itemLabel = pending.suggestedFileName,
                            ),
                        )
                    }

                    val destinationUri = withContext(dispatchers.io) {
                        treeDocumentCreator.createPdfDocument(treeUri, pending.suggestedFileName)
                    }
                    if (destinationUri == null) {
                        stillRemaining += pending
                        failures += SplitFileExportFailure(
                            pending = pending,
                            error = PdfError.DestinationUnavailable,
                        )
                        continue
                    }

                    val exportResult = stagingStore.exportPendingToUri(
                        pendingId = pending.id,
                        destinationUri = destinationUri,
                    )
                    when (exportResult) {
                        is QuireResult.Success -> {
                            exported += SplitExportedFile(
                                fileName = pending.suggestedFileName,
                                destinationUriString = destinationUri.toString(),
                                byteSize = exportResult.data,
                                pageCount = pending.pageCount,
                            )
                        }

                        is QuireResult.Failure -> {
                            // Retain failed pending item in local durable storage for honest retry.
                            stillRemaining += pending
                            failures += SplitFileExportFailure(
                                pending = pending,
                                error = exportResult.error,
                            )
                        }
                    }
                }

                _uiState.update {
                    it.copy(
                        activeProgress = null,
                        exportBatch = batch.copy(
                            remainingPending = stillRemaining,
                            exportedFiles = exported,
                            failedExports = failures,
                            hasAttemptedExport = true,
                        ),
                    )
                }
            } catch (_: CancellationException) {
                // Preserve any unattempted items alongside failed items so nothing is lost.
                val unattempted = itemsToExport.drop(currentIndex)
                    .filterNot { candidate ->
                        exported.any { it.fileName == candidate.suggestedFileName } ||
                            stillRemaining.any { it.id == candidate.id }
                    }
                _uiState.update {
                    it.copy(
                        activeProgress = null,
                        exportBatch = batch.copy(
                            remainingPending = stillRemaining + unattempted,
                            exportedFiles = exported,
                            failedExports = failures,
                            hasAttemptedExport = true,
                        ),
                        snackbarMessage = nextSnackbar(PdfError.Cancelled.toUserMessage()),
                    )
                }
            }
        }
    }

    fun discardRemainingPendingExports() {
        val batch = _uiState.value.exportBatch ?: return
        val toDiscard = batch.remainingPending
        viewModelScope.launch {
            toDiscard.forEach { pending ->
                stagingStore.discardPending(pending.id)
            }
            _uiState.update { state ->
                val current = state.exportBatch ?: return@update state
                if (current.exportedFiles.isEmpty()) {
                    state.copy(exportBatch = null)
                } else {
                    state.copy(
                        exportBatch = current.copy(
                            remainingPending = emptyList(),
                            failedExports = emptyList(),
                        ),
                    )
                }
            }
        }
    }

    fun dismissExportBatchSummary() {
        val batch = _uiState.value.exportBatch ?: return
        if (batch.remainingPending.isEmpty()) {
            _uiState.update { it.copy(exportBatch = null) }
        }
    }

    fun cancelActiveOperation() {
        activeOperationJob?.cancel()
        activeOperationJob = null
    }

    fun consumeSnackbar(id: Long) {
        _uiState.update { state ->
            if (state.snackbarMessage?.id == id) state.copy(snackbarMessage = null) else state
        }
    }

    private fun recalculatePreview(state: SplitPdfUiState): SplitPdfUiState {
        if (state.totalPages <= 0) {
            return state.copy(previewParts = emptyList(), rangeValidationError = null)
        }
        val baseName = stripPdfExtension(state.sourceDisplayName)

        return when (state.mode) {
            SplitMode.CUSTOM_RANGES -> {
                val expr = state.customRangeExpression
                if (expr.isBlank()) {
                    val errorMsg = if (state.hasEditedRangeExpression) {
                        PdfError.InvalidPageRange(expr, state.totalPages).toUserMessage()
                    } else {
                        null
                    }
                    state.copy(previewParts = emptyList(), rangeValidationError = errorMsg)
                } else {
                    when (val parsed = pageRangeParser.parseIntoGroups(expr, state.totalPages)) {
                        is QuireResult.Success -> {
                            state.copy(
                                previewParts = buildPartPreviews(baseName, parsed.data),
                                rangeValidationError = null,
                            )
                        }

                        is QuireResult.Failure -> {
                            state.copy(
                                previewParts = emptyList(),
                                rangeValidationError = parsed.error.toUserMessage(),
                            )
                        }
                    }
                }
            }

            SplitMode.SPLIT_EVERY_N -> {
                when (val parsed = pageRangeParser.splitEveryN(state.totalPages, state.everyNPages)) {
                    is QuireResult.Success -> {
                        state.copy(
                            previewParts = buildPartPreviews(baseName, parsed.data),
                            rangeValidationError = null,
                        )
                    }

                    is QuireResult.Failure -> {
                        state.copy(
                            previewParts = emptyList(),
                            rangeValidationError = parsed.error.toUserMessage(),
                        )
                    }
                }
            }
        }
    }

    private fun buildPartPreviews(
        baseName: String,
        groups: List<List<Int>>,
    ): List<SplitPartPreview> = groups.mapIndexed { idx, indices ->
        val partNum = idx + 1
        SplitPartPreview(
            partNumber = partNum,
            pageIndices = indices,
            rangeSummary = formatPageGroupSummary(indices),
            outputFileName = "${baseName}_part$partNum.pdf",
        )
    }

    private fun stripPdfExtension(displayName: String): String {
        val trimmed = displayName.trim().ifBlank { "Document" }
        return if (trimmed.endsWith(".pdf", ignoreCase = true)) {
            trimmed.dropLast(4).ifBlank { "Document" }
        } else {
            trimmed
        }
    }

    private fun nextSnackbar(text: String): SplitSnackbarMessage =
        SplitSnackbarMessage(id = nextSnackbarId++, text = text)

    override fun onCleared() {
        inspectJob?.cancel()
        activeOperationJob?.cancel()
        activePassword?.clear()
        activePassword = null
        super.onCleared()
    }

    companion object {
        fun provideFactory(
            initialUriString: String?,
            sourceResolver: PdfSourceResolver,
            readEngine: PdfReadEngine,
            mutationEngine: PdfMutationEngine,
            pageRangeParser: PageRangeParser,
            stagingStore: StagingAndPendingStore,
            safUriHelper: SafUriHelper,
            treeDocumentCreator: SafTreeDocumentCreator,
            dispatchers: QuireDispatchers,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(SplitPdfViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return SplitPdfViewModel(
                    initialUriString = initialUriString,
                    sourceResolver = sourceResolver,
                    readEngine = readEngine,
                    mutationEngine = mutationEngine,
                    pageRangeParser = pageRangeParser,
                    stagingStore = stagingStore,
                    safUriHelper = safUriHelper,
                    treeDocumentCreator = treeDocumentCreator,
                    dispatchers = dispatchers,
                ) as T
            }
        }
    }
}
