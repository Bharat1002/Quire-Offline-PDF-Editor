package com.quire.pdf.feature.viewer.reader

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.NormalizedRect
import com.quire.pdf.core.model.PdfDocumentInfo
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfFormSupport
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOutlineItem
import com.quire.pdf.core.model.PdfPageInfo
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PdfSearchMatch
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.ReadingMode
import com.quire.pdf.core.model.RecentDocument
import com.quire.pdf.core.model.UserPreferences
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.pdfengine.PdfReadSession
import com.quire.pdf.core.pdfengine.ProgressSink
import com.quire.pdf.core.pdfengine.RenderTarget
import com.quire.pdf.core.testing.FakeBookmarkRepository
import com.quire.pdf.core.testing.FakePdfReadEngine
import com.quire.pdf.core.testing.FakePdfReadSession
import com.quire.pdf.core.testing.FakePreferencesRepository
import com.quire.pdf.core.testing.FakeRecentDocumentRepository
import com.quire.pdf.core.testing.FakeSafUriHelper
import com.quire.pdf.core.testing.MainDispatcherRule
import com.quire.pdf.core.testing.TestQuireDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ViewerReaderViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val testUri = "content://com.quire.test/documents/sample.pdf"

    private fun createViewModel(
        uriString: String = testUri,
        initialPageIndex: Int = 0,
        sourceResolver: PdfSourceResolver = FakePdfSourceResolver(),
        readEngine: PdfReadEngine = FakePdfReadEngine(),
        recentRepo: FakeRecentDocumentRepository = FakeRecentDocumentRepository(),
        bookmarkRepo: FakeBookmarkRepository = FakeBookmarkRepository(),
        prefsRepo: FakePreferencesRepository = FakePreferencesRepository(),
        safHelper: FakeSafUriHelper = FakeSafUriHelper(),
        cache: PageBitmapCache = PageBitmapCache(maxBytes = 4 * 1024 * 1024),
    ): ViewerReaderViewModel = ViewerReaderViewModel(
        uriString = uriString,
        initialPageIndex = initialPageIndex,
        pdfSourceResolver = sourceResolver,
        pdfReadEngine = readEngine,
        recentDocumentRepository = recentRepo,
        bookmarkRepository = bookmarkRepo,
        preferencesRepository = prefsRepo,
        safUriHelper = safHelper,
        dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher),
        pageBitmapCache = cache,
    )

    @Test
    fun initialLoad_resumesLastReadPageFromRoomAndEmitsJumpNavigation() = runTest(mainDispatcherRule.dispatcher) {
        val recentRepo = FakeRecentDocumentRepository().apply {
            seed(
                listOf(
                    RecentDocument(
                        uriString = testUri,
                        displayName = "Report.pdf",
                        fileSizeBytes = 2048L,
                        pageCount = 10,
                        lastReadPageIndex = 3,
                        lastOpenedEpochMs = 1_000L,
                        isFavorite = false,
                        accessState = DocumentAccessState.PERSISTENT_READ_WRITE,
                    ),
                ),
            )
        }
        val session = FakePdfReadSession(
            info = PdfDocumentInfo(
                pageCount = 10,
                isPasswordProtected = false,
                supportsTextSearch = true,
                supportsTextSelection = true,
                formSupport = PdfFormSupport.NONE,
            ),
        )
        val engine = FakePdfReadEngine().apply {
            nextOpenResult = QuireResult.Success(session)
        }

        val vm = createViewModel(
            initialPageIndex = 0,
            readEngine = engine,
            recentRepo = recentRepo,
        )
        advanceUntilIdle()

        val state = vm.uiState.value
        assertThat(state.loadState).isInstanceOf(DocumentLoadState.Ready::class.java)
        assertThat(state.pageCount).isEqualTo(10)
        assertThat(state.currentPageIndex).isEqualTo(3)
        assertThat(state.jumpNavigation?.pageIndex).isEqualTo(3)

        val token = state.jumpNavigation!!.token
        vm.consumeJumpNavigation(token)
        assertThat(vm.uiState.value.jumpNavigation).isNull()
    }

    @Test
    fun initialLoad_explicitInitialPageIndexOverridesRoomLastReadPage() = runTest(mainDispatcherRule.dispatcher) {
        val recentRepo = FakeRecentDocumentRepository().apply {
            seed(
                listOf(
                    RecentDocument(
                        uriString = testUri,
                        displayName = "Report.pdf",
                        fileSizeBytes = 2048L,
                        pageCount = 10,
                        lastReadPageIndex = 1,
                        lastOpenedEpochMs = 1_000L,
                        isFavorite = false,
                        accessState = DocumentAccessState.PERSISTENT_READ_WRITE,
                    ),
                ),
            )
        }
        val session = FakePdfReadSession(
            info = PdfDocumentInfo(
                pageCount = 10,
                isPasswordProtected = false,
                supportsTextSearch = true,
                supportsTextSelection = true,
                formSupport = PdfFormSupport.NONE,
            ),
        )
        val engine = FakePdfReadEngine().apply {
            nextOpenResult = QuireResult.Success(session)
        }

        val vm = createViewModel(
            initialPageIndex = 6,
            readEngine = engine,
            recentRepo = recentRepo,
        )
        advanceUntilIdle()

        assertThat(vm.uiState.value.currentPageIndex).isEqualTo(6)
        assertThat(recentRepo.getByUri(testUri)?.lastReadPageIndex).isEqualTo(6)
    }

    @Test
    fun onCurrentPageChanged_debounces500MsBeforePersistingToRoom() = runTest(mainDispatcherRule.dispatcher) {
        val recentRepo = FakeRecentDocumentRepository()
        val session = FakePdfReadSession(
            info = PdfDocumentInfo(
                pageCount = 12,
                isPasswordProtected = false,
                supportsTextSearch = true,
                supportsTextSelection = true,
                formSupport = PdfFormSupport.NONE,
            ),
        )
        val engine = FakePdfReadEngine().apply { nextOpenResult = QuireResult.Success(session) }
        val vm = createViewModel(readEngine = engine, recentRepo = recentRepo)
        advanceUntilIdle()

        assertThat(recentRepo.getByUri(testUri)?.lastReadPageIndex).isEqualTo(0)

        vm.onCurrentPageChanged(1)
        advanceTimeBy(250L)
        vm.onCurrentPageChanged(2)
        advanceTimeBy(250L)
        vm.onCurrentPageChanged(7)
        advanceTimeBy(499L)

        // Still before 500 ms debounce window after final page change
        assertThat(vm.uiState.value.currentPageIndex).isEqualTo(7)
        assertThat(recentRepo.getByUri(testUri)?.lastReadPageIndex).isEqualTo(0)

        advanceTimeBy(2L)
        advanceUntilIdle()
        assertThat(recentRepo.getByUri(testUri)?.lastReadPageIndex).isEqualTo(7)
    }

    @Test
    fun passwordProtectedPdf_handlesInvalidAndValidRetryAndClearsPasswords() = runTest(mainDispatcherRule.dispatcher) {
        val source = FakeResolvedPdfSource(Uri.parse(testUri), "Locked.pdf")
        val resolver = FakePdfSourceResolver(sourceOverride = source)
        val engine = FakePdfReadEngine().apply {
            requiredPassword = "open-sesame"
        }

        val vm = createViewModel(sourceResolver = resolver, readEngine = engine)
        advanceUntilIdle()

        val promptState = vm.uiState.value.loadState
        assertThat(promptState).isInstanceOf(DocumentLoadState.PasswordPrompt::class.java)
        assertThat((promptState as DocumentLoadState.PasswordPrompt).errorMessage).isNull()
        assertThat(source.closed).isFalse()

        // First attempt: invalid password -> stays on prompt with error & clears password buffer
        val wrongPassword = PdfPassword.from("wrong-pass")
        vm.submitPassword(wrongPassword)
        advanceUntilIdle()

        val retryPrompt = vm.uiState.value.loadState as DocumentLoadState.PasswordPrompt
        assertThat(retryPrompt.errorMessage).isNotNull()
        assertThat(retryPrompt.isSubmitting).isFalse()
        assertThat(wrongPassword.asCharArrayCopy().all { it == '\u0000' }).isTrue()
        assertThat(source.closed).isFalse()

        // Second attempt: valid password -> opens document & clears password buffer
        val validPassword = PdfPassword.from("open-sesame")
        vm.submitPassword(validPassword)
        advanceUntilIdle()

        assertThat(vm.uiState.value.loadState).isInstanceOf(DocumentLoadState.Ready::class.java)
        assertThat(validPassword.asCharArrayCopy().all { it == '\u0000' }).isTrue()
        // Resolver was called only once because pendingSource was retained across password retry
        assertThat(resolver.resolveCount).isEqualTo(1)
    }

    @Test
    fun visiblePagesChanged_rendersVisiblePlusPrefetchAndCancelsStaleJobsOnFastFling() = runTest(mainDispatcherRule.dispatcher) {
        val session = ControllablePdfReadSession(
            pageCount = 20,
            renderDelayMs = 200L,
        )
        val engine = FakePdfReadEngine().apply { nextOpenResult = QuireResult.Success(session) }
        val cache = PageBitmapCache(maxBytes = 8 * 1024 * 1024)
        val vm = createViewModel(readEngine = engine, cache = cache)
        advanceUntilIdle()

        // Start rendering page 0 (+ prefetch page 1)
        vm.onVisiblePagesChanged(visiblePageIndices = listOf(0), targetWidthPx = 400)
        advanceTimeBy(50L)
        runCurrent()

        // Rapidly fling to page 10 before pages 0 and 1 complete
        vm.onVisiblePagesChanged(visiblePageIndices = listOf(10), targetWidthPx = 400)
        advanceUntilIdle()

        assertThat(session.cancelledPages).containsAtLeast(0, 1)
        assertThat(session.completedPages).containsAtLeast(9, 10, 11)
        assertThat(vm.uiState.value.renderedPages.keys).containsAtLeast(9, 10, 11)
        assertThat(vm.uiState.value.renderedPages.keys).doesNotContain(0)
        assertThat(cache.get(PageCacheKey(10, 400, testUri))).isNotNull()
    }

    @Test
    fun search_debouncesAndCancelsSupersededQueriesAndCyclesMatches() = runTest(mainDispatcherRule.dispatcher) {
        val matchesForAlpha = listOf(
            PdfSearchMatch(pageIndex = 1, matchIndexOnPage = 0, boundsNormalized = listOf(NormalizedRect(0.1f, 0.2f, 0.3f, 0.25f))),
            PdfSearchMatch(pageIndex = 4, matchIndexOnPage = 0, boundsNormalized = listOf(NormalizedRect(0.2f, 0.4f, 0.5f, 0.45f))),
            PdfSearchMatch(pageIndex = 4, matchIndexOnPage = 1, boundsNormalized = listOf(NormalizedRect(0.2f, 0.6f, 0.5f, 0.65f))),
        )
        val session = ControllablePdfReadSession(
            pageCount = 10,
            searchDelayMs = 150L,
            matchesByQuery = mapOf(
                "alp" to listOf(PdfSearchMatch(0, 0, listOf(NormalizedRect(0f, 0f, 0.1f, 0.1f)))),
                "alpha" to matchesForAlpha,
            ),
        )
        val engine = FakePdfReadEngine().apply { nextOpenResult = QuireResult.Success(session) }
        val vm = createViewModel(readEngine = engine)
        advanceUntilIdle()

        vm.openSearch()
        vm.onSearchQueryChanged("alp")
        advanceTimeBy(150L) // before 300 ms debounce finishes
        vm.onSearchQueryChanged("alpha")
        advanceUntilIdle()

        assertThat(session.executedSearchQueries).containsExactly("alpha")
        assertThat(vm.uiState.value.search.totalMatches).isEqualTo(3)
        assertThat(vm.uiState.value.search.activeMatchIndex).isEqualTo(0)
        assertThat(vm.uiState.value.search.matchCounterLabel).isEqualTo("1 / 3")
        assertThat(vm.uiState.value.search.matchesByPage[4]).hasSize(2)
        assertThat(vm.uiState.value.currentPageIndex).isEqualTo(1)

        vm.nextSearchMatch()
        assertThat(vm.uiState.value.search.activeMatchIndex).isEqualTo(1)
        assertThat(vm.uiState.value.search.matchCounterLabel).isEqualTo("2 / 3")
        assertThat(vm.uiState.value.currentPageIndex).isEqualTo(4)

        vm.nextSearchMatch()
        assertThat(vm.uiState.value.search.activeMatchIndex).isEqualTo(2)

        // Wrap forward to index 0
        vm.nextSearchMatch()
        assertThat(vm.uiState.value.search.activeMatchIndex).isEqualTo(0)
        assertThat(vm.uiState.value.currentPageIndex).isEqualTo(1)

        // Wrap backward to index 2
        vm.previousSearchMatch()
        assertThat(vm.uiState.value.search.activeMatchIndex).isEqualTo(2)
        assertThat(vm.uiState.value.currentPageIndex).isEqualTo(4)

        vm.closeSearch()
        assertThat(vm.uiState.value.search.isOpen).isFalse()
        assertThat(vm.uiState.value.search.matches).isEmpty()
    }

    @Test
    fun search_onImageOnlyPdf_reportsUnsupportedAndDoesNotQuerySession() = runTest(mainDispatcherRule.dispatcher) {
        val session = ControllablePdfReadSession(
            pageCount = 5,
            supportsTextSearch = false,
        )
        val engine = FakePdfReadEngine().apply { nextOpenResult = QuireResult.Success(session) }
        val vm = createViewModel(readEngine = engine)
        advanceUntilIdle()

        assertThat(vm.uiState.value.search.isSearchSupported).isFalse()
        vm.openSearch()
        vm.onSearchQueryChanged("anything")
        advanceUntilIdle()

        assertThat(session.executedSearchQueries).isEmpty()
        assertThat(vm.uiState.value.search.isSearching).isFalse()
        assertThat(vm.uiState.value.search.matches).isEmpty()
    }

    @Test
    fun outlineAndBookmarks_loadsOutlineLazilyAndObservesBookmarksReactively() = runTest(mainDispatcherRule.dispatcher) {
        val session = ControllablePdfReadSession(
            pageCount = 8,
            outlineItems = listOf(
                PdfOutlineItem(
                    title = "Chapter 1",
                    pageIndex = 0,
                    children = listOf(PdfOutlineItem(title = "Section 1.1", pageIndex = 2)),
                ),
            ),
        )
        val engine = FakePdfReadEngine().apply { nextOpenResult = QuireResult.Success(session) }
        val bookmarkRepo = FakeBookmarkRepository()
        val vm = createViewModel(readEngine = engine, bookmarkRepo = bookmarkRepo)
        advanceUntilIdle()

        // Outline is lazy: not fetched until user opens the sheet
        assertThat(session.outlineCalls.get()).isEqualTo(0)

        vm.openOutlineSheet()
        advanceUntilIdle()
        assertThat(session.outlineCalls.get()).isEqualTo(1)
        assertThat(vm.uiState.value.outline.outlineItems).hasSize(1)
        assertThat(vm.uiState.value.outline.isSheetVisible).isTrue()

        // Re-opening sheet reuses cached outline without re-extracting
        vm.dismissOutlineSheet()
        vm.openOutlineSheet()
        advanceUntilIdle()
        assertThat(session.outlineCalls.get()).isEqualTo(1)

        // Reactive bookmark toggle observed via Turbine
        vm.uiState.test {
            val before = awaitItem()
            assertThat(before.isCurrentPageBookmarked).isFalse()

            vm.toggleCurrentPageBookmark()
            advanceUntilIdle()
            val added = awaitItem()
            assertThat(added.isCurrentPageBookmarked).isTrue()
            assertThat(added.bookmarks).hasSize(1)
            assertThat(added.bookmarks.first().label).isEqualTo("Page 1")

            vm.toggleCurrentPageBookmark()
            advanceUntilIdle()
            val removed = awaitItem()
            assertThat(removed.isCurrentPageBookmarked).isFalse()
            assertThat(removed.bookmarks).isEmpty()

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun readingModesAndJumpToPageValidation_workDeterministically() = runTest(mainDispatcherRule.dispatcher) {
        val prefsRepo = FakePreferencesRepository(
            UserPreferences(
                defaultReadingMode = ReadingMode.SEPIA,
                keepScreenOnWhileReading = true,
            ),
        )
        val session = FakePdfReadSession(
            info = PdfDocumentInfo(
                pageCount = 5,
                isPasswordProtected = false,
                supportsTextSearch = true,
                supportsTextSelection = true,
                formSupport = PdfFormSupport.NONE,
            ),
        )
        val engine = FakePdfReadEngine().apply { nextOpenResult = QuireResult.Success(session) }
        val vm = createViewModel(readEngine = engine, prefsRepo = prefsRepo)
        advanceUntilIdle()

        assertThat(vm.uiState.value.readingMode).isEqualTo(ReadingMode.SEPIA)
        assertThat(vm.uiState.value.keepScreenOn).isTrue()

        vm.setReadingMode(ReadingMode.DARK_SMART_INVERT)
        assertThat(vm.uiState.value.readingMode).isEqualTo(ReadingMode.DARK_SMART_INVERT)

        // Subsequent unrelated preference update preserves session reading mode choice
        prefsRepo.updateKeepScreenOn(false)
        advanceUntilIdle()
        assertThat(vm.uiState.value.keepScreenOn).isFalse()
        assertThat(vm.uiState.value.readingMode).isEqualTo(ReadingMode.DARK_SMART_INVERT)

        // 1-based Jump-to-Page validation against 1..5
        assertThat(vm.jumpToOneBasedPage(0)).isFalse()
        assertThat(vm.jumpToOneBasedPage(6)).isFalse()
        assertThat(vm.jumpToOneBasedPage(4)).isTrue()
        assertThat(vm.uiState.value.currentPageIndex).isEqualTo(3)
        assertThat(vm.uiState.value.jumpNavigation?.pageIndex).isEqualTo(3)
    }

    @Test
    fun revokedUriError_surfacesErrorAndMarksRecentUnavailable() = runTest(mainDispatcherRule.dispatcher) {
        val recentRepo = FakeRecentDocumentRepository().apply {
            seed(
                listOf(
                    RecentDocument(
                        uriString = testUri,
                        displayName = "Revoked.pdf",
                        fileSizeBytes = 1024L,
                        pageCount = 4,
                        lastReadPageIndex = 1,
                        lastOpenedEpochMs = 1_000L,
                        isFavorite = false,
                        accessState = DocumentAccessState.PERSISTENT_READ_ONLY,
                    ),
                ),
            )
        }
        val resolver = FakePdfSourceResolver(failureOverride = PdfError.PermissionRevoked)
        val vm = createViewModel(sourceResolver = resolver, recentRepo = recentRepo)
        advanceUntilIdle()

        val loadState = vm.uiState.value.loadState
        assertThat(loadState).isInstanceOf(DocumentLoadState.Error::class.java)
        assertThat((loadState as DocumentLoadState.Error).error).isEqualTo(PdfError.PermissionRevoked)
        assertThat(recentRepo.getByUri(testUri)?.accessState).isEqualTo(DocumentAccessState.UNAVAILABLE)
    }

    @Test
    fun factoryAndOnCleared_closeSessionAndEvictCacheWithoutRecycling() = runTest(mainDispatcherRule.dispatcher) {
        val session = FakePdfReadSession()
        val engine = FakePdfReadEngine().apply { nextOpenResult = QuireResult.Success(session) }
        val cache = PageBitmapCache(maxBytes = 4 * 1024 * 1024)
        val store = ViewModelStore()

        val factory = ViewerReaderViewModel.factory(
            uriString = testUri,
            initialPageIndex = 0,
            pdfSourceResolver = FakePdfSourceResolver(),
            pdfReadEngine = engine,
            recentDocumentRepository = FakeRecentDocumentRepository(),
            bookmarkRepository = FakeBookmarkRepository(),
            preferencesRepository = FakePreferencesRepository(),
            safUriHelper = FakeSafUriHelper(),
            dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher),
            pageBitmapCache = cache,
        )

        val vm = ViewModelProvider(store, factory)[ViewerReaderViewModel::class.java]
        advanceUntilIdle()

        vm.onVisiblePagesChanged(listOf(0), targetWidthPx = 200)
        advanceUntilIdle()

        val renderedBitmap = vm.uiState.value.renderedPages[0]
        assertThat(renderedBitmap).isNotNull()
        assertThat(cache.entryCount).isGreaterThan(0)
        assertThat(session.closed).isFalse()

        // Invokes real protected ViewModel.onCleared()
        store.clear()

        assertThat(session.closed).isTrue()
        assertThat(cache.entryCount).isEqualTo(0)
        assertThat(renderedBitmap!!.isRecycled).isFalse()
    }
}

private class FakeResolvedPdfSource(
    override val sourceUri: Uri,
    override val displayName: String = "Sample.pdf",
    override val byteSize: Long? = 4096L,
    override val isSpooledCopy: Boolean = false,
) : ResolvedPdfSource {
    var closed: Boolean = false

    override fun openSeekableDescriptor(): ParcelFileDescriptor =
        throw UnsupportedOperationException("FakePdfReadEngine does not require a real PFD")

    override fun close() {
        closed = true
    }
}

private class FakePdfSourceResolver(
    private val sourceOverride: ResolvedPdfSource? = null,
    private val failureOverride: PdfError? = null,
) : PdfSourceResolver {
    var resolveCount: Int = 0

    override suspend fun resolveSeekable(
        uri: Uri,
        onProgress: (PdfOperationProgress) -> Unit,
    ): QuireResult<ResolvedPdfSource> {
        resolveCount++
        failureOverride?.let { return QuireResult.Failure(it) }
        return QuireResult.Success(sourceOverride ?: FakeResolvedPdfSource(uri))
    }
}

private class ControllablePdfReadSession(
    pageCount: Int = 10,
    supportsTextSearch: Boolean = true,
    private val renderDelayMs: Long = 0L,
    private val searchDelayMs: Long = 0L,
    private val matchesByQuery: Map<String, List<PdfSearchMatch>> = emptyMap(),
    private val outlineItems: List<PdfOutlineItem> = emptyList(),
) : PdfReadSession {

    override val info: PdfDocumentInfo = PdfDocumentInfo(
        pageCount = pageCount,
        isPasswordProtected = false,
        supportsTextSearch = supportsTextSearch,
        supportsTextSelection = true,
        formSupport = PdfFormSupport.NONE,
    )

    val cancelledPages = CopyOnWriteArrayList<Int>()
    val completedPages = CopyOnWriteArrayList<Int>()
    val executedSearchQueries = CopyOnWriteArrayList<String>()
    val outlineCalls = AtomicInteger(0)
    var closed: Boolean = false

    override suspend fun getPageInfo(pageIndex: Int): QuireResult<PdfPageInfo> =
        QuireResult.Success(PdfPageInfo(pageIndex = pageIndex, widthPt = 595f, heightPt = 842f, rotationDegrees = 0))

    override suspend fun renderPage(pageIndex: Int, target: RenderTarget): QuireResult<Bitmap> {
        try {
            if (renderDelayMs > 0L) {
                delay(renderDelayMs)
            }
            val w = target.targetWidthPx.coerceAtLeast(1)
            val h = ((w * 842f) / 595f).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            completedPages += pageIndex
            return QuireResult.Success(bmp)
        } catch (ce: CancellationException) {
            cancelledPages += pageIndex
            throw ce
        }
    }

    override suspend fun search(query: String, onProgress: ProgressSink): QuireResult<List<PdfSearchMatch>> {
        if (searchDelayMs > 0L) {
            delay(searchDelayMs)
        }
        executedSearchQueries += query
        return QuireResult.Success(matchesByQuery[query].orEmpty())
    }

    override suspend fun extractOutline(): QuireResult<List<PdfOutlineItem>> {
        outlineCalls.incrementAndGet()
        return QuireResult.Success(outlineItems)
    }

    override fun close() {
        closed = true
    }
}
