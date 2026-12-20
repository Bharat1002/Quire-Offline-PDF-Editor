package com.quire.pdf.feature.tools.utilities

import android.net.Uri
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
import com.quire.pdf.core.model.WatermarkConfig
import com.quire.pdf.core.pdfengine.PageRangeParser
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class WatermarkPageScope {
    ALL,
    ODD,
    EVEN,
    CUSTOM_RANGE,
}

data class WatermarkColorOption(
    val label: String,
    val argb: Int,
)

object WatermarkDefaults {
    const val MIN_OPACITY: Float = 0.10f
    const val MAX_OPACITY: Float = 0.80f
    const val DEFAULT_OPACITY: Float = 0.25f

    const val MIN_FONT_SIZE_PT: Float = 16f
    const val MAX_FONT_SIZE_PT: Float = 96f
    const val DEFAULT_FONT_SIZE_PT: Float = 48f

    const val DEFAULT_ANGLE_DEGREES: Float = 45f

    val textPresets: List<String> = listOf("CONFIDENTIAL", "DRAFT", "SAMPLE", "DO NOT COPY")
    val anglePresets: List<Float> = listOf(0f, 30f, 45f, -45f)
    val colorOptions: List<WatermarkColorOption> = listOf(
        WatermarkColorOption("Slate Gray", 0xFF666666.toInt()),
        WatermarkColorOption("Crimson Red", 0xFFC62828.toInt()),
        WatermarkColorOption("Ink Blue", 0xFF1565C0.toInt()),
        WatermarkColorOption("Forest Green", 0xFF2E7D32.toInt()),
        WatermarkColorOption("Amber", 0xFFEF6C00.toInt()),
        WatermarkColorOption("Charcoal", 0xFF1F242D.toInt()),
    )
}

data class WatermarkUiState(
    val sourceUriString: String? = null,
    val sourceDisplayName: String? = null,
    val sourceSizeBytes: Long? = null,
    val pageCount: Int? = null,
    val isPasswordProtected: Boolean = false,
    val text: String = WatermarkDefaults.textPresets.first(),
    val opacity: Float = WatermarkDefaults.DEFAULT_OPACITY,
    val angleDegrees: Float = WatermarkDefaults.DEFAULT_ANGLE_DEGREES,
    val fontSizePt: Float = WatermarkDefaults.DEFAULT_FONT_SIZE_PT,
    val argbColor: Int = WatermarkDefaults.colorOptions.first().argb,
    val pageScope: WatermarkPageScope = WatermarkPageScope.ALL,
    val customRangeExpression: String = "",
    val textError: String? = null,
    val customRangeError: String? = null,
    val pendingOutput: PendingPdfOutput? = null,
    val pendingWarnings: List<String> = emptyList(),
    val operationProgress: PdfOperationProgress? = null,
    val activeOperationTitle: String? = null,
    val requiresPasswordPrompt: Boolean = false,
    val passwordPromptError: PdfError? = null,
    val exportedBytes: Long? = null,
    val exportedUriString: String? = null,
    val error: PdfError? = null,
    val isLoadingSource: Boolean = false,
) {
    val hasSource: Boolean
        get() = !sourceUriString.isNullOrBlank()

    val hasUnsavedPendingOutput: Boolean
        get() = pendingOutput != null

    val isBusy: Boolean
        get() = operationProgress != null || isLoadingSource
}

class WatermarkViewModel(
    private val sourceResolver: PdfSourceResolver,
    private val readEngine: PdfReadEngine,
    private val mutationEngine: PdfMutationEngine,
    private val pageRangeParser: PageRangeParser,
    private val stagingStore: StagingAndPendingStore,
    private val safUriHelper: SafUriHelper,
    private val dispatchers: QuireDispatchers,
    initialUriString: String? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(WatermarkUiState())
    val uiState: StateFlow<WatermarkUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var cancelledByUser: Boolean = false

    init {
        if (!initialUriString.isNullOrBlank()) {
            selectSource(initialUriString)
        }
    }

    fun selectSource(uriString: String) {
        if (uriString.isBlank()) return
        val previousPendingId = _uiState.value.pendingOutput?.id
        cancelActiveJobInternal(userInitiated = false)

        activeJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    sourceUriString = uriString,
                    sourceDisplayName = null,
                    sourceSizeBytes = null,
                    pageCount = null,
                    isPasswordProtected = false,
                    customRangeError = null,
                    pendingOutput = null,
                    pendingWarnings = emptyList(),
                    exportedBytes = null,
                    exportedUriString = null,
                    requiresPasswordPrompt = false,
                    passwordPromptError = null,
                    error = null,
                    isLoadingSource = true,
                )
            }

            if (previousPendingId != null) {
                runCatching { stagingStore.discardPending(previousPendingId) }
            }

            inspectSourceInternal(uriString)
        }
    }

    private suspend fun inspectSourceInternal(uriString: String) {
        try {
            val uri = Uri.parse(uriString)
            val (displayName, fileSize) = withContext(dispatchers.io) {
                safUriHelper.queryDisplayName(uri) to safUriHelper.queryFileSizeBytes(uri)
            }

            _uiState.update {
                it.copy(
                    sourceDisplayName = displayName,
                    sourceSizeBytes = fileSize,
                )
            }

            when (val resolvedResult = sourceResolver.resolveSeekable(uri)) {
                is QuireResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isLoadingSource = false,
                            error = resolvedResult.error,
                        )
                    }
                }

                is QuireResult.Success -> {
                    resolvedResult.data.use { resolvedSource ->
                        when (val openResult = readEngine.openSession(resolvedSource, password = null)) {
                            is QuireResult.Success -> {
                                val info = openResult.data.use { it.info }
                                _uiState.update { state ->
                                    val newPageCount = info.pageCount
                                    state.copy(
                                        sourceDisplayName = resolvedSource.displayName.ifBlank { displayName },
                                        sourceSizeBytes = resolvedSource.byteSize ?: fileSize,
                                        pageCount = newPageCount,
                                        isPasswordProtected = info.isPasswordProtected,
                                        customRangeError = validateCustomRange(
                                            scope = state.pageScope,
                                            expression = state.customRangeExpression,
                                            totalPages = newPageCount,
                                        ),
                                        isLoadingSource = false,
                                        error = null,
                                    )
                                }
                            }

                            is QuireResult.Failure -> {
                                if (openResult.error is PdfError.PasswordRequired) {
                                    _uiState.update { state ->
                                        state.copy(
                                            sourceDisplayName = resolvedSource.displayName.ifBlank { displayName },
                                            sourceSizeBytes = resolvedSource.byteSize ?: fileSize,
                                            pageCount = null,
                                            isPasswordProtected = true,
                                            isLoadingSource = false,
                                            error = null,
                                        )
                                    }
                                } else {
                                    _uiState.update {
                                        it.copy(
                                            isLoadingSource = false,
                                            error = openResult.error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            _uiState.update { it.copy(isLoadingSource = false) }
            throw ce
        } catch (_: Throwable) {
            _uiState.update {
                it.copy(
                    isLoadingSource = false,
                    error = PdfError.FileNotFound(),
                )
            }
        }
    }

    fun updateText(text: String) {
        _uiState.update {
            it.copy(
                text = text,
                textError = if (text.isNotBlank()) null else it.textError,
            )
        }
    }

    fun updateOpacity(opacity: Float) {
        val clamped = opacity.coerceIn(WatermarkDefaults.MIN_OPACITY, WatermarkDefaults.MAX_OPACITY)
        _uiState.update { it.copy(opacity = clamped) }
    }

    fun updateAngle(angleDegrees: Float) {
        _uiState.update { it.copy(angleDegrees = angleDegrees) }
    }

    fun updateFontSize(fontSizePt: Float) {
        val clamped = fontSizePt.coerceIn(
            WatermarkDefaults.MIN_FONT_SIZE_PT,
            WatermarkDefaults.MAX_FONT_SIZE_PT,
        )
        _uiState.update { it.copy(fontSizePt = clamped) }
    }

    fun updateColor(argbColor: Int) {
        _uiState.update { it.copy(argbColor = argbColor) }
    }

    fun updatePageScope(scope: WatermarkPageScope) {
        _uiState.update { state ->
            state.copy(
                pageScope = scope,
                customRangeError = validateCustomRange(
                    scope = scope,
                    expression = state.customRangeExpression,
                    totalPages = state.pageCount,
                ),
            )
        }
    }

    fun updateCustomRange(expression: String) {
        _uiState.update { state ->
            state.copy(
                customRangeExpression = expression,
                pageScope = WatermarkPageScope.CUSTOM_RANGE,
                customRangeError = validateCustomRange(
                    scope = WatermarkPageScope.CUSTOM_RANGE,
                    expression = expression,
                    totalPages = state.pageCount,
                ),
            )
        }
    }

    private fun validateCustomRange(
        scope: WatermarkPageScope,
        expression: String,
        totalPages: Int?,
    ): String? {
        if (scope != WatermarkPageScope.CUSTOM_RANGE) return null
        if (totalPages == null || totalPages <= 0) return null
        if (expression.isBlank()) return null
        return when (pageRangeParser.parse(expression, totalPages)) {
            is QuireResult.Success -> null
            is QuireResult.Failure -> "Enter valid pages between 1 and $totalPages (e.g. 1-3, 5)."
        }
    }

    /**
     * Validates current form state and produces a [WatermarkConfig] ready for [PdfMutationEngine].
     */
    fun buildWatermarkConfig(): QuireResult<WatermarkConfig> {
        val state = _uiState.value
        val trimmedText = state.text.trim()
        if (trimmedText.isEmpty()) {
            _uiState.update { it.copy(textError = "Enter watermark text.") }
            return QuireResult.Failure(PdfError.Unknown("Watermark text cannot be empty."))
        }

        val resolvedPageIndices: Set<Int>? = when (state.pageScope) {
            WatermarkPageScope.ALL -> null

            WatermarkPageScope.ODD -> {
                val count = state.pageCount
                if (count == null || count <= 0) {
                    val msg = "Page count is unavailable for this protected PDF. Choose All Pages or unlock it first."
                    _uiState.update { it.copy(customRangeError = msg) }
                    return QuireResult.Failure(PdfError.InvalidPageRange("Odd pages", 0))
                }
                // 1-based odd pages (1, 3, 5, ...) correspond to 0-based even indices (0, 2, 4, ...).
                (0 until count).filter { it % 2 == 0 }.toSet()
            }

            WatermarkPageScope.EVEN -> {
                val count = state.pageCount
                if (count == null || count <= 0) {
                    val msg = "Page count is unavailable for this protected PDF. Choose All Pages or unlock it first."
                    _uiState.update { it.copy(customRangeError = msg) }
                    return QuireResult.Failure(PdfError.InvalidPageRange("Even pages", 0))
                }
                // 1-based even pages (2, 4, 6, ...) correspond to 0-based odd indices (1, 3, 5, ...).
                val evens = (0 until count).filter { it % 2 == 1 }.toSet()
                if (evens.isEmpty()) {
                    val msg = "This document has only 1 page, so there are no even pages."
                    _uiState.update { it.copy(customRangeError = msg) }
                    return QuireResult.Failure(PdfError.InvalidPageRange("Even pages", count))
                }
                evens
            }

            WatermarkPageScope.CUSTOM_RANGE -> {
                val count = state.pageCount
                if (count == null || count <= 0) {
                    val msg = "Page count is unavailable for this protected PDF. Choose All Pages or unlock it first."
                    _uiState.update { it.copy(customRangeError = msg) }
                    return QuireResult.Failure(PdfError.InvalidPageRange(state.customRangeExpression, 0))
                }
                val expr = state.customRangeExpression.trim()
                if (expr.isEmpty()) {
                    val msg = "Enter a page range (e.g. 1-3, 5)."
                    _uiState.update { it.copy(customRangeError = msg) }
                    return QuireResult.Failure(PdfError.InvalidPageRange(expr, count))
                }
                when (val parsed = pageRangeParser.parse(expr, count)) {
                    is QuireResult.Success -> parsed.data.toSet()
                    is QuireResult.Failure -> {
                        val msg = "Enter valid pages between 1 and $count (e.g. 1-3, 5)."
                        _uiState.update { it.copy(customRangeError = msg) }
                        return parsed
                    }
                }
            }
        }

        _uiState.update { it.copy(textError = null, customRangeError = null) }
        return QuireResult.Success(
            WatermarkConfig(
                text = trimmedText,
                opacity = state.opacity.coerceIn(
                    WatermarkDefaults.MIN_OPACITY,
                    WatermarkDefaults.MAX_OPACITY,
                ),
                angleDegrees = state.angleDegrees,
                fontSizePt = state.fontSizePt.coerceIn(
                    WatermarkDefaults.MIN_FONT_SIZE_PT,
                    WatermarkDefaults.MAX_FONT_SIZE_PT,
                ),
                argbColor = state.argbColor,
                pageIndices = resolvedPageIndices,
            ),
        )
    }

    fun applyWatermark(password: PdfPassword? = null) {
        val currentState = _uiState.value
        val uriString = currentState.sourceUriString
        if (uriString.isNullOrBlank() || currentState.isBusy) {
            password?.clear()
            return
        }

        val configResult = buildWatermarkConfig()
        if (configResult is QuireResult.Failure) {
            password?.clear()
            return
        }
        val config = (configResult as QuireResult.Success).data
        val previousPendingId = currentState.pendingOutput?.id
        cancelledByUser = false

        val job = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        pendingOutput = null,
                        pendingWarnings = emptyList(),
                        exportedBytes = null,
                        exportedUriString = null,
                        requiresPasswordPrompt = false,
                        passwordPromptError = null,
                        error = null,
                        operationProgress = PdfOperationProgress(PdfOperationStage.PREPARING),
                        activeOperationTitle = "Applying Watermark",
                    )
                }

                if (previousPendingId != null) {
                    runCatching { stagingStore.discardPending(previousPendingId) }
                }

                val result = mutationEngine.applyWatermark(
                    sourceUri = Uri.parse(uriString),
                    config = config,
                    password = password,
                ) { progress ->
                    _uiState.update { state ->
                        if (state.operationProgress != null) {
                            state.copy(operationProgress = progress)
                        } else {
                            state
                        }
                    }
                }

                when (result) {
                    is QuireResult.Success -> {
                        val mergedWarnings = (result.warnings + result.data.warnings).distinct()
                        _uiState.update {
                            it.copy(
                                pendingOutput = result.data,
                                pendingWarnings = mergedWarnings,
                                operationProgress = null,
                                activeOperationTitle = null,
                                error = null,
                            )
                        }
                    }

                    is QuireResult.Failure -> {
                        when (val err = result.error) {
                            is PdfError.PasswordRequired -> {
                                _uiState.update {
                                    it.copy(
                                        requiresPasswordPrompt = true,
                                        passwordPromptError = null,
                                        operationProgress = null,
                                        activeOperationTitle = null,
                                    )
                                }
                            }

                            PdfError.InvalidPassword -> {
                                _uiState.update {
                                    it.copy(
                                        requiresPasswordPrompt = true,
                                        passwordPromptError = err,
                                        operationProgress = null,
                                        activeOperationTitle = null,
                                    )
                                }
                            }

                            else -> {
                                _uiState.update {
                                    it.copy(
                                        error = err,
                                        operationProgress = null,
                                        activeOperationTitle = null,
                                    )
                                }
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                val wasUserCancel = cancelledByUser
                _uiState.update {
                    it.copy(
                        operationProgress = null,
                        activeOperationTitle = null,
                        error = if (wasUserCancel) PdfError.Cancelled else it.error,
                    )
                }
                throw ce
            } finally {
                password?.clear()
            }
        }
        job.invokeOnCompletion { password?.clear() }
        activeJob = job
    }

    fun exportPendingToUri(destinationUriString: String) {
        val currentState = _uiState.value
        val pending = currentState.pendingOutput ?: return
        if (currentState.isBusy || destinationUriString.isBlank()) return

        cancelledByUser = false
        activeJob = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        error = null,
                        operationProgress = PdfOperationProgress(PdfOperationStage.EXPORTING),
                        activeOperationTitle = "Saving Watermarked Copy",
                    )
                }

                val result = stagingStore.exportPendingToUri(
                    pendingId = pending.id,
                    destinationUri = Uri.parse(destinationUriString),
                ) { progress ->
                    _uiState.update { state ->
                        if (state.operationProgress != null) {
                            state.copy(operationProgress = progress)
                        } else {
                            state
                        }
                    }
                }

                when (result) {
                    is QuireResult.Success -> {
                        _uiState.update {
                            it.copy(
                                pendingOutput = null,
                                pendingWarnings = emptyList(),
                                exportedBytes = result.data,
                                exportedUriString = destinationUriString,
                                operationProgress = null,
                                activeOperationTitle = null,
                                error = null,
                            )
                        }
                    }

                    is QuireResult.Failure -> {
                        // Retain pending output for Retry Save or Discard (ADR-004).
                        _uiState.update {
                            it.copy(
                                error = result.error,
                                operationProgress = null,
                                activeOperationTitle = null,
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                val wasUserCancel = cancelledByUser
                _uiState.update {
                    it.copy(
                        operationProgress = null,
                        activeOperationTitle = null,
                        error = if (wasUserCancel) PdfError.Cancelled else it.error,
                    )
                }
                throw ce
            }
        }
    }

    fun discardPendingOutput() {
        val pendingId = _uiState.value.pendingOutput?.id
        _uiState.update {
            it.copy(
                pendingOutput = null,
                pendingWarnings = emptyList(),
                error = null,
            )
        }
        if (pendingId != null) {
            viewModelScope.launch {
                runCatching { stagingStore.discardPending(pendingId) }
            }
        }
    }

    fun cancelActiveOperation() {
        cancelActiveJobInternal(userInitiated = true)
    }

    fun dismissPasswordPrompt() {
        _uiState.update {
            it.copy(
                requiresPasswordPrompt = false,
                passwordPromptError = null,
            )
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun cancelActiveJobInternal(userInitiated: Boolean) {
        cancelledByUser = userInitiated
        activeJob?.cancel()
        activeJob = null
    }

    companion object {
        fun factory(
            sourceResolver: PdfSourceResolver,
            readEngine: PdfReadEngine,
            mutationEngine: PdfMutationEngine,
            pageRangeParser: PageRangeParser,
            stagingStore: StagingAndPendingStore,
            safUriHelper: SafUriHelper,
            dispatchers: QuireDispatchers,
            initialUriString: String? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(WatermarkViewModel::class.java)) {
                    "Unsupported ViewModel class: ${modelClass.name}"
                }
                return WatermarkViewModel(
                    sourceResolver = sourceResolver,
                    readEngine = readEngine,
                    mutationEngine = mutationEngine,
                    pageRangeParser = pageRangeParser,
                    stagingStore = stagingStore,
                    safUriHelper = safUriHelper,
                    dispatchers = dispatchers,
                    initialUriString = initialUriString,
                ) as T
            }
        }
    }
}
