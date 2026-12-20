package com.quire.pdf.feature.tools.pages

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
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.ui.util.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface MergeItemStatus {
    data object Inspecting : MergeItemStatus
    data class Ready(val pageCount: Int) : MergeItemStatus
    data object PasswordRequired : MergeItemStatus
    data class Error(val error: PdfError) : MergeItemStatus
}

data class MergeQueueItem(
    val id: String,
    val uriString: String,
    val displayName: String,
    val fileSizeBytes: Long?,
    val status: MergeItemStatus = MergeItemStatus.Inspecting,
    val requiresPassword: Boolean = false,
    val isUnlocked: Boolean = false,
) {
    val pageCount: Int?
        get() = (status as? MergeItemStatus.Ready)?.pageCount
}

data class MergePasswordPrompt(
    val itemId: String,
    val documentName: String,
    val errorMessage: String? = null,
    val isSubmitting: Boolean = false,
    val resumeMergeAfterUnlock: Boolean = false,
)

data class MergePendingExport(
    val output: PendingPdfOutput,
    val warnings: List<String> = emptyList(),
    val exportError: PdfError? = null,
)

data class MergeExportSuccess(
    val fileName: String,
    val destinationUriString: String,
    val byteSize: Long,
    val pageCount: Int,
    val warnings: List<String> = emptyList(),
)

data class MergeSnackbarMessage(
    val id: Long,
    val text: String,
)

data class MergePdfsUiState(
    val items: List<MergeQueueItem> = emptyList(),
    val passwordPrompt: MergePasswordPrompt? = null,
    val activeProgress: PdfOperationProgress? = null,
    val activeOperationTitle: String = "",
    val pendingExport: MergePendingExport? = null,
    val exportSuccess: MergeExportSuccess? = null,
    val snackbarMessage: MergeSnackbarMessage? = null,
) {
    val hasMinimumFiles: Boolean get() = items.size >= MIN_MERGE_FILES
    val isBusy: Boolean get() = activeProgress != null
    val hasInspectionError: Boolean get() = items.any { it.status is MergeItemStatus.Error }
    val isInspectingAny: Boolean get() = items.any { it.status is MergeItemStatus.Inspecting }
    val canMerge: Boolean
        get() = hasMinimumFiles && !isBusy && !hasInspectionError && !isInspectingAny
    val totalKnownPages: Int
        get() = items.sumOf { it.pageCount ?: 0 }
    val totalKnownBytes: Long
        get() = items.sumOf { it.fileSizeBytes ?: 0L }

    companion object {
        const val MIN_MERGE_FILES: Int = 2
    }
}

class MergePdfsViewModel(
    private val sourceResolver: PdfSourceResolver,
    private val readEngine: PdfReadEngine,
    private val mutationEngine: PdfMutationEngine,
    private val stagingStore: StagingAndPendingStore,
    private val safUriHelper: SafUriHelper,
    private val dispatchers: QuireDispatchers,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MergePdfsUiState())
    val uiState: StateFlow<MergePdfsUiState> = _uiState.asStateFlow()

    /**
     * Transient per-file passwords keyed by [MergeQueueItem.id].
     * Never exposed to UI state; cleared immediately after merge, on item removal, cancellation,
     * and in [onCleared].
     */
    private val transientPasswords = LinkedHashMap<String, PdfPassword>()
    private val inspectionJobs = LinkedHashMap<String, Job>()

    private var activeOperationJob: Job? = null
    private var passwordVerifyJob: Job? = null
    private var nextSnackbarId: Long = 1L

    fun addDocuments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val newItems = withContext(dispatchers.io) {
                uris.map { uri ->
                    val name = safUriHelper.queryDisplayName(uri)
                    val size = safUriHelper.queryFileSizeBytes(uri)
                    MergeQueueItem(
                        id = UUID.randomUUID().toString(),
                        uriString = uri.toString(),
                        displayName = name,
                        fileSizeBytes = size,
                        status = MergeItemStatus.Inspecting,
                    )
                }
            }
            _uiState.update { state ->
                state.copy(items = state.items + newItems)
            }
            newItems.forEach { item ->
                inspectItem(item.id, Uri.parse(item.uriString))
            }
        }
    }

    private fun inspectItem(itemId: String, uri: Uri) {
        inspectionJobs[itemId]?.cancel()
        inspectionJobs[itemId] = viewModelScope.launch {
            try {
                val resolvedResult = withContext(dispatchers.io) {
                    sourceResolver.resolveSeekable(uri)
                }
                when (resolvedResult) {
                    is QuireResult.Failure -> {
                        updateItem(itemId) {
                            it.copy(status = MergeItemStatus.Error(resolvedResult.error))
                        }
                    }

                    is QuireResult.Success -> {
                        resolvedResult.data.use { source ->
                            val sessionResult = withContext(dispatchers.io) {
                                readEngine.openSession(source, password = null)
                            }
                            when (sessionResult) {
                                is QuireResult.Success -> {
                                    val pages = sessionResult.data.use { it.info.pageCount }
                                    updateItem(itemId) {
                                        it.copy(
                                            displayName = source.displayName.ifBlank { it.displayName },
                                            fileSizeBytes = source.byteSize ?: it.fileSizeBytes,
                                            status = MergeItemStatus.Ready(pages),
                                            requiresPassword = false,
                                            isUnlocked = false,
                                        )
                                    }
                                }

                                is QuireResult.Failure -> {
                                    when (val err = sessionResult.error) {
                                        is PdfError.PasswordRequired -> {
                                            updateItem(itemId) {
                                                it.copy(
                                                    displayName = source.displayName.ifBlank { it.displayName },
                                                    fileSizeBytes = source.byteSize ?: it.fileSizeBytes,
                                                    status = MergeItemStatus.PasswordRequired,
                                                    requiresPassword = true,
                                                    isUnlocked = false,
                                                )
                                            }
                                        }

                                        else -> {
                                            updateItem(itemId) {
                                                it.copy(status = MergeItemStatus.Error(err))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                inspectionJobs.remove(itemId)
            }
        }
    }

    fun moveItemEarlier(itemId: String) {
        val idx = _uiState.value.items.indexOfFirst { it.id == itemId }
        if (idx > 0) moveItem(idx, idx - 1)
    }

    fun moveItemLater(itemId: String) {
        val items = _uiState.value.items
        val idx = items.indexOfFirst { it.id == itemId }
        if (idx in 0 until items.lastIndex) moveItem(idx, idx + 1)
    }

    fun moveItem(fromIndex: Int, toIndex: Int) {
        _uiState.update { state ->
            if (fromIndex == toIndex) return@update state
            if (fromIndex !in state.items.indices || toIndex !in state.items.indices) return@update state
            val mutable = state.items.toMutableList()
            val moved = mutable.removeAt(fromIndex)
            mutable.add(toIndex, moved)
            state.copy(items = mutable)
        }
    }

    fun removeItem(itemId: String) {
        inspectionJobs.remove(itemId)?.cancel()
        transientPasswords.remove(itemId)?.clear()
        _uiState.update { state ->
            state.copy(
                items = state.items.filterNot { it.id == itemId },
                passwordPrompt = state.passwordPrompt?.takeUnless { it.itemId == itemId },
            )
        }
    }

    fun requestUnlockForItem(itemId: String) {
        val item = _uiState.value.items.firstOrNull { it.id == itemId } ?: return
        _uiState.update {
            it.copy(
                passwordPrompt = MergePasswordPrompt(
                    itemId = item.id,
                    documentName = item.displayName,
                    errorMessage = null,
                    isSubmitting = false,
                    resumeMergeAfterUnlock = false,
                ),
            )
        }
    }

    fun submitItemPassword(password: PdfPassword) {
        val prompt = _uiState.value.passwordPrompt ?: run {
            password.clear()
            return
        }
        val item = _uiState.value.items.firstOrNull { it.id == prompt.itemId } ?: run {
            password.clear()
            _uiState.update { it.copy(passwordPrompt = null) }
            return
        }

        _uiState.update {
            it.copy(passwordPrompt = prompt.copy(errorMessage = null, isSubmitting = true))
        }

        passwordVerifyJob?.cancel()
        passwordVerifyJob = viewModelScope.launch {
            val verifyCopy = PdfPassword(password.asCharArrayCopy())
            try {
                val resolvedResult = withContext(dispatchers.io) {
                    sourceResolver.resolveSeekable(Uri.parse(item.uriString))
                }
                when (resolvedResult) {
                    is QuireResult.Failure -> {
                        password.clear()
                        _uiState.update {
                            it.copy(
                                passwordPrompt = prompt.copy(
                                    errorMessage = resolvedResult.error.toUserMessage(),
                                    isSubmitting = false,
                                ),
                            )
                        }
                    }

                    is QuireResult.Success -> {
                        val sessionResult = resolvedResult.data.use { source ->
                            withContext(dispatchers.io) {
                                readEngine.openSession(source, verifyCopy)
                            }
                        }
                        when (sessionResult) {
                            is QuireResult.Success -> {
                                val pages = sessionResult.data.use { it.info.pageCount }
                                transientPasswords.remove(item.id)?.clear()
                                transientPasswords[item.id] = password
                                updateItem(item.id) {
                                    it.copy(
                                        status = MergeItemStatus.Ready(pages),
                                        requiresPassword = true,
                                        isUnlocked = true,
                                    )
                                }
                                _uiState.update { it.copy(passwordPrompt = null) }
                                if (prompt.resumeMergeAfterUnlock) {
                                    startMerge()
                                }
                            }

                            is QuireResult.Failure -> {
                                password.clear()
                                _uiState.update {
                                    it.copy(
                                        passwordPrompt = prompt.copy(
                                            errorMessage = sessionResult.error.toUserMessage(),
                                            isSubmitting = false,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                password.clear()
                throw ce
            } finally {
                verifyCopy.clear()
            }
        }
    }

    fun dismissPasswordPrompt() {
        passwordVerifyJob?.cancel()
        _uiState.update { it.copy(passwordPrompt = null) }
    }

    fun startMerge() {
        val state = _uiState.value
        if (state.isBusy) return
        if (state.items.size < MergePdfsUiState.MIN_MERGE_FILES) {
            _uiState.update {
                it.copy(
                    snackbarMessage = nextSnackbar("Add at least 2 PDF files to merge."),
                )
            }
            return
        }
        if (state.hasInspectionError) {
            _uiState.update {
                it.copy(
                    snackbarMessage = nextSnackbar("Remove unreadable files before merging."),
                )
            }
            return
        }

        val nextLockedItem = state.items.firstOrNull { item ->
            (item.status is MergeItemStatus.PasswordRequired || (item.requiresPassword && !item.isUnlocked)) &&
                !transientPasswords.containsKey(item.id)
        }
        if (nextLockedItem != null) {
            _uiState.update {
                it.copy(
                    passwordPrompt = MergePasswordPrompt(
                        itemId = nextLockedItem.id,
                        documentName = nextLockedItem.displayName,
                        errorMessage = null,
                        isSubmitting = false,
                        resumeMergeAfterUnlock = true,
                    ),
                )
            }
            return
        }

        executeMerge(state.items)
    }

    private fun executeMerge(itemsSnapshot: List<MergeQueueItem>) {
        activeOperationJob?.cancel()
        activeOperationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeOperationTitle = "Merging ${itemsSnapshot.size} PDFs",
                    activeProgress = PdfOperationProgress(PdfOperationStage.PREPARING),
                    exportSuccess = null,
                )
            }

            val passwordsByIndex = LinkedHashMap<Int, PdfPassword>()
            itemsSnapshot.forEachIndexed { index, item ->
                transientPasswords[item.id]?.let { stored ->
                    passwordsByIndex[index] = PdfPassword(stored.asCharArrayCopy())
                }
            }

            try {
                val uris = itemsSnapshot.map { Uri.parse(it.uriString) }
                val result = mutationEngine.merge(
                    sourceUris = uris,
                    passwordsByIndex = passwordsByIndex,
                    onProgress = { progress ->
                        _uiState.update { it.copy(activeProgress = progress) }
                    },
                )

                when (result) {
                    is QuireResult.Success -> {
                        val output = result.data
                        val allWarnings = (output.warnings + result.warnings).distinct()
                        _uiState.update {
                            it.copy(
                                activeProgress = null,
                                pendingExport = MergePendingExport(
                                    output = output,
                                    warnings = allWarnings,
                                ),
                            )
                        }
                    }

                    is QuireResult.Failure -> {
                        when (val err = result.error) {
                            is PdfError.PasswordRequired -> {
                                val target = itemsSnapshot.firstOrNull {
                                    err.safeDisplayName != null && it.displayName == err.safeDisplayName
                                } ?: itemsSnapshot.firstOrNull { it.requiresPassword } ?: itemsSnapshot.first()
                                updateItem(target.id) {
                                    it.copy(
                                        status = MergeItemStatus.PasswordRequired,
                                        requiresPassword = true,
                                        isUnlocked = false,
                                    )
                                }
                                _uiState.update {
                                    it.copy(
                                        activeProgress = null,
                                        passwordPrompt = MergePasswordPrompt(
                                            itemId = target.id,
                                            documentName = target.displayName,
                                            errorMessage = null,
                                            isSubmitting = false,
                                            resumeMergeAfterUnlock = true,
                                        ),
                                    )
                                }
                            }

                            else -> {
                                _uiState.update {
                                    it.copy(
                                        activeProgress = null,
                                        snackbarMessage = nextSnackbar(err.toUserMessage()),
                                    )
                                }
                            }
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
                // Immediately clear all transient PdfPassword instances after merge completes/fails/cancels.
                passwordsByIndex.values.forEach { it.clear() }
                clearAllTransientPasswords()
            }
        }
    }

    fun exportPendingToDestination(destinationUri: Uri) {
        val pending = _uiState.value.pendingExport ?: return
        if (activeOperationJob?.isActive == true) return

        activeOperationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeOperationTitle = "Saving merged PDF",
                    activeProgress = PdfOperationProgress(PdfOperationStage.EXPORTING),
                    pendingExport = pending.copy(exportError = null),
                )
            }
            try {
                val exportResult = stagingStore.exportPendingToUri(
                    pendingId = pending.output.id,
                    destinationUri = destinationUri,
                    onProgress = { progress ->
                        _uiState.update { it.copy(activeProgress = progress) }
                    },
                )
                when (exportResult) {
                    is QuireResult.Success -> {
                        val savedName = withContext(dispatchers.io) {
                            safUriHelper.queryDisplayName(destinationUri)
                        }.ifBlank { pending.output.suggestedFileName }

                        _uiState.update {
                            it.copy(
                                activeProgress = null,
                                pendingExport = null,
                                exportSuccess = MergeExportSuccess(
                                    fileName = savedName,
                                    destinationUriString = destinationUri.toString(),
                                    byteSize = exportResult.data,
                                    pageCount = pending.output.pageCount,
                                    warnings = pending.warnings,
                                ),
                            )
                        }
                    }

                    is QuireResult.Failure -> {
                        // ADR-004: Retain pending output locally for Retry Save / Discard.
                        _uiState.update {
                            it.copy(
                                activeProgress = null,
                                pendingExport = pending.copy(exportError = exportResult.error),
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
            }
        }
    }

    fun discardPendingExport() {
        val pending = _uiState.value.pendingExport ?: return
        viewModelScope.launch {
            stagingStore.discardPending(pending.output.id)
            _uiState.update { it.copy(pendingExport = null) }
        }
    }

    fun cancelActiveOperation() {
        activeOperationJob?.cancel()
        activeOperationJob = null
    }

    fun dismissExportSuccess() {
        _uiState.update { it.copy(exportSuccess = null) }
    }

    fun consumeSnackbar(id: Long) {
        _uiState.update { state ->
            if (state.snackbarMessage?.id == id) state.copy(snackbarMessage = null) else state
        }
    }

    private fun clearAllTransientPasswords() {
        transientPasswords.values.forEach { it.clear() }
        transientPasswords.clear()
        _uiState.update { state ->
            state.copy(
                items = state.items.map { item ->
                    if (item.requiresPassword && item.isUnlocked) {
                        item.copy(
                            status = MergeItemStatus.PasswordRequired,
                            isUnlocked = false,
                        )
                    } else {
                        item
                    }
                },
            )
        }
    }

    private fun updateItem(
        itemId: String,
        transform: (MergeQueueItem) -> MergeQueueItem,
    ) {
        _uiState.update { state ->
            state.copy(
                items = state.items.map { item ->
                    if (item.id == itemId) transform(item) else item
                },
            )
        }
    }

    private fun nextSnackbar(text: String): MergeSnackbarMessage =
        MergeSnackbarMessage(id = nextSnackbarId++, text = text)

    override fun onCleared() {
        inspectionJobs.values.forEach { it.cancel() }
        inspectionJobs.clear()
        passwordVerifyJob?.cancel()
        activeOperationJob?.cancel()
        transientPasswords.values.forEach { it.clear() }
        transientPasswords.clear()
        super.onCleared()
    }

    companion object {
        fun provideFactory(
            sourceResolver: PdfSourceResolver,
            readEngine: PdfReadEngine,
            mutationEngine: PdfMutationEngine,
            stagingStore: StagingAndPendingStore,
            safUriHelper: SafUriHelper,
            dispatchers: QuireDispatchers,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(MergePdfsViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return MergePdfsViewModel(
                    sourceResolver = sourceResolver,
                    readEngine = readEngine,
                    mutationEngine = mutationEngine,
                    stagingStore = stagingStore,
                    safUriHelper = safUriHelper,
                    dispatchers = dispatchers,
                ) as T
            }
        }
    }
}
