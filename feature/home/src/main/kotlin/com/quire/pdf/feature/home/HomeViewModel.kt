package com.quire.pdf.feature.home

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.database.RecentDocumentRepository
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.RecentDocument
import com.quire.pdf.core.ui.util.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ViewModel for Quire's Home landing screen.
 *
 * Strictly observes persisted Recents without parsing or opening every recent PDF on Home start,
 * surfaces durable pending-export recovery banners, and handles SAF / external intent document
 * grants honestly without silently deleting unavailable entries or external files.
 */
class HomeViewModel(
    private val recentDocumentRepository: RecentDocumentRepository,
    private val stagingStore: StagingAndPendingStore,
    private val safUriHelper: SafUriHelper,
    private val dispatchers: QuireDispatchers,
) : ViewModel() {

    private data class FilterState(
        val searchQuery: String = "",
        val isSearchExpanded: Boolean = false,
        val favoritesOnly: Boolean = false,
    )

    private data class RecentsSnapshot(
        val items: List<RecentDocument>,
        val isLoading: Boolean,
    )

    private data class TransientState(
        val pendingOutputs: List<PendingPdfOutput> = emptyList(),
        val exportingPendingId: String? = null,
        val exportProgress: PdfOperationProgress? = null,
        val unavailableDocumentDialog: RecentDocument? = null,
    )

    private val filterState = MutableStateFlow(FilterState())
    private val transientState = MutableStateFlow(TransientState())
    private val _events = Channel<HomeEvent>(Channel.BUFFERED)
    val events: Flow<HomeEvent> = _events.receiveAsFlow()

    @Volatile
    private var lastRemovedDocument: RecentDocument? = null

    private val recentsFlow: Flow<RecentsSnapshot> = filterState
        .map { it.searchQuery to it.favoritesOnly }
        .distinctUntilChanged()
        .flatMapLatest { (query, favoritesOnly) ->
            recentDocumentRepository.observeRecents(
                query = query.trim(),
                favoritesOnly = favoritesOnly,
            ).map { list ->
                RecentsSnapshot(items = list, isLoading = false)
            }
        }

    val uiState: StateFlow<HomeUiState> = combine(
        filterState,
        recentsFlow,
        transientState,
    ) { filter, recents, transient ->
        HomeUiState(
            searchQuery = filter.searchQuery,
            isSearchExpanded = filter.isSearchExpanded,
            favoritesOnly = filter.favoritesOnly,
            recents = recents.items,
            isLoadingRecents = recents.isLoading,
            pendingOutputs = transient.pendingOutputs,
            exportingPendingId = transient.exportingPendingId,
            exportProgress = transient.exportProgress,
            unavailableDocumentDialog = transient.unavailableDocumentDialog,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HomeUiState(),
    )

    init {
        refreshPendingOutputs()
    }

    /**
     * Queries durable pending outputs awaiting SAF export (e.g., after a crash or failed write).
     * Safe to invoke on startup and lifecycle resume.
     */
    fun refreshPendingOutputs() {
        viewModelScope.launch {
            val pending = withContext(dispatchers.io) {
                stagingStore.listPendingOutputs()
                    .sortedByDescending { it.createdEpochMs }
            }
            transientState.update { it.copy(pendingOutputs = pending) }
        }
    }

    fun onSearchQueryChange(query: String) {
        filterState.update { it.copy(searchQuery = query) }
    }

    fun onToggleSearchExpanded(expanded: Boolean) {
        filterState.update { current ->
            current.copy(
                isSearchExpanded = expanded,
                searchQuery = if (expanded) current.searchQuery else "",
            )
        }
    }

    fun onFilterSelected(favoritesOnly: Boolean) {
        filterState.update { it.copy(favoritesOnly = favoritesOnly) }
    }

    /**
     * Handles a PDF URI returned by Android's SAF [androidx.activity.result.contract.ActivityResultContracts.OpenDocument]
     * picker or an external `ACTION_VIEW` / `ACTION_SEND` intent.
     *
     * A `null` URI (user cancelled the picker) is a clean no-op.
     */
    fun handleSelectedDocument(
        uri: Uri?,
        intentFlags: Int = DEFAULT_OPEN_DOCUMENT_FLAGS,
    ) {
        if (uri == null) return
        viewModelScope.launch {
            processOpenedUri(uri = uri, intentFlags = intentFlags, replaceUnavailableUri = null)
        }
    }

    /**
     * Convenience entrypoint for `MainActivity` external `ACTION_VIEW` / `ACTION_SEND` intents.
     * Respects temporary or read-only URI grants honestly.
     */
    fun handleExternalDocumentUri(
        uri: Uri,
        intentFlags: Int,
    ) {
        handleSelectedDocument(uri = uri, intentFlags = intentFlags)
    }

    /**
     * Handles the SAF picker result when the user taps "Choose File Again" from the
     * unavailable-document recovery dialog.
     */
    fun handleReplacementDocument(
        unavailableUriString: String,
        replacementUri: Uri?,
        intentFlags: Int = DEFAULT_OPEN_DOCUMENT_FLAGS,
    ) {
        dismissUnavailableDialog()
        if (replacementUri == null) return
        viewModelScope.launch {
            processOpenedUri(
                uri = replacementUri,
                intentFlags = intentFlags,
                replaceUnavailableUri = unavailableUriString,
            )
        }
    }

    private suspend fun processOpenedUri(
        uri: Uri,
        intentFlags: Int,
        replaceUnavailableUri: String?,
    ) {
        val uriString = uri.toString()
        val resolution = withContext(dispatchers.io) {
            val access = safUriHelper.inspectAndPersistIfGranted(uri, intentFlags)
            val accessState = access.toDocumentAccessState()
            if (!access.canRead) {
                if (recentDocumentRepository.getByUri(uriString) != null) {
                    recentDocumentRepository.markAccessState(uriString, DocumentAccessState.UNAVAILABLE)
                }
                return@withContext null
            }

            val displayName = safUriHelper.queryDisplayName(uri)
            val fileSizeBytes = safUriHelper.queryFileSizeBytes(uri)
            val versionHint = safUriHelper.queryVersionHint(uri)
            val existing = recentDocumentRepository.getByUri(uriString)
            val previousUnavailable = replaceUnavailableUri
                ?.takeIf { it != uriString }
                ?.let { recentDocumentRepository.getByUri(it) }

            recentDocumentRepository.upsertOpenedDocument(
                uriString = uriString,
                displayName = displayName,
                mimeType = PDF_MIME_TYPE,
                fileSizeBytes = fileSizeBytes,
                pageCount = existing?.pageCount,
                accessState = accessState,
                thumbnailKey = existing?.thumbnailKey,
                sourceVersionHint = versionHint,
            )

            if (previousUnavailable != null) {
                if (previousUnavailable.isFavorite && existing == null) {
                    recentDocumentRepository.setFavorite(uriString, true)
                }
                recentDocumentRepository.remove(previousUnavailable.uriString)
            }

            val updated = recentDocumentRepository.getByUri(uriString)
            updated?.lastReadPageIndex ?: existing?.lastReadPageIndex ?: 0
        }

        if (resolution == null) {
            _events.send(HomeEvent.ShowSnackbar(PdfError.PermissionRevoked.toUserMessage()))
        } else {
            _events.send(HomeEvent.OpenViewer(uriString = uriString, initialPageIndex = resolution))
        }
    }

    /**
     * Handles tapping a recent entry. Only probes access for the tapped document—never on Home startup.
     * Unavailable or revoked entries open the recovery dialog instead of being silently removed.
     */
    fun onRecentDocumentClicked(document: RecentDocument) {
        if (document.accessState == DocumentAccessState.UNAVAILABLE) {
            transientState.update { it.copy(unavailableDocumentDialog = document) }
            return
        }

        viewModelScope.launch {
            val canRead = withContext(dispatchers.io) {
                val uri = Uri.parse(document.uriString)
                val access = safUriHelper.inspectAccess(uri)
                if (!access.canRead) {
                    recentDocumentRepository.markAccessState(
                        uriString = document.uriString,
                        accessState = DocumentAccessState.UNAVAILABLE,
                    )
                    false
                } else {
                    true
                }
            }

            if (!canRead) {
                transientState.update {
                    it.copy(
                        unavailableDocumentDialog = document.copy(
                            accessState = DocumentAccessState.UNAVAILABLE,
                        ),
                    )
                }
            } else {
                _events.send(
                    HomeEvent.OpenViewer(
                        uriString = document.uriString,
                        initialPageIndex = document.lastReadPageIndex,
                    ),
                )
            }
        }
    }

    fun dismissUnavailableDialog() {
        transientState.update { it.copy(unavailableDocumentDialog = null) }
    }

    fun onToggleFavorite(document: RecentDocument) {
        viewModelScope.launch {
            withContext(dispatchers.io) {
                recentDocumentRepository.setFavorite(
                    uriString = document.uriString,
                    isFavorite = !document.isFavorite,
                )
            }
        }
    }

    /**
     * Removes a document reference from Quire's local Recents database.
     * Never deletes or modifies the external PDF file.
     */
    fun onRemoveFromRecents(document: RecentDocument) {
        lastRemovedDocument = document
        transientState.update { current ->
            if (current.unavailableDocumentDialog?.uriString == document.uriString) {
                current.copy(unavailableDocumentDialog = null)
            } else {
                current
            }
        }
        viewModelScope.launch {
            withContext(dispatchers.io) {
                recentDocumentRepository.remove(document.uriString)
            }
            _events.send(
                HomeEvent.ShowSnackbar(
                    message = "Removed \"${document.displayName}\" from Recents",
                    actionLabel = "Undo",
                    undoRemoveUri = document.uriString,
                ),
            )
        }
    }

    fun undoLastRemove() {
        val removed = lastRemovedDocument ?: return
        lastRemovedDocument = null
        viewModelScope.launch {
            withContext(dispatchers.io) {
                recentDocumentRepository.upsertOpenedDocument(
                    uriString = removed.uriString,
                    displayName = removed.displayName,
                    mimeType = removed.mimeType,
                    fileSizeBytes = removed.fileSizeBytes,
                    pageCount = removed.pageCount,
                    accessState = removed.accessState,
                    thumbnailKey = removed.thumbnailKey,
                    sourceVersionHint = removed.sourceVersionHint,
                )
                if (removed.lastReadPageIndex > 0 || removed.pageCount != null) {
                    recentDocumentRepository.updateLastReadPage(
                        uriString = removed.uriString,
                        pageIndex = removed.lastReadPageIndex,
                        pageCount = removed.pageCount,
                    )
                }
                if (removed.isFavorite) {
                    recentDocumentRepository.setFavorite(removed.uriString, true)
                }
            }
        }
    }

    /**
     * Streams a durable pending output to a user-selected SAF destination URI.
     * If destination writing fails, the durable pending file stays intact for retry.
     */
    fun exportPendingOutput(pendingId: String, destinationUri: Uri?) {
        if (destinationUri == null) return
        viewModelScope.launch {
            transientState.update {
                it.copy(
                    exportingPendingId = pendingId,
                    exportProgress = PdfOperationProgress(stage = PdfOperationStage.EXPORTING),
                )
            }
            try {
                val result = withContext(dispatchers.io) {
                    stagingStore.exportPendingToUri(
                        pendingId = pendingId,
                        destinationUri = destinationUri,
                    ) { progress ->
                        transientState.update { current -> current.copy(exportProgress = progress) }
                    }
                }
                val refreshed = withContext(dispatchers.io) {
                    stagingStore.listPendingOutputs().sortedByDescending { it.createdEpochMs }
                }
                transientState.update {
                    it.copy(
                        pendingOutputs = refreshed,
                        exportingPendingId = null,
                        exportProgress = null,
                    )
                }
                when (result) {
                    is QuireResult.Success -> {
                        _events.send(HomeEvent.ShowSnackbar("Saved PDF copy successfully."))
                    }
                    is QuireResult.Failure -> {
                        _events.send(HomeEvent.ShowSnackbar(result.error.toUserMessage()))
                    }
                }
            } catch (ce: CancellationException) {
                transientState.update { it.copy(exportingPendingId = null, exportProgress = null) }
                throw ce
            }
        }
    }

    fun discardPendingOutput(pendingId: String) {
        viewModelScope.launch {
            val refreshed = withContext(dispatchers.io) {
                stagingStore.discardPending(pendingId)
                stagingStore.listPendingOutputs().sortedByDescending { it.createdEpochMs }
            }
            transientState.update { it.copy(pendingOutputs = refreshed) }
            _events.send(HomeEvent.ShowSnackbar("Discarded unsaved export."))
        }
    }

    companion object {
        const val PDF_MIME_TYPE: String = "application/pdf"

        const val DEFAULT_OPEN_DOCUMENT_FLAGS: Int =
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION

        fun factory(
            recentDocumentRepository: RecentDocumentRepository,
            stagingStore: StagingAndPendingStore,
            safUriHelper: SafUriHelper,
            dispatchers: QuireDispatchers,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(HomeViewModel::class.java)) {
                    "Unknown ViewModel class: ${modelClass.name}"
                }
                return HomeViewModel(
                    recentDocumentRepository = recentDocumentRepository,
                    stagingStore = stagingStore,
                    safUriHelper = safUriHelper,
                    dispatchers = dispatchers,
                ) as T
            }
        }
    }
}
