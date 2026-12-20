package com.quire.pdf.feature.tools.utilities

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.CompressionOutcome
import com.quire.pdf.core.model.CompressionPreset
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CompressPdfUiState(
    val sourceUriString: String? = null,
    val sourceDisplayName: String? = null,
    val originalSizeBytes: Long? = null,
    val selectedPreset: CompressionPreset = CompressionPreset.BALANCED,
    val outcome: CompressionOutcome? = null,
    val warnings: List<String> = emptyList(),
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

    val pendingOutput: PendingPdfOutput?
        get() = outcome?.pendingOutput

    val hasUnsavedPendingOutput: Boolean
        get() = outcome?.wasReduced == true && outcome.pendingOutput != null

    val isBusy: Boolean
        get() = operationProgress != null || isLoadingSource
}

class CompressPdfViewModel(
    private val mutationEngine: PdfMutationEngine,
    private val stagingStore: StagingAndPendingStore,
    private val safUriHelper: SafUriHelper,
    private val dispatchers: QuireDispatchers,
    initialUriString: String? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CompressPdfUiState())
    val uiState: StateFlow<CompressPdfUiState> = _uiState.asStateFlow()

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
            _uiState.update {
                it.copy(
                    sourceUriString = uriString,
                    sourceDisplayName = null,
                    originalSizeBytes = null,
                    outcome = null,
                    warnings = emptyList(),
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

            try {
                val uri = Uri.parse(uriString)
                val (displayName, fileSize) = withContext(dispatchers.io) {
                    safUriHelper.queryDisplayName(uri) to safUriHelper.queryFileSizeBytes(uri)
                }
                _uiState.update {
                    it.copy(
                        sourceUriString = uriString,
                        sourceDisplayName = displayName,
                        originalSizeBytes = fileSize,
                        isLoadingSource = false,
                    )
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
    }

    fun selectPreset(preset: CompressionPreset) {
        _uiState.update { it.copy(selectedPreset = preset) }
    }

    fun compress(password: PdfPassword? = null) {
        val currentState = _uiState.value
        val uriString = currentState.sourceUriString
        if (uriString.isNullOrBlank() || currentState.isBusy) {
            password?.clear()
            return
        }

        val previousPendingId = currentState.pendingOutput?.id
        val preset = currentState.selectedPreset
        cancelledByUser = false

        val job = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        outcome = null,
                        warnings = emptyList(),
                        exportedBytes = null,
                        exportedUriString = null,
                        requiresPasswordPrompt = false,
                        passwordPromptError = null,
                        error = null,
                        operationProgress = PdfOperationProgress(PdfOperationStage.PREPARING),
                        activeOperationTitle = "Compressing PDF",
                    )
                }

                if (previousPendingId != null) {
                    runCatching { stagingStore.discardPending(previousPendingId) }
                }

                val result = mutationEngine.compress(
                    sourceUri = Uri.parse(uriString),
                    preset = preset,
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
                        val outcome = result.data
                        val mergedWarnings = (result.warnings + (outcome.pendingOutput?.warnings.orEmpty())).distinct()
                        _uiState.update { state ->
                            state.copy(
                                originalSizeBytes = state.originalSizeBytes
                                    ?: outcome.originalBytes.takeIf { it > 0L },
                                outcome = outcome,
                                warnings = mergedWarnings,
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
        if (currentState.outcome?.wasReduced != true || currentState.isBusy) return
        if (destinationUriString.isBlank()) return

        cancelledByUser = false
        activeJob = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        error = null,
                        operationProgress = PdfOperationProgress(PdfOperationStage.EXPORTING),
                        activeOperationTitle = "Saving Compressed Copy",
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
                                outcome = null,
                                warnings = emptyList(),
                                exportedBytes = result.data,
                                exportedUriString = destinationUriString,
                                operationProgress = null,
                                activeOperationTitle = null,
                                error = null,
                            )
                        }
                    }

                    is QuireResult.Failure -> {
                        // Retain pending output so the user can retry saving or discard explicitly (ADR-004).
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
                outcome = null,
                warnings = emptyList(),
                error = null,
            )
        }
        if (pendingId != null) {
            viewModelScope.launch {
                runCatching { stagingStore.discardPending(pendingId) }
            }
        }
    }

    fun clearSelection() {
        val pendingId = _uiState.value.pendingOutput?.id
        cancelActiveJobInternal(userInitiated = false)
        _uiState.value = CompressPdfUiState(selectedPreset = _uiState.value.selectedPreset)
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
            mutationEngine: PdfMutationEngine,
            stagingStore: StagingAndPendingStore,
            safUriHelper: SafUriHelper,
            dispatchers: QuireDispatchers,
            initialUriString: String? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(CompressPdfViewModel::class.java)) {
                    "Unsupported ViewModel class: ${modelClass.name}"
                }
                return CompressPdfViewModel(
                    mutationEngine = mutationEngine,
                    stagingStore = stagingStore,
                    safUriHelper = safUriHelper,
                    dispatchers = dispatchers,
                    initialUriString = initialUriString,
                ) as T
            }
        }
    }
}
