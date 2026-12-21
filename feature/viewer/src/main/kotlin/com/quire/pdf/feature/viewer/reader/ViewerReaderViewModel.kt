package com.quire.pdf.feature.viewer.reader

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.UriAccess
import com.quire.pdf.core.database.BookmarkRepository
import com.quire.pdf.core.database.PreferencesRepository
import com.quire.pdf.core.database.RecentDocumentRepository
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.ReadingMode
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.pdfengine.PdfReadSession
import com.quire.pdf.core.pdfengine.RenderTarget
import com.quire.pdf.core.ui.util.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * State holder for the offline PDF reading experience (`:feature:viewer/reader`).
 *
 * Responsibilities:
 * - Resolves seekable [ResolvedPdfSource] handles and opens/closes [PdfReadSession] cleanly.
 * - Handles password-protected PDFs while clearing every [PdfPassword] immediately after attempt.
 * - Restores `initialPageIndex` (or Room `lastReadPageIndex`) and debounces page changes (500 ms).
 * - Renders only visible pages + ±1 prefetch window via [PageBitmapCache], cancelling stale jobs on fling.
 * - Runs debounced local text search with immediate cancellation of superseded queries.
 * - Lazily extracts document outlines and observes reactive bookmarks.
 */
class ViewerReaderViewModel(
    private val uriString: String,
    private val initialPageIndex: Int = 0,
    private val pdfSourceResolver: PdfSourceResolver,
    private val pdfReadEngine: PdfReadEngine,
    private val recentDocumentRepository: RecentDocumentRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val preferencesRepository: PreferencesRepository,
    private val safUriHelper: SafUriHelper,
    private val dispatchers: QuireDispatchers,
    private val pageBitmapCache: PageBitmapCache,
    private val uriParser: (String) -> Uri = Uri::parse,
    private val pagePersistDebounceMs: Long = DEFAULT_PAGE_PERSIST_DEBOUNCE_MS,
    private val searchDebounceMs: Long = DEFAULT_SEARCH_DEBOUNCE_MS,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ViewerReaderUiState(uriString = uriString))
    val uiState: StateFlow<ViewerReaderUiState> = _uiState.asStateFlow()

    private val sessionLock = Any()
    private var activeSession: PdfReadSession? = null
    private var pendingSource: ResolvedPdfSource? = null
    private var sessionReleasedForBackground: Boolean = false

    private val renderLock = Any()
    private val renderJobs = mutableMapOf<Int, Job>()
    private val renderJobWidths = mutableMapOf<Int, Int>()
    private var activeRetentionRange: IntRange = IntRange.EMPTY
    private var lastVisiblePages: List<Int> = emptyList()
    private var lastRenderWidthPx: Int = 0

    private var loadJob: Job? = null
    private var persistPageJob: Job? = null
    private var searchJob: Job? = null
    private var outlineJob: Job? = null

    private var userOverrodeReadingMode: Boolean = false
    private val jumpTokenGenerator = AtomicLong(0L)

    init {
        observePreferences()
        observeBookmarks()
        loadDocument(resumePageOverride = null)
    }

    private fun observePreferences() {
        viewModelScope.launch(dispatchers.io) {
            preferencesRepository.preferences.collect { prefs ->
                _uiState.update { state ->
                    state.copy(
                        readingMode = if (userOverrodeReadingMode) {
                            state.readingMode
                        } else {
                            prefs.defaultReadingMode
                        },
                        keepScreenOn = prefs.keepScreenOnWhileReading,
                    )
                }
            }
        }
    }

    private fun observeBookmarks() {
        viewModelScope.launch(dispatchers.io) {
            bookmarkRepository.observeBookmarks(uriString).collect { bookmarks ->
                _uiState.update { it.copy(bookmarks = bookmarks) }
            }
        }
    }

    fun retryLoad() {
        cancelAllWork()
        closeResources()
        pageBitmapCache.evictAll()
        val resumePage = _uiState.value.currentPageIndex.takeIf { it > 0 }
        _uiState.update {
            it.copy(
                loadState = DocumentLoadState.Loading(),
                renderedPages = emptyMap(),
                loadingPageIndices = emptySet(),
                outline = OutlineUiState(),
                search = SearchUiState(),
            )
        }
        loadDocument(resumePageOverride = resumePage)
    }

    /**
     * Submits [password] to unlock an encrypted PDF. Always zeroes [password] in `finally`.
     */
    fun submitPassword(password: PdfPassword) {
        loadJob?.cancel()
        _uiState.update { state ->
            val currentPrompt = state.loadState as? DocumentLoadState.PasswordPrompt
            state.copy(
                loadState = DocumentLoadState.PasswordPrompt(
                    documentName = currentPrompt?.documentName ?: state.displayName.ifBlank { null },
                    errorMessage = null,
                    isSubmitting = true,
                ),
            )
        }

        val job = viewModelScope.launch(dispatchers.io) {
            try {
                val existingSource = synchronized(sessionLock) { pendingSource }
                val source = if (existingSource != null) {
                    existingSource
                } else {
                    val uri = uriParser(uriString)
                    when (val resolved = pdfSourceResolver.resolveSeekable(uri) { progress ->
                        _uiState.update {
                            if (it.loadState is DocumentLoadState.Loading) {
                                it.copy(loadState = DocumentLoadState.Loading(progress))
                            } else {
                                it
                            }
                        }
                    }) {
                        is QuireResult.Success -> {
                            synchronized(sessionLock) {
                                pendingSource = resolved.data
                            }
                            resolved.data
                        }
                        is QuireResult.Failure -> {
                            handleLoadFailure(resolved.error)
                            return@launch
                        }
                    }
                }

                openSessionWithSource(
                    source = source,
                    password = password,
                    resumePageOverride = null,
                )
            } finally {
                password.clear()
            }
        }
        job.invokeOnCompletion { password.clear() }
        loadJob = job
    }

    fun dismissPasswordPrompt() {
        loadJob?.cancel()
        closePendingSourceOnly()
        val docName = _uiState.value.displayName.ifBlank { null }
        _uiState.update {
            it.copy(
                loadState = DocumentLoadState.Error(
                    error = PdfError.PasswordRequired(docName),
                    canRetry = true,
                ),
            )
        }
    }

    /**
     * Updates the active 0-based reading page index and schedules a 500 ms debounced write to
     * [RecentDocumentRepository.updateLastReadPage].
     */
    fun onCurrentPageChanged(pageIndex: Int) {
        val state = _uiState.value
        if (!state.isReady || state.pageCount <= 0) return
        val clamped = pageIndex.coerceIn(0, state.pageCount - 1)
        if (clamped == state.currentPageIndex) return

        _uiState.update { it.copy(currentPageIndex = clamped) }
        scheduleDebouncedLastReadPagePersist(clamped, state.pageCount)
    }

    /**
     * Requests rendering of [visiblePageIndices] plus a ±1 page prefetch window at [targetWidthPx].
     * Cancels in-flight render jobs outside the active window or rendered at a stale width.
     */
    fun onVisiblePagesChanged(visiblePageIndices: List<Int>, targetWidthPx: Int) {
        val session = synchronized(sessionLock) { activeSession } ?: return
        val pageCount = _uiState.value.pageCount
        if (pageCount <= 0 || visiblePageIndices.isEmpty() || targetWidthPx <= 0) return

        val clampedWidth = targetWidthPx.coerceIn(MIN_RENDER_WIDTH_PX, MAX_RENDER_WIDTH_PX)
        val clampedVisible = visiblePageIndices
            .map { it.coerceIn(0, pageCount - 1) }
            .distinct()
            .sorted()
        val minVisible = clampedVisible.first()
        val maxVisible = clampedVisible.last()

        val desiredWindow = (minVisible - PREFETCH_RADIUS).coerceAtLeast(0)..
            (maxVisible + PREFETCH_RADIUS).coerceAtMost(pageCount - 1)
        val retentionWindow = (minVisible - RETENTION_RADIUS).coerceAtLeast(0)..
            (maxVisible + RETENTION_RADIUS).coerceAtMost(pageCount - 1)

        val pagesToLaunch = mutableListOf<Int>()
        val cacheHits = mutableMapOf<Int, Bitmap>()
        val placeholders = mutableMapOf<Int, Bitmap>()

        synchronized(renderLock) {
            lastVisiblePages = clampedVisible
            lastRenderWidthPx = clampedWidth
            activeRetentionRange = retentionWindow

            val stalePages = renderJobs.keys.filter { pageIdx ->
                pageIdx !in desiredWindow || renderJobWidths[pageIdx] != clampedWidth
            }
            for (stalePage in stalePages) {
                renderJobs.remove(stalePage)?.cancel()
                renderJobWidths.remove(stalePage)
            }

            // Render visible pages first, then immediate prefetch neighbors.
            val orderedDesired = buildList {
                addAll(clampedVisible)
                val prev = minVisible - 1
                if (prev in desiredWindow && prev !in clampedVisible) add(prev)
                val next = maxVisible + 1
                if (next in desiredWindow && next !in clampedVisible) add(next)
            }

            for (pageIndex in orderedDesired) {
                val key = PageCacheKey(
                    pageIndex = pageIndex,
                    targetWidthPx = clampedWidth,
                    documentKey = uriString,
                )
                val cached = pageBitmapCache.get(key)
                if (cached != null) {
                    cacheHits[pageIndex] = cached
                    continue
                }
                val existingJob = renderJobs[pageIndex]
                if (existingJob != null && existingJob.isActive && renderJobWidths[pageIndex] == clampedWidth) {
                    continue
                }
                pageBitmapCache.getAnyForPage(pageIndex, uriString)?.let { fallback ->
                    placeholders[pageIndex] = fallback
                }
                pagesToLaunch += pageIndex
            }
        }

        _uiState.update { state ->
            val pruned = state.renderedPages
                .filterKeys { it in retentionWindow }
                .toMutableMap()
            for ((idx, bmp) in placeholders) {
                pruned.putIfAbsent(idx, bmp)
            }
            pruned.putAll(cacheHits)
            val cleanedLoading = state.loadingPageIndices.filterTo(mutableSetOf()) { it in desiredWindow }
            state.copy(
                renderedPages = pruned,
                loadingPageIndices = cleanedLoading,
            )
        }

        for (pageIndex in pagesToLaunch) {
            launchPageRender(session = session, pageIndex = pageIndex, targetWidthPx = clampedWidth)
        }
    }

    fun openSearch() {
        _uiState.update { state ->
            state.copy(
                isImmersive = false,
                search = state.search.copy(isOpen = true),
            )
        }
    }

    fun closeSearch() {
        searchJob?.cancel()
        searchJob = null
        _uiState.update { state ->
            state.copy(
                search = SearchUiState(
                    isOpen = false,
                    isSearchSupported = state.search.isSearchSupported,
                ),
            )
        }
    }

    /**
     * Debounces local text search and immediately cancels any previously running search query.
     */
    fun onSearchQueryChanged(query: String) {
        searchJob?.cancel()
        searchJob = null

        val state = _uiState.value
        if (!state.search.isSearchSupported) {
            _uiState.update {
                it.copy(
                    search = it.search.copy(
                        query = query,
                        isSearching = false,
                        matches = emptyList(),
                        matchesByPage = emptyMap(),
                        activeMatchIndex = -1,
                        errorMessage = null,
                    ),
                )
            }
            return
        }

        if (query.isBlank()) {
            _uiState.update {
                it.copy(
                    search = it.search.copy(
                        query = query,
                        isSearching = false,
                        matches = emptyList(),
                        matchesByPage = emptyMap(),
                        activeMatchIndex = -1,
                        errorMessage = null,
                    ),
                )
            }
            return
        }

        val session = synchronized(sessionLock) { activeSession } ?: return
        _uiState.update {
            it.copy(
                search = it.search.copy(
                    query = query,
                    isSearching = true,
                    errorMessage = null,
                ),
            )
        }

        val trimmed = query.trim()
        searchJob = viewModelScope.launch(dispatchers.io) {
            delay(searchDebounceMs)
            currentCoroutineContext().ensureActive()

            when (val result = session.search(trimmed)) {
                is QuireResult.Success -> {
                    currentCoroutineContext().ensureActive()
                    val matches = result.data
                    val grouped = matches
                        .mapIndexed { idx, match -> IndexedSearchMatch(idx, match) }
                        .groupBy { it.match.pageIndex }

                    val currentPage = _uiState.value.currentPageIndex
                    val initialActiveIndex = if (matches.isEmpty()) {
                        -1
                    } else {
                        val atOrAfterCurrent = matches.indexOfFirst { it.pageIndex >= currentPage }
                        if (atOrAfterCurrent >= 0) atOrAfterCurrent else 0
                    }

                    val targetMatchPage = matches.getOrNull(initialActiveIndex)?.pageIndex
                    val jumpEvent = targetMatchPage?.let { JumpNavigationEvent(it, nextJumpToken()) }

                    _uiState.update { current ->
                        current.copy(
                            currentPageIndex = targetMatchPage ?: current.currentPageIndex,
                            jumpNavigation = jumpEvent ?: current.jumpNavigation,
                            search = current.search.copy(
                                isSearching = false,
                                matches = matches,
                                matchesByPage = grouped,
                                activeMatchIndex = initialActiveIndex,
                                errorMessage = null,
                            ),
                        )
                    }
                    if (targetMatchPage != null) {
                        scheduleDebouncedLastReadPagePersist(targetMatchPage, _uiState.value.pageCount)
                    }
                }
                is QuireResult.Failure -> {
                    currentCoroutineContext().ensureActive()
                    _uiState.update { current ->
                        current.copy(
                            search = current.search.copy(
                                isSearching = false,
                                matches = emptyList(),
                                matchesByPage = emptyMap(),
                                activeMatchIndex = -1,
                                errorMessage = result.error.toUserMessage(),
                            ),
                        )
                    }
                }
            }
        }
    }

    fun nextSearchMatch() {
        stepSearchMatch(delta = 1)
    }

    fun previousSearchMatch() {
        stepSearchMatch(delta = -1)
    }

    private fun stepSearchMatch(delta: Int) {
        val state = _uiState.value
        val matches = state.search.matches
        if (matches.isEmpty()) return

        val nextIdx = if (state.search.activeMatchIndex !in matches.indices) {
            0
        } else {
            ((state.search.activeMatchIndex + delta) % matches.size + matches.size) % matches.size
        }
        val targetPage = matches[nextIdx].pageIndex
        val jumpEvent = JumpNavigationEvent(targetPage, nextJumpToken())

        _uiState.update { current ->
            current.copy(
                currentPageIndex = targetPage,
                jumpNavigation = jumpEvent,
                search = current.search.copy(activeMatchIndex = nextIdx),
            )
        }
        scheduleDebouncedLastReadPagePersist(targetPage, state.pageCount)
    }

    fun openOutlineSheet(tab: OutlineSheetTab = OutlineSheetTab.OUTLINE) {
        val needsOutlineLoad = !_uiState.value.outline.outlineLoaded && !_uiState.value.outline.isLoadingOutline
        _uiState.update { state ->
            state.copy(
                isImmersive = false,
                outline = state.outline.copy(
                    isSheetVisible = true,
                    selectedTab = tab,
                ),
            )
        }
        if (needsOutlineLoad) {
            loadOutlineLazily()
        }
    }

    fun selectOutlineSheetTab(tab: OutlineSheetTab) {
        val needsOutlineLoad = tab == OutlineSheetTab.OUTLINE &&
            !_uiState.value.outline.outlineLoaded &&
            !_uiState.value.outline.isLoadingOutline
        _uiState.update { state ->
            state.copy(outline = state.outline.copy(selectedTab = tab))
        }
        if (needsOutlineLoad) {
            loadOutlineLazily()
        }
    }

    fun dismissOutlineSheet() {
        _uiState.update { state ->
            state.copy(outline = state.outline.copy(isSheetVisible = false))
        }
    }

    fun toggleCurrentPageBookmark() {
        val state = _uiState.value
        if (!state.isReady || state.pageCount <= 0) return
        val pageIdx = state.currentPageIndex.coerceIn(0, state.pageCount - 1)
        val defaultLabel = "Page ${pageIdx + 1}"
        viewModelScope.launch(dispatchers.io) {
            bookmarkRepository.toggleBookmark(
                documentUri = uriString,
                pageIndex = pageIdx,
                defaultLabel = defaultLabel,
            )
        }
    }

    fun deleteBookmark(bookmarkId: Long) {
        viewModelScope.launch(dispatchers.io) {
            bookmarkRepository.deleteBookmark(bookmarkId)
        }
    }

    fun openJumpToPageDialog() {
        if (!_uiState.value.isReady || _uiState.value.pageCount <= 0) return
        _uiState.update { it.copy(isImmersive = false, isJumpToPageDialogVisible = true) }
    }

    fun dismissJumpToPageDialog() {
        _uiState.update { it.copy(isJumpToPageDialogVisible = false) }
    }

    /**
     * Validates a 1-based user page number against `1..pageCount` and navigates if valid.
     * Returns `true` when navigation was scheduled, `false` when out of bounds.
     */
    fun jumpToOneBasedPage(oneBasedPage: Int): Boolean {
        val pageCount = _uiState.value.pageCount
        if (pageCount <= 0 || oneBasedPage !in 1..pageCount) {
            return false
        }
        jumpToPage(oneBasedPage - 1)
        return true
    }

    fun jumpToPage(pageIndexZeroBased: Int) {
        val pageCount = _uiState.value.pageCount
        if (pageCount <= 0) return
        val clamped = pageIndexZeroBased.coerceIn(0, pageCount - 1)
        val jumpEvent = JumpNavigationEvent(clamped, nextJumpToken())

        _uiState.update { state ->
            state.copy(
                currentPageIndex = clamped,
                isJumpToPageDialogVisible = false,
                outline = state.outline.copy(isSheetVisible = false),
                jumpNavigation = jumpEvent,
            )
        }
        scheduleDebouncedLastReadPagePersist(clamped, pageCount)
    }

    fun consumeJumpNavigation(token: Long) {
        _uiState.update { state ->
            if (state.jumpNavigation?.token == token) {
                state.copy(jumpNavigation = null)
            } else {
                state
            }
        }
    }

    fun setReadingMode(mode: ReadingMode) {
        userOverrodeReadingMode = true
        _uiState.update { it.copy(readingMode = mode) }
    }

    fun cycleReadingMode() {
        val modes = ReadingMode.entries
        val next = modes[(_uiState.value.readingMode.ordinal + 1) % modes.size]
        setReadingMode(next)
    }

    fun toggleImmersiveMode() {
        _uiState.update { state ->
            if (state.search.isOpen || state.outline.isSheetVisible || state.isJumpToPageDialogVisible) {
                state.copy(isImmersive = false)
            } else {
                state.copy(isImmersive = !state.isImmersive)
            }
        }
    }

    fun setImmersiveMode(immersive: Boolean) {
        _uiState.update { it.copy(isImmersive = immersive) }
    }

    fun onZoomScaleChanged(scale: Float) {
        val clamped = scale.coerceIn(MIN_ZOOM_SCALE, MAX_ZOOM_SCALE)
        _uiState.update { it.copy(zoomScale = clamped) }
    }

    fun onTrimMemory(level: Int) {
        pageBitmapCache.onTrimMemory(level)
    }

    /** Extracts text from [pageIndex] lazily off-main for strictly offline Read Aloud. */
    suspend fun extractPageText(pageIndex: Int): QuireResult<String> {
        val session = synchronized(sessionLock) { activeSession }
            ?: return QuireResult.Failure(PdfError.Unknown("Document is not currently loaded."))
        return session.extractPageText(pageIndex)
    }

    /**
     * Releases file descriptors when the host Activity stops for non-password-protected PDFs
     * so descriptors are not held indefinitely in the background.
     */
    fun onHostStop() {
        val info = _uiState.value.documentInfo ?: return
        if (info.isPasswordProtected) return

        cancelRenderJobs()
        synchronized(sessionLock) {
            activeSession?.let { runCatching { it.close() } }
            activeSession = null
            sessionReleasedForBackground = true
        }
    }

    /**
     * Transparently reopens the document session if it was released during [onHostStop].
     */
    fun onHostStart() {
        val shouldReopen = synchronized(sessionLock) {
            val flag = sessionReleasedForBackground && activeSession == null
            if (flag) sessionReleasedForBackground = false
            flag
        }
        if (!shouldReopen) return
        val resumePage = _uiState.value.currentPageIndex
        loadDocument(resumePageOverride = resumePage)
    }

    private fun loadDocument(resumePageOverride: Int?) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch(dispatchers.io) {
            val uri = uriParser(uriString)
            val fallbackName = runCatching { safUriHelper.queryDisplayName(uri) }.getOrDefault("")
            if (fallbackName.isNotBlank()) {
                _uiState.update { it.copy(displayName = fallbackName) }
            }

            val resolved = pdfSourceResolver.resolveSeekable(uri) { progress ->
                _uiState.update {
                    if (it.loadState is DocumentLoadState.Loading) {
                        it.copy(loadState = DocumentLoadState.Loading(progress))
                    } else {
                        it
                    }
                }
            }

            currentCoroutineContext().ensureActive()
            when (resolved) {
                is QuireResult.Failure -> {
                    handleLoadFailure(resolved.error)
                }
                is QuireResult.Success -> {
                    val source = resolved.data
                    synchronized(sessionLock) {
                        pendingSource?.let { runCatching { it.close() } }
                        pendingSource = source
                    }
                    if (source.displayName.isNotBlank()) {
                        _uiState.update { it.copy(displayName = source.displayName) }
                    }
                    openSessionWithSource(
                        source = source,
                        password = null,
                        resumePageOverride = resumePageOverride,
                    )
                }
            }
        }
    }

    private suspend fun openSessionWithSource(
        source: ResolvedPdfSource,
        password: PdfPassword?,
        resumePageOverride: Int?,
    ) {
        currentCoroutineContext().ensureActive()
        when (val openResult = pdfReadEngine.openSession(source, password)) {
            is QuireResult.Success -> {
                val session = openResult.data
                val oldSession: PdfReadSession?
                synchronized(sessionLock) {
                    // PdfReadSession now owns `source`; clear pendingSource without closing it.
                    if (pendingSource === source) {
                        pendingSource = null
                    }
                    oldSession = activeSession
                    activeSession = session
                    sessionReleasedForBackground = false
                }
                oldSession?.let { runCatching { it.close() } }

                val pageCount = session.info.pageCount.coerceAtLeast(1)
                val existingRecent = recentDocumentRepository.getByUri(uriString)
                val restoredPage = when {
                    resumePageOverride != null -> resumePageOverride.coerceIn(0, pageCount - 1)
                    initialPageIndex > 0 -> initialPageIndex.coerceIn(0, pageCount - 1)
                    existingRecent != null -> existingRecent.lastReadPageIndex.coerceIn(0, pageCount - 1)
                    else -> 0
                }

                val uri = uriParser(uriString)
                val access = runCatching { safUriHelper.inspectAccess(uri) }.getOrNull()
                val fileSize = source.byteSize ?: runCatching { safUriHelper.queryFileSizeBytes(uri) }.getOrNull()
                val versionHint = runCatching { safUriHelper.queryVersionHint(uri) }.getOrNull()
                val resolvedName = source.displayName
                    .ifBlank { _uiState.value.displayName }
                    .ifBlank { "Document.pdf" }

                recentDocumentRepository.upsertOpenedDocument(
                    uriString = uriString,
                    displayName = resolvedName,
                    fileSizeBytes = fileSize,
                    pageCount = pageCount,
                    accessState = access.toDocumentAccessState(),
                    sourceVersionHint = versionHint,
                )
                if (restoredPage != (existingRecent?.lastReadPageIndex ?: 0)) {
                    recentDocumentRepository.updateLastReadPage(
                        uriString = uriString,
                        pageIndex = restoredPage,
                        pageCount = pageCount,
                    )
                }

                // Pre-inspect the initial page dimensions for accurate immediate paper aspect ratio.
                val initialPageInfo = when (val pageInfoResult = session.getPageInfo(restoredPage)) {
                    is QuireResult.Success -> mapOf(restoredPage to pageInfoResult.data)
                    is QuireResult.Failure -> emptyMap()
                }

                val jumpEvent = if (restoredPage > 0 && resumePageOverride == null) {
                    JumpNavigationEvent(restoredPage, nextJumpToken())
                } else {
                    null
                }

                _uiState.update { state ->
                    state.copy(
                        displayName = resolvedName,
                        loadState = DocumentLoadState.Ready(session.info),
                        pageCount = pageCount,
                        currentPageIndex = restoredPage,
                        pageInfos = state.pageInfos + initialPageInfo,
                        search = state.search.copy(isSearchSupported = session.info.supportsTextSearch),
                        jumpNavigation = jumpEvent ?: state.jumpNavigation,
                    )
                }

                // If we reopened after background stop, re-render the last visible window automatically.
                val visibleToRestore: List<Int>
                val widthToRestore: Int
                synchronized(renderLock) {
                    visibleToRestore = lastVisiblePages
                    widthToRestore = lastRenderWidthPx
                }
                if (visibleToRestore.isNotEmpty() && widthToRestore > 0) {
                    onVisiblePagesChanged(visibleToRestore, widthToRestore)
                }
            }

            is QuireResult.Failure -> {
                when (val error = openResult.error) {
                    is PdfError.PasswordRequired -> {
                        // Keep pendingSource open so password retry avoids re-spooling.
                        _uiState.update { state ->
                            state.copy(
                                loadState = DocumentLoadState.PasswordPrompt(
                                    documentName = error.safeDisplayName ?: source.displayName.ifBlank { null },
                                    errorMessage = null,
                                    isSubmitting = false,
                                ),
                            )
                        }
                    }

                    PdfError.InvalidPassword -> {
                        // Keep pendingSource open for another password attempt.
                        _uiState.update { state ->
                            state.copy(
                                loadState = DocumentLoadState.PasswordPrompt(
                                    documentName = source.displayName.ifBlank { state.displayName.ifBlank { null } },
                                    errorMessage = error.toUserMessage(),
                                    isSubmitting = false,
                                ),
                            )
                        }
                    }

                    else -> {
                        closePendingSourceOnly()
                        handleLoadFailure(error)
                    }
                }
            }
        }
    }

    private suspend fun handleLoadFailure(error: PdfError) {
        if (error is PdfError.PermissionRevoked || error is PdfError.FileNotFound) {
            recentDocumentRepository.markAccessState(uriString, DocumentAccessState.UNAVAILABLE)
        }
        _uiState.update { state ->
            state.copy(
                loadState = DocumentLoadState.Error(
                    error = error,
                    canRetry = error !is PdfError.UnsupportedEncryption,
                ),
            )
        }
    }

    private fun launchPageRender(
        session: PdfReadSession,
        pageIndex: Int,
        targetWidthPx: Int,
    ) {
        lateinit var launchedJob: Job
        launchedJob = viewModelScope.launch(
            context = dispatchers.io,
            start = CoroutineStart.LAZY,
        ) {
            _uiState.update { it.copy(loadingPageIndices = it.loadingPageIndices + pageIndex) }
            try {
                currentCoroutineContext().ensureActive()

                if (pageIndex !in _uiState.value.pageInfos) {
                    val infoResult = session.getPageInfo(pageIndex)
                    currentCoroutineContext().ensureActive()
                    if (infoResult is QuireResult.Success) {
                        _uiState.update { state ->
                            state.copy(pageInfos = state.pageInfos + (pageIndex to infoResult.data))
                        }
                    }
                }

                val renderResult = session.renderPage(
                    pageIndex = pageIndex,
                    target = RenderTarget(
                        targetWidthPx = targetWidthPx,
                        maxPixels = DEFAULT_MAX_RENDER_PIXELS,
                    ),
                )
                currentCoroutineContext().ensureActive()

                if (renderResult is QuireResult.Success) {
                    val key = PageCacheKey(
                        pageIndex = pageIndex,
                        targetWidthPx = targetWidthPx,
                        documentKey = uriString,
                    )
                    pageBitmapCache.put(key, renderResult.data)

                    val stillRetained = synchronized(renderLock) { pageIndex in activeRetentionRange }
                    if (stillRetained) {
                        _uiState.update { state ->
                            state.copy(
                                renderedPages = state.renderedPages + (pageIndex to renderResult.data),
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                synchronized(renderLock) {
                    if (renderJobs[pageIndex] === launchedJob) {
                        renderJobs.remove(pageIndex)
                        renderJobWidths.remove(pageIndex)
                    }
                }
                _uiState.update { state ->
                    state.copy(loadingPageIndices = state.loadingPageIndices - pageIndex)
                }
            }
        }

        synchronized(renderLock) {
            renderJobs.put(pageIndex, launchedJob)?.cancel()
            renderJobWidths[pageIndex] = targetWidthPx
        }
        launchedJob.start()
    }

    private fun loadOutlineLazily() {
        val session = synchronized(sessionLock) { activeSession } ?: return
        outlineJob?.cancel()
        _uiState.update { state ->
            state.copy(
                outline = state.outline.copy(
                    isLoadingOutline = true,
                    outlineError = null,
                ),
            )
        }
        outlineJob = viewModelScope.launch(dispatchers.io) {
            when (val result = session.extractOutline()) {
                is QuireResult.Success -> {
                    currentCoroutineContext().ensureActive()
                    _uiState.update { state ->
                        state.copy(
                            outline = state.outline.copy(
                                isLoadingOutline = false,
                                outlineLoaded = true,
                                outlineItems = result.data,
                                outlineError = null,
                            ),
                        )
                    }
                }
                is QuireResult.Failure -> {
                    currentCoroutineContext().ensureActive()
                    _uiState.update { state ->
                        state.copy(
                            outline = state.outline.copy(
                                isLoadingOutline = false,
                                outlineLoaded = false,
                                outlineError = result.error,
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun scheduleDebouncedLastReadPagePersist(pageIndex: Int, pageCount: Int) {
        persistPageJob?.cancel()
        persistPageJob = viewModelScope.launch(dispatchers.io) {
            delay(pagePersistDebounceMs)
            currentCoroutineContext().ensureActive()
            recentDocumentRepository.updateLastReadPage(
                uriString = uriString,
                pageIndex = pageIndex,
                pageCount = pageCount.takeIf { it > 0 },
            )
        }
    }

    private fun cancelRenderJobs() {
        synchronized(renderLock) {
            for (job in renderJobs.values) {
                job.cancel()
            }
            renderJobs.clear()
            renderJobWidths.clear()
        }
    }

    private fun cancelAllWork() {
        loadJob?.cancel()
        loadJob = null
        persistPageJob?.cancel()
        persistPageJob = null
        searchJob?.cancel()
        searchJob = null
        outlineJob?.cancel()
        outlineJob = null
        cancelRenderJobs()
    }

    private fun closePendingSourceOnly() {
        val toClose = synchronized(sessionLock) {
            val s = pendingSource
            pendingSource = null
            s
        }
        toClose?.let { runCatching { it.close() } }
    }

    private fun closeResources() {
        val sessionToClose: PdfReadSession?
        val sourceToClose: ResolvedPdfSource?
        synchronized(sessionLock) {
            sessionToClose = activeSession
            activeSession = null
            sourceToClose = pendingSource
            pendingSource = null
            sessionReleasedForBackground = false
        }
        sessionToClose?.let { runCatching { it.close() } }
        sourceToClose?.let { runCatching { it.close() } }
    }

    private fun nextJumpToken(): Long = jumpTokenGenerator.incrementAndGet()

    override fun onCleared() {
        cancelAllWork()
        closeResources()
        pageBitmapCache.evictAll()
        super.onCleared()
    }

    companion object {
        const val DEFAULT_PAGE_PERSIST_DEBOUNCE_MS: Long = 500L
        const val DEFAULT_SEARCH_DEBOUNCE_MS: Long = 300L
        const val MIN_ZOOM_SCALE: Float = 1f
        const val MAX_ZOOM_SCALE: Float = 4f
        const val MIN_RENDER_WIDTH_PX: Int = 64
        const val MAX_RENDER_WIDTH_PX: Int = 4_096
        const val DEFAULT_MAX_RENDER_PIXELS: Int = 4_096 * 4_096
        const val PREFETCH_RADIUS: Int = 1
        private const val RETENTION_RADIUS: Int = 2

        /**
         * Manual [ViewModelProvider.Factory] (ADR-009: no Hilt).
         */
        fun factory(
            uriString: String,
            initialPageIndex: Int = 0,
            pdfSourceResolver: PdfSourceResolver,
            pdfReadEngine: PdfReadEngine,
            recentDocumentRepository: RecentDocumentRepository,
            bookmarkRepository: BookmarkRepository,
            preferencesRepository: PreferencesRepository,
            safUriHelper: SafUriHelper,
            dispatchers: QuireDispatchers,
            pageBitmapCache: PageBitmapCache,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(ViewerReaderViewModel::class.java)) {
                    "Unsupported ViewModel class: ${modelClass.name}"
                }
                return ViewerReaderViewModel(
                    uriString = uriString,
                    initialPageIndex = initialPageIndex,
                    pdfSourceResolver = pdfSourceResolver,
                    pdfReadEngine = pdfReadEngine,
                    recentDocumentRepository = recentDocumentRepository,
                    bookmarkRepository = bookmarkRepository,
                    preferencesRepository = preferencesRepository,
                    safUriHelper = safUriHelper,
                    dispatchers = dispatchers,
                    pageBitmapCache = pageBitmapCache,
                ) as T
            }
        }
    }
}

private fun UriAccess?.toDocumentAccessState(): DocumentAccessState = when {
    this == null -> DocumentAccessState.UNKNOWN
    !canRead -> DocumentAccessState.UNAVAILABLE
    hasPersistedReadGrant && hasPersistedWriteGrant -> DocumentAccessState.PERSISTENT_READ_WRITE
    hasPersistedReadGrant -> DocumentAccessState.PERSISTENT_READ_ONLY
    isTemporaryGrant -> DocumentAccessState.TEMPORARY
    else -> DocumentAccessState.UNKNOWN
}
