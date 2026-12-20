package com.quire.pdf.feature.tools.pages

import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.database.BookmarkRepository
import com.quire.pdf.core.model.PageTransformSpec
import com.quire.pdf.core.model.PdfBookmark
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.RotationDegrees
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.pdfengine.PdfReadSession
import com.quire.pdf.core.pdfengine.RenderTarget
import com.quire.pdf.core.ui.util.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pure in-memory representation of a page in the organizer plan.
 * [id] and [sourcePageIndex] are stable 0-based indices into the original document.
 */
data class OrganizerPageItem(
    val id: Int,
    val sourcePageIndex: Int,
    val additionalRotation: RotationDegrees = RotationDegrees.DEG_0,
) {
    fun toTransformSpec(): PageTransformSpec = PageTransformSpec(
        sourcePageIndex = sourcePageIndex,
        additionalRotation = additionalRotation,
    )
}

data class PageOrganizerReviewSummary(
    val originalPageCount: Int = 0,
    val newPageCount: Int = 0,
    val deletedCount: Int = 0,
    val rotatedCount: Int = 0,
    val isReordered: Boolean = false,
    val hasChanges: Boolean = false,
    val existingBookmarkCount: Int = 0,
    val affectedBookmarkCount: Int = 0,
    val droppedBookmarkCount: Int = 0,
    val bookmarkRemapNotice: String? = null,
)

data class OrganizerPasswordPrompt(
    val documentName: String? = null,
    val errorMessage: String? = null,
    val isSubmitting: Boolean = false,
)

data class OrganizerPendingExport(
    val output: PendingPdfOutput,
    val suggestedFileName: String,
    val isExtract: Boolean,
    val oldToNewPageMap: Map<Int, Int?>,
    val warnings: List<String> = emptyList(),
    val exportError: PdfError? = null,
)

data class OrganizerExportSuccess(
    val fileName: String,
    val destinationUriString: String,
    val byteSize: Long,
    val pageCount: Int,
    val isExtract: Boolean,
    val warnings: List<String> = emptyList(),
    val bookmarkRemapped: Boolean = false,
)

data class OrganizerSnackbarMessage(
    val id: Long,
    val text: String,
    val actionLabel: String? = null,
    val isUndoDelete: Boolean = false,
)

data class PageOrganizerUiState(
    val sourceDisplayName: String = "",
    val isLoadingDocument: Boolean = true,
    val loadError: PdfError? = null,
    val passwordPrompt: OrganizerPasswordPrompt? = null,
    val originalPageCount: Int = 0,
    val pages: List<OrganizerPageItem> = emptyList(),
    val selectedPageIds: Set<Int> = emptySet(),
    val thumbnails: Map<Int, Bitmap> = emptyMap(),
    val reviewSummary: PageOrganizerReviewSummary = PageOrganizerReviewSummary(),
    val activeProgress: PdfOperationProgress? = null,
    val activeOperationTitle: String = "",
    val pendingExport: OrganizerPendingExport? = null,
    val exportSuccess: OrganizerExportSuccess? = null,
    val snackbarMessage: OrganizerSnackbarMessage? = null,
    val canUndoDelete: Boolean = false,
) {
    val hasSelection: Boolean get() = selectedPageIds.isNotEmpty()
    val canMoveSingleSelectedEarlier: Boolean
        get() {
            if (selectedPageIds.size != 1) return false
            val idx = pages.indexOfFirst { it.id == selectedPageIds.first() }
            return idx > 0
        }
    val canMoveSingleSelectedLater: Boolean
        get() {
            if (selectedPageIds.size != 1) return false
            val idx = pages.indexOfFirst { it.id == selectedPageIds.first() }
            return idx in 0 until pages.lastIndex
        }
}

internal data class UndoDeleteSnapshot(
    val previousPages: List<OrganizerPageItem>,
    val deletedCount: Int,
)

/**
 * Pure helper mapping every 0-based page index in `[0, originalPageCount)` to its new 0-based
 * position in [pages], or `null` if that page was deleted.
 */
fun buildOldToNewPageMap(
    originalPageCount: Int,
    pages: List<OrganizerPageItem>,
): Map<Int, Int?> {
    val newIndexBySource = HashMap<Int, Int>(pages.size)
    pages.forEachIndexed { newIndex, item ->
        newIndexBySource[item.sourcePageIndex] = newIndex
    }
    val map = LinkedHashMap<Int, Int?>(originalPageCount.coerceAtLeast(0))
    for (oldIndex in 0 until originalPageCount) {
        map[oldIndex] = newIndexBySource[oldIndex]
    }
    return map
}

class PageOrganizerViewModel(
    private val sourceUriString: String,
    private val sourceResolver: PdfSourceResolver,
    private val readEngine: PdfReadEngine,
    private val mutationEngine: PdfMutationEngine,
    private val stagingStore: StagingAndPendingStore,
    private val safUriHelper: SafUriHelper,
    private val bookmarkRepository: BookmarkRepository,
    private val dispatchers: QuireDispatchers,
    private val onBookmarksRemapped: (oldToNewPageMap: Map<Int, Int?>) -> Unit = {},
) : ViewModel() {

    private val _uiState = MutableStateFlow(PageOrganizerUiState())
    val uiState: StateFlow<PageOrganizerUiState> = _uiState.asStateFlow()

    private val sourceUri: Uri = Uri.parse(sourceUriString)

    private var activeSource: ResolvedPdfSource? = null
    private var activeSession: PdfReadSession? = null
    private var activePassword: PdfPassword? = null

    private var existingBookmarks: List<PdfBookmark> = emptyList()
    private var undoSnapshot: UndoDeleteSnapshot? = null
    private var nextSnackbarId: Long = 1L

    private var openJob: Job? = null
    private var activeOperationJob: Job? = null

    private val cacheLock = Any()
    private val inFlightThumbnails = HashSet<Int>()
    private val thumbnailJobs = HashMap<Int, Job>()

    /**
     * Ownership-safe bounded in-memory thumbnail cache (12 MB cap).
     * Never calls Bitmap.recycle() while Compose ImageBitmap may still hold a reference.
     */
    private val thumbnailCache = object : LruCache<Int, Bitmap>(MAX_THUMBNAIL_CACHE_BYTES) {
        override fun sizeOf(key: Int, value: Bitmap): Int =
            value.allocationByteCount.coerceAtLeast(1)

        override fun entryRemoved(
            evicted: Boolean,
            key: Int,
            oldValue: Bitmap,
            newValue: Bitmap?,
        ) {
            if (evicted && newValue == null) {
                _uiState.update { state ->
                    if (key in state.thumbnails) {
                        state.copy(thumbnails = state.thumbnails - key)
                    } else {
                        state
                    }
                }
            }
        }
    }

    init {
        observeSourceBookmarks()
        openDocument(password = null)
    }

    private fun observeSourceBookmarks() {
        viewModelScope.launch {
            bookmarkRepository.observeBookmarks(sourceUriString).collect { bookmarks ->
                existingBookmarks = bookmarks
                _uiState.update { state ->
                    state.copy(
                        reviewSummary = computeReviewSummary(
                            originalPageCount = state.originalPageCount,
                            pages = state.pages,
                            bookmarks = existingBookmarks,
                        ),
                    )
                }
            }
        }
    }

    fun retryLoad() {
        val currentPwdCopy = activePassword?.let { PdfPassword(it.asCharArrayCopy()) }
        openDocument(password = currentPwdCopy)
    }

    fun submitPassword(password: PdfPassword) {
        _uiState.update { state ->
            state.copy(
                passwordPrompt = state.passwordPrompt?.copy(
                    errorMessage = null,
                    isSubmitting = true,
                ),
            )
        }
        openDocument(password = password)
    }

    fun dismissPasswordPrompt() {
        _uiState.update { state ->
            state.copy(
                passwordPrompt = null,
                isLoadingDocument = false,
                loadError = if (state.pages.isEmpty()) {
                    PdfError.PasswordRequired(state.sourceDisplayName.ifBlank { null })
                } else {
                    state.loadError
                },
            )
        }
    }

    private fun openDocument(password: PdfPassword?) {
        openJob?.cancel()
        openJob = viewModelScope.launch {
            val safeName = withContext(dispatchers.io) {
                safUriHelper.queryDisplayName(sourceUri)
            }
            _uiState.update {
                it.copy(
                    sourceDisplayName = safeName,
                    isLoadingDocument = true,
                    loadError = null,
                )
            }

            try {
                val resolvedResult = withContext(dispatchers.io) {
                    sourceResolver.resolveSeekable(sourceUri)
                }
                when (resolvedResult) {
                    is QuireResult.Failure -> {
                        password?.clear()
                        _uiState.update {
                            it.copy(
                                isLoadingDocument = false,
                                loadError = resolvedResult.error,
                                passwordPrompt = null,
                            )
                        }
                        return@launch
                    }

                    is QuireResult.Success -> {
                        val resolved = resolvedResult.data
                        val sessionResult = withContext(dispatchers.io) {
                            readEngine.openSession(resolved, password)
                        }
                        when (sessionResult) {
                            is QuireResult.Success -> {
                                closeActiveReadHandles()
                                activeSource = resolved
                                activeSession = sessionResult.data
                                if (password != null) {
                                    activePassword?.clear()
                                    activePassword = password
                                }
                                clearThumbnailCache()
                                val totalPages = sessionResult.data.info.pageCount.coerceAtLeast(0)
                                val initialPages = List(totalPages) { idx ->
                                    OrganizerPageItem(id = idx, sourcePageIndex = idx)
                                }
                                undoSnapshot = null
                                _uiState.update { state ->
                                    state.copy(
                                        sourceDisplayName = resolved.displayName.ifBlank { safeName },
                                        isLoadingDocument = false,
                                        loadError = null,
                                        passwordPrompt = null,
                                        originalPageCount = totalPages,
                                        pages = initialPages,
                                        selectedPageIds = emptySet(),
                                        thumbnails = emptyMap(),
                                        canUndoDelete = false,
                                        reviewSummary = computeReviewSummary(
                                            originalPageCount = totalPages,
                                            pages = initialPages,
                                            bookmarks = existingBookmarks,
                                        ),
                                    )
                                }
                            }

                            is QuireResult.Failure -> {
                                resolved.close()
                                password?.clear()
                                when (val err = sessionResult.error) {
                                    is PdfError.PasswordRequired -> {
                                        _uiState.update {
                                            it.copy(
                                                isLoadingDocument = false,
                                                passwordPrompt = OrganizerPasswordPrompt(
                                                    documentName = err.safeDisplayName ?: safeName,
                                                    errorMessage = null,
                                                    isSubmitting = false,
                                                ),
                                            )
                                        }
                                    }

                                    PdfError.InvalidPassword -> {
                                        _uiState.update {
                                            it.copy(
                                                isLoadingDocument = false,
                                                passwordPrompt = OrganizerPasswordPrompt(
                                                    documentName = safeName,
                                                    errorMessage = err.toUserMessage(),
                                                    isSubmitting = false,
                                                ),
                                            )
                                        }
                                    }

                                    else -> {
                                        _uiState.update {
                                            it.copy(
                                                isLoadingDocument = false,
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

    fun requestThumbnail(sourcePageIndex: Int, targetWidthPx: Int = DEFAULT_THUMBNAIL_WIDTH_PX) {
        val session = activeSession ?: return
        synchronized(cacheLock) {
            if (thumbnailCache.get(sourcePageIndex) != null || !inFlightThumbnails.add(sourcePageIndex)) {
                return
            }
        }

        val job = viewModelScope.launch {
            try {
                val result = withContext(dispatchers.io) {
                    session.renderPage(
                        pageIndex = sourcePageIndex,
                        target = RenderTarget(targetWidthPx = targetWidthPx.coerceAtLeast(64)),
                    )
                }
                if (result is QuireResult.Success) {
                    synchronized(cacheLock) {
                        thumbnailCache.put(sourcePageIndex, result.data)
                    }
                    _uiState.update { state ->
                        state.copy(thumbnails = state.thumbnails + (sourcePageIndex to result.data))
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                synchronized(cacheLock) {
                    inFlightThumbnails.remove(sourcePageIndex)
                    thumbnailJobs.remove(sourcePageIndex)
                }
            }
        }

        synchronized(cacheLock) {
            thumbnailJobs[sourcePageIndex] = job
        }
    }

    fun toggleSelection(pageId: Int) {
        _uiState.update { state ->
            if (state.pages.none { it.id == pageId }) return@update state
            val nextSelection = if (pageId in state.selectedPageIds) {
                state.selectedPageIds - pageId
            } else {
                state.selectedPageIds + pageId
            }
            state.copy(selectedPageIds = nextSelection)
        }
    }

    fun selectAll() {
        _uiState.update { state ->
            state.copy(selectedPageIds = state.pages.map { it.id }.toSet())
        }
    }

    fun clearSelection() {
        _uiState.update { state ->
            state.copy(selectedPageIds = emptySet())
        }
    }

    fun movePageEarlier(pageId: Int) {
        val currentIndex = _uiState.value.pages.indexOfFirst { it.id == pageId }
        if (currentIndex > 0) {
            movePage(currentIndex, currentIndex - 1)
        }
    }

    fun movePageLater(pageId: Int) {
        val pages = _uiState.value.pages
        val currentIndex = pages.indexOfFirst { it.id == pageId }
        if (currentIndex in 0 until pages.lastIndex) {
            movePage(currentIndex, currentIndex + 1)
        }
    }

    fun moveSelectedEarlier() {
        val selected = _uiState.value.selectedPageIds
        if (selected.size == 1) {
            movePageEarlier(selected.first())
        }
    }

    fun moveSelectedLater() {
        val selected = _uiState.value.selectedPageIds
        if (selected.size == 1) {
            movePageLater(selected.first())
        }
    }

    fun movePage(fromIndex: Int, toIndex: Int) {
        _uiState.update { state ->
            if (fromIndex == toIndex) return@update state
            if (fromIndex !in state.pages.indices || toIndex !in state.pages.indices) return@update state
            val mutable = state.pages.toMutableList()
            val moved = mutable.removeAt(fromIndex)
            mutable.add(toIndex, moved)
            state.withUpdatedPages(mutable)
        }
    }

    fun rotateSelectedCw() {
        rotateSelectedBy { it.rotatedCw() }
    }

    fun rotateSelectedCcw() {
        rotateSelectedBy { it.rotatedCcw() }
    }

    fun rotateSelected180() {
        rotateSelectedBy { RotationDegrees.fromDegrees(it.degrees + 180) }
    }

    fun rotatePageCw(pageId: Int) {
        _uiState.update { state ->
            val updated = state.pages.map { item ->
                if (item.id == pageId) {
                    item.copy(additionalRotation = item.additionalRotation.rotatedCw())
                } else {
                    item
                }
            }
            state.withUpdatedPages(updated)
        }
    }

    private fun rotateSelectedBy(transform: (RotationDegrees) -> RotationDegrees) {
        _uiState.update { state ->
            val selected = state.selectedPageIds
            if (selected.isEmpty()) return@update state
            val updated = state.pages.map { item ->
                if (item.id in selected) {
                    item.copy(additionalRotation = transform(item.additionalRotation))
                } else {
                    item
                }
            }
            state.withUpdatedPages(updated)
        }
    }

    fun deleteSelected() {
        _uiState.update { state ->
            val selected = state.selectedPageIds
            if (selected.isEmpty()) return@update state

            val remaining = state.pages.filterNot { it.id in selected }
            if (remaining.isEmpty()) {
                return@update state.copy(
                    snackbarMessage = nextSnackbar(
                        text = "Cannot delete the last remaining page. A PDF must have at least one page.",
                    ),
                )
            }

            val deletedCount = state.pages.size - remaining.size
            undoSnapshot = UndoDeleteSnapshot(
                previousPages = state.pages,
                deletedCount = deletedCount,
            )
            val label = if (deletedCount == 1) "Deleted 1 page" else "Deleted $deletedCount pages"
            state.withUpdatedPages(remaining).copy(
                selectedPageIds = emptySet(),
                canUndoDelete = true,
                snackbarMessage = nextSnackbar(
                    text = label,
                    actionLabel = "Undo",
                    isUndoDelete = true,
                ),
            )
        }
    }

    fun undoLastDelete() {
        val snapshot = undoSnapshot ?: return
        undoSnapshot = null
        _uiState.update { state ->
            state.withUpdatedPages(snapshot.previousPages).copy(
                canUndoDelete = false,
                snackbarMessage = null,
            )
        }
    }

    fun currentTransformSpecs(): List<PageTransformSpec> =
        _uiState.value.pages.map { it.toTransformSpec() }

    /**
     * Runs [PdfMutationEngine.organizePages] on the current plan and prepares a validated
     * [PendingPdfOutput] ready for Save a Copy via SAF.
     */
    fun prepareOrganizeExport() {
        val state = _uiState.value
        if (state.pages.isEmpty() || activeOperationJob?.isActive == true) return
        val specs = state.pages.map { it.toTransformSpec() }
        val oldToNew = buildOldToNewPageMap(state.originalPageCount, state.pages)
        runMutationJob(
            title = "Organizing pages",
            specs = specs,
            isExtract = false,
            oldToNewPageMap = oldToNew,
        )
    }

    /**
     * Extracts only the currently selected pages (preserving their current order and rotations)
     * into a separate new copy via [PdfMutationEngine.organizePages].
     */
    fun prepareExtractSelected() {
        val state = _uiState.value
        if (state.selectedPageIds.isEmpty() || activeOperationJob?.isActive == true) return
        val selectedSpecs = state.pages
            .filter { it.id in state.selectedPageIds }
            .map { it.toTransformSpec() }
        if (selectedSpecs.isEmpty()) return

        runMutationJob(
            title = "Extracting selected pages",
            specs = selectedSpecs,
            isExtract = true,
            oldToNewPageMap = emptyMap(),
        )
    }

    private fun runMutationJob(
        title: String,
        specs: List<PageTransformSpec>,
        isExtract: Boolean,
        oldToNewPageMap: Map<Int, Int?>,
    ) {
        activeOperationJob?.cancel()
        activeOperationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeOperationTitle = title,
                    activeProgress = PdfOperationProgress(PdfOperationStage.PREPARING),
                    exportSuccess = null,
                )
            }
            val passwordCopy = activePassword?.let { PdfPassword(it.asCharArrayCopy()) }
            try {
                val result = mutationEngine.organizePages(
                    sourceUri = sourceUri,
                    pageSpecs = specs,
                    password = passwordCopy,
                    onProgress = { progress ->
                        _uiState.update { it.copy(activeProgress = progress) }
                    },
                )
                when (result) {
                    is QuireResult.Success -> {
                        val output = result.data
                        val allWarnings = (output.warnings + result.warnings).distinct()
                        val suggestedName = if (isExtract) {
                            deriveExtractFileName(_uiState.value.sourceDisplayName)
                        } else {
                            output.suggestedFileName
                        }
                        _uiState.update {
                            it.copy(
                                activeProgress = null,
                                pendingExport = OrganizerPendingExport(
                                    output = output,
                                    suggestedFileName = suggestedName,
                                    isExtract = isExtract,
                                    oldToNewPageMap = oldToNewPageMap,
                                    warnings = allWarnings,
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
     * Streams the validated durable pending output into the SAF destination URI selected by
     * the user. Retains the pending output on failure so the user can retry safely.
     */
    fun exportPendingToDestination(destinationUri: Uri) {
        val pending = _uiState.value.pendingExport ?: return
        if (activeOperationJob?.isActive == true) return

        activeOperationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeOperationTitle = "Saving PDF copy",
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
                        val destinationUriStr = destinationUri.toString()
                        val bookmarkRemapped = if (!pending.isExtract && pending.oldToNewPageMap.isNotEmpty()) {
                            applyBookmarkRemap(
                                destinationUriString = destinationUriStr,
                                oldToNewPageMap = pending.oldToNewPageMap,
                            )
                            onBookmarksRemapped(pending.oldToNewPageMap)
                            true
                        } else {
                            false
                        }
                        val savedName = withContext(dispatchers.io) {
                            safUriHelper.queryDisplayName(destinationUri)
                        }.ifBlank { pending.suggestedFileName }

                        _uiState.update {
                            it.copy(
                                activeProgress = null,
                                pendingExport = null,
                                exportSuccess = OrganizerExportSuccess(
                                    fileName = savedName,
                                    destinationUriString = destinationUriStr,
                                    byteSize = exportResult.data,
                                    pageCount = pending.output.pageCount,
                                    isExtract = pending.isExtract,
                                    warnings = pending.warnings,
                                    bookmarkRemapped = bookmarkRemapped,
                                ),
                            )
                        }
                    }

                    is QuireResult.Failure -> {
                        // ADR-004: Retain pending output locally so the user can Retry Save / Discard.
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

    private suspend fun applyBookmarkRemap(
        destinationUriString: String,
        oldToNewPageMap: Map<Int, Int?>,
    ) {
        if (destinationUriString == sourceUriString) {
            bookmarkRepository.remapBookmarksForDocument(sourceUriString, oldToNewPageMap)
        } else {
            // Original document is untouched; copy remapped bookmarks onto the newly saved copy.
            for (bookmark in existingBookmarks) {
                val mappedIndex = oldToNewPageMap[bookmark.pageIndex] ?: continue
                bookmarkRepository.toggleBookmark(
                    documentUri = destinationUriString,
                    pageIndex = mappedIndex,
                    defaultLabel = bookmark.label,
                )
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

    private fun PageOrganizerUiState.withUpdatedPages(
        updatedPages: List<OrganizerPageItem>,
    ): PageOrganizerUiState = copy(
        pages = updatedPages,
        reviewSummary = computeReviewSummary(
            originalPageCount = originalPageCount,
            pages = updatedPages,
            bookmarks = existingBookmarks,
        ),
    )

    private fun computeReviewSummary(
        originalPageCount: Int,
        pages: List<OrganizerPageItem>,
        bookmarks: List<PdfBookmark>,
    ): PageOrganizerReviewSummary {
        val newCount = pages.size
        val deletedCount = (originalPageCount - newCount).coerceAtLeast(0)
        val rotatedCount = pages.count { it.additionalRotation != RotationDegrees.DEG_0 }
        val isReordered = pages.zipWithNext().any { (first, second) ->
            first.sourcePageIndex > second.sourcePageIndex
        }
        val hasChanges = deletedCount > 0 || rotatedCount > 0 || isReordered

        val oldToNew = buildOldToNewPageMap(originalPageCount, pages)
        val affectedCount = bookmarks.count { oldToNew[it.pageIndex] != it.pageIndex }
        val droppedCount = bookmarks.count { oldToNew[it.pageIndex] == null }
        val remappedCount = (affectedCount - droppedCount).coerceAtLeast(0)

        val remapNotice = when {
            bookmarks.isNotEmpty() && affectedCount > 0 -> when {
                remappedCount > 0 && droppedCount > 0 ->
                    "$remappedCount bookmark(s) will remap to the new order; $droppedCount on deleted page(s) will be omitted."
                droppedCount > 0 ->
                    "$droppedCount bookmark(s) on deleted page(s) will be omitted in the saved copy."
                else ->
                    "$remappedCount bookmark(s) will automatically remap to the new page order."
            }
            isReordered || deletedCount > 0 ->
                "Page positions changed — bookmarks remap automatically when saving a copy."
            else -> null
        }

        return PageOrganizerReviewSummary(
            originalPageCount = originalPageCount,
            newPageCount = newCount,
            deletedCount = deletedCount,
            rotatedCount = rotatedCount,
            isReordered = isReordered,
            hasChanges = hasChanges,
            existingBookmarkCount = bookmarks.size,
            affectedBookmarkCount = affectedCount,
            droppedBookmarkCount = droppedCount,
            bookmarkRemapNotice = remapNotice,
        )
    }

    private fun nextSnackbar(
        text: String,
        actionLabel: String? = null,
        isUndoDelete: Boolean = false,
    ): OrganizerSnackbarMessage = OrganizerSnackbarMessage(
        id = nextSnackbarId++,
        text = text,
        actionLabel = actionLabel,
        isUndoDelete = isUndoDelete,
    )

    private fun deriveExtractFileName(displayName: String): String {
        val base = displayName
            .substringBeforeLast('.', missingDelimiterValue = displayName)
            .ifBlank { "Quire_Document" }
        return "${base}_extracted.pdf"
    }

    private fun clearThumbnailCache() {
        synchronized(cacheLock) {
            thumbnailJobs.values.forEach { it.cancel() }
            thumbnailJobs.clear()
            inFlightThumbnails.clear()
            thumbnailCache.evictAll()
        }
    }

    private fun closeActiveReadHandles() {
        runCatching { activeSession?.close() }
        activeSession = null
        runCatching { activeSource?.close() }
        activeSource = null
    }

    override fun onCleared() {
        openJob?.cancel()
        activeOperationJob?.cancel()
        clearThumbnailCache()
        closeActiveReadHandles()
        activePassword?.clear()
        activePassword = null
        super.onCleared()
    }

    companion object {
        private const val MAX_THUMBNAIL_CACHE_BYTES: Int = 12 * 1024 * 1024
        private const val DEFAULT_THUMBNAIL_WIDTH_PX: Int = 240

        fun provideFactory(
            sourceUriString: String,
            sourceResolver: PdfSourceResolver,
            readEngine: PdfReadEngine,
            mutationEngine: PdfMutationEngine,
            stagingStore: StagingAndPendingStore,
            safUriHelper: SafUriHelper,
            bookmarkRepository: BookmarkRepository,
            dispatchers: QuireDispatchers,
            onBookmarksRemapped: (oldToNewPageMap: Map<Int, Int?>) -> Unit = {},
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(PageOrganizerViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return PageOrganizerViewModel(
                    sourceUriString = sourceUriString,
                    sourceResolver = sourceResolver,
                    readEngine = readEngine,
                    mutationEngine = mutationEngine,
                    stagingStore = stagingStore,
                    safUriHelper = safUriHelper,
                    bookmarkRepository = bookmarkRepository,
                    dispatchers = dispatchers,
                    onBookmarksRemapped = onBookmarksRemapped,
                ) as T
            }
        }
    }
}
