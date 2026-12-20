package com.quire.pdf.core.pdfengine.reader

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfFormSupport
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfOutlineItem
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.pdfengine.RenderTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativePdfReadEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun openSession_validDocument_reportsInfoAndRendersWhiteBackedBitmap() = runTest {
        val dispatchers = testDispatchers(UnconfinedTestDispatcher(testScheduler))
        val source = FakeResolvedPdfSource(tempFolder.newFile("valid.pdf"), "valid.pdf")
        val backend = StrictSinglePageFakeBackend(
            pages = listOf(
                FakePageSpec(width = 595, height = 842),
                FakePageSpec(width = 842, height = 595),
            ),
            pdfFormType = PdfRenderer.PDF_FORM_TYPE_ACRO_FORM,
        )
        val engine = NativePdfReadEngine(
            dispatchers = dispatchers,
            backendOpener = PdfRendererBackendOpener { _, _ -> backend },
        )

        val openResult = engine.openSession(source)
        assertThat(openResult).isInstanceOf(QuireResult.Success::class.java)
        val session = (openResult as QuireResult.Success).data

        assertThat(session.info.pageCount).isEqualTo(2)
        assertThat(session.info.isPasswordProtected).isFalse()
        assertThat(session.info.supportsTextSearch).isTrue()
        assertThat(session.info.supportsTextSelection).isTrue()
        assertThat(session.info.formSupport).isEqualTo(PdfFormSupport.ACROFORM_SUPPORTED)

        val portraitInfo = session.getPageInfo(0) as QuireResult.Success
        assertThat(portraitInfo.data.widthPt).isEqualTo(595f)
        assertThat(portraitInfo.data.heightPt).isEqualTo(842f)

        val landscapeInfo = session.getPageInfo(1) as QuireResult.Success
        assertThat(landscapeInfo.data.widthPt).isEqualTo(842f)
        assertThat(landscapeInfo.data.heightPt).isEqualTo(595f)

        val renderResult = session.renderPage(0, RenderTarget(targetWidthPx = 400))
        assertThat(renderResult).isInstanceOf(QuireResult.Success::class.java)
        val bitmap = (renderResult as QuireResult.Success).data
        assertThat(bitmap.width).isEqualTo(400)
        assertThat(bitmap.height).isEqualTo(566)
        // Verify opaque white fill prior to page.render(...)
        assertThat(bitmap.getPixel(0, 0)).isEqualTo(Color.WHITE)

        // Idempotent close closes backend and source exactly once.
        session.close()
        session.close()
        assertThat(backend.closeCount.get()).isEqualTo(1)
        assertThat(source.closeCount.get()).isEqualTo(1)

        // Post-close calls return clean failure without crashing.
        assertThat(session.renderPage(0, RenderTarget(200))).isInstanceOf(QuireResult.Failure::class.java)
        assertThat(session.getPageInfo(0)).isInstanceOf(QuireResult.Failure::class.java)
    }

    @Test
    fun openSession_mapsPasswordCorruptEmptyAndPermissionErrors() = runTest {
        val dispatchers = testDispatchers(UnconfinedTestDispatcher(testScheduler))

        // 1. Password required (no password provided) -> leaves source open for retry!
        val lockedSource = FakeResolvedPdfSource(tempFolder.newFile("locked.pdf"), "locked.pdf")
        val lockedBackend = StrictSinglePageFakeBackend(pages = listOf(FakePageSpec(600, 800)))
        val passwordEngine = NativePdfReadEngine(
            dispatchers = dispatchers,
            backendOpener = PdfRendererBackendOpener { _, pwd ->
                when (pwd?.asStringUnsafe()) {
                    "open-sesame" -> lockedBackend
                    else -> throw SecurityException("Password mismatch")
                }
            },
        )

        val missingPwdResult = passwordEngine.openSession(lockedSource, password = null)
        assertThat(missingPwdResult).isEqualTo(
            QuireResult.Failure(PdfError.PasswordRequired(safeDisplayName = "locked.pdf")),
        )
        assertThat(lockedSource.closeCount.get()).isEqualTo(0)

        // 2. Wrong password -> InvalidPassword, still leaves source open for retry.
        val wrongPwdResult = passwordEngine.openSession(lockedSource, password = PdfPassword.from("wrong"))
        assertThat(wrongPwdResult).isEqualTo(QuireResult.Failure(PdfError.InvalidPassword))
        assertThat(lockedSource.closeCount.get()).isEqualTo(0)

        // 3. Correct password on retry succeeds and takes ownership of source.
        val unlockedResult = passwordEngine.openSession(lockedSource, password = PdfPassword.from("open-sesame"))
        assertThat(unlockedResult).isInstanceOf(QuireResult.Success::class.java)
        val unlockedSession = (unlockedResult as QuireResult.Success).data
        assertThat(unlockedSession.info.isPasswordProtected).isTrue()
        unlockedSession.close()
        assertThat(lockedSource.closeCount.get()).isEqualTo(1)

        // 4. Empty (0-page) document -> CorruptedDocument.
        val emptySource = FakeResolvedPdfSource(tempFolder.newFile("empty.pdf"), "empty.pdf")
        val emptyBackend = StrictSinglePageFakeBackend(pages = emptyList())
        val emptyEngine = NativePdfReadEngine(
            dispatchers = dispatchers,
            backendOpener = PdfRendererBackendOpener { _, _ -> emptyBackend },
        )
        val emptyResult = emptyEngine.openSession(emptySource)
        assertThat(emptyResult).isInstanceOf(QuireResult.Failure::class.java)
        assertThat((emptyResult as QuireResult.Failure).error).isInstanceOf(PdfError.CorruptedDocument::class.java)
        assertThat(emptyBackend.closeCount.get()).isEqualTo(1)

        // 5. Truncated/corrupt IOException -> CorruptedDocument.
        val corruptSource = FakeResolvedPdfSource(tempFolder.newFile("corrupt.pdf"), "corrupt.pdf")
        val corruptEngine = NativePdfReadEngine(
            dispatchers = dispatchers,
            backendOpener = PdfRendererBackendOpener { _, _ -> throw IOException("Truncated xref") },
        )
        val corruptResult = corruptEngine.openSession(corruptSource)
        assertThat((corruptResult as QuireResult.Failure).error).isInstanceOf(PdfError.CorruptedDocument::class.java)

        // 6. Revoked SAF permission on openSeekableDescriptor -> PermissionRevoked (not PasswordRequired!).
        val revokedSource = FakeResolvedPdfSource(
            file = tempFolder.newFile("revoked.pdf"),
            displayName = "revoked.pdf",
            descriptorError = SecurityException("URI permission revoked"),
        )
        val revokedResult = passwordEngine.openSession(revokedSource)
        assertThat(revokedResult).isEqualTo(QuireResult.Failure(PdfError.PermissionRevoked))

        // 7. Missing file -> FileNotFound.
        val missingSource = FakeResolvedPdfSource(
            file = tempFolder.newFile("missing.pdf"),
            displayName = "missing.pdf",
            descriptorError = FileNotFoundException("gone"),
        )
        val missingResult = passwordEngine.openSession(missingSource)
        assertThat(missingResult).isEqualTo(
            QuireResult.Failure(PdfError.FileNotFound(safeDisplayName = "missing.pdf")),
        )
    }

    @Test
    fun concurrentRendersAndSearches_strictlySerializeSingleOpenPage() = runBlocking {
        val dispatchers = realMultiThreadDispatchers()
        val source = FakeResolvedPdfSource(tempFolder.newFile("ten_pages.pdf"), "ten_pages.pdf")
        val pages = List(10) { idx ->
            FakePageSpec(
                width = if (idx % 2 == 0) 595 else 842,
                height = if (idx % 2 == 0) 842 else 595,
                matchesByQuery = mapOf("quire" to listOf(listOf(RawRectF(10f, 20f, 110f, 40f)))),
                renderDelayMs = 4L,
            )
        }
        val backend = StrictSinglePageFakeBackend(
            pages = pages,
            pdfFormType = PdfRenderer.PDF_FORM_TYPE_XFA_FULL,
        )
        val engine = NativePdfReadEngine(
            dispatchers = dispatchers,
            backendOpener = PdfRendererBackendOpener { _, _ -> backend },
        )

        val session = (engine.openSession(source) as QuireResult.Success).data
        assertThat(session.info.formSupport).isEqualTo(PdfFormSupport.XFA_READ_ONLY)

        session.use { s ->
            val jobs = (0 until 32).map { worker ->
                async(Dispatchers.Default) {
                    when (worker % 3) {
                        0 -> {
                            val res = s.renderPage(worker % 10, RenderTarget(targetWidthPx = 200))
                            assertThat(res).isInstanceOf(QuireResult.Success::class.java)
                        }
                        1 -> {
                            val res = s.getPageInfo(worker % 10)
                            assertThat(res).isInstanceOf(QuireResult.Success::class.java)
                        }
                        else -> {
                            val res = s.search("quire")
                            assertThat(res).isInstanceOf(QuireResult.Success::class.java)
                            assertThat((res as QuireResult.Success).data).hasSize(10)
                        }
                    }
                }
            }
            jobs.awaitAll()
        }

        assertThat(backend.maxObservedConcurrentPages.get()).isEqualTo(1)
        assertThat(backend.closeCount.get()).isEqualTo(1)
    }

    @Test
    fun closeDuringActiveRender_defersRendererCloseUntilPageCloses() = runBlocking {
        val dispatchers = realMultiThreadDispatchers()
        val source = FakeResolvedPdfSource(tempFolder.newFile("race.pdf"), "race.pdf")
        val pageOpenedLatch = CountDownLatch(1)
        val allowFinishLatch = CountDownLatch(1)

        val backend = StrictSinglePageFakeBackend(
            pages = listOf(FakePageSpec(595, 842)),
            onRenderStart = {
                pageOpenedLatch.countDown()
                allowFinishLatch.await(5, TimeUnit.SECONDS)
            },
        )
        val engine = NativePdfReadEngine(
            dispatchers = dispatchers,
            backendOpener = PdfRendererBackendOpener { _, _ -> backend },
        )
        val session = (engine.openSession(source) as QuireResult.Success).data

        val renderDeferred = async(Dispatchers.Default) {
            session.renderPage(0, RenderTarget(targetWidthPx = 200))
        }

        assertThat(pageOpenedLatch.await(5, TimeUnit.SECONDS)).isTrue()

        // Calling close() while a page is actively open MUST NOT call backend.close() early!
        session.close()
        assertThat(backend.closeCount.get()).isEqualTo(0)

        allowFinishLatch.countDown()
        val renderResult = renderDeferred.await()
        assertThat(renderResult).isInstanceOf(QuireResult.Success::class.java)

        // Once the active page closes, deferred teardown closes backend and source cleanly.
        assertThat(backend.closeCount.get()).isEqualTo(1)
        assertThat(source.closeCount.get()).isEqualTo(1)
    }

    @Test
    fun search_emitsProgressClampsBoundsAndCancelsImmediately() = runTest {
        val dispatchers = testDispatchers(UnconfinedTestDispatcher(testScheduler))
        val source = FakeResolvedPdfSource(tempFolder.newFile("search.pdf"), "search.pdf")
        val scannedPages = mutableListOf<Int>()
        val pages = List(5) { idx ->
            FakePageSpec(
                width = 200,
                height = 400,
                matchesByQuery = mapOf(
                    "invoice" to listOf(
                        listOf(RawRectF(-10f, 100f, 250f, 200f)),
                    ),
                ),
            )
        }
        val backend = StrictSinglePageFakeBackend(
            pages = pages,
            onSearchPage = { pageIndex -> scannedPages += pageIndex },
        )
        val engine = NativePdfReadEngine(
            dispatchers = dispatchers,
            backendOpener = PdfRendererBackendOpener { _, _ -> backend },
        )
        val session = (engine.openSession(source) as QuireResult.Success).data

        // Blank query short-circuits without scanning pages.
        val blankResult = session.search("   ")
        assertThat((blankResult as QuireResult.Success).data).isEmpty()
        assertThat(scannedPages).isEmpty()

        // Full search emits progress per page and clamps out-of-range rects.
        val progressEvents = mutableListOf<PdfOperationProgress>()
        val fullResult = session.search("invoice") { progressEvents += it }
        val matches = (fullResult as QuireResult.Success).data
        assertThat(matches).hasSize(5)
        assertThat(matches[0].pageIndex).isEqualTo(0)
        assertThat(matches[0].boundsNormalized.single().left).isEqualTo(0f)
        assertThat(matches[0].boundsNormalized.single().right).isEqualTo(1f)
        assertThat(matches[0].boundsNormalized.single().top).isWithin(0.001f).of(0.25f)
        assertThat(matches[0].boundsNormalized.single().bottom).isWithin(0.001f).of(0.50f)
        assertThat(progressEvents.map { it.completed }).containsExactly(1L, 2L, 3L, 4L, 5L).inOrder()
        assertThat(progressEvents.all { it.stage == PdfOperationStage.PROCESSING_PAGES }).isTrue()

        // Cancellation mid-search stops scanning remaining pages and rethrows CancellationException.
        scannedPages.clear()
        var caughtCancellation = false
        val job = launch {
            try {
                session.search("invoice") { progress ->
                    if (progress.completed == 2L) {
                        cancel("Superseded query")
                    }
                }
            } catch (_: CancellationException) {
                caughtCancellation = true
            }
        }
        job.join()
        assertThat(caughtCancellation).isTrue()
        assertThat(scannedPages).containsExactly(0, 1).inOrder()

        session.close()
    }

    @Test
    fun renderPage_cancelledAfterAllocation_recyclesBitmapAndRethrowsCancellation() = runBlocking {
        val dispatchers = realMultiThreadDispatchers()
        val source = FakeResolvedPdfSource(tempFolder.newFile("cancel_render.pdf"), "cancel_render.pdf")
        var allocatedBitmap: Bitmap? = null
        val renderStarted = CountDownLatch(1)
        val allowFinish = CountDownLatch(1)

        val backend = StrictSinglePageFakeBackend(
            pages = listOf(FakePageSpec(595, 842)),
            onRenderStart = {
                renderStarted.countDown()
                allowFinish.await(5, TimeUnit.SECONDS)
            },
        )
        val engine = NativePdfReadEngine(
            dispatchers = dispatchers,
            backendOpener = PdfRendererBackendOpener { _, _ -> backend },
            bitmapFactory = { w, h ->
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    allocatedBitmap = it
                }
            },
        )

        val session = (engine.openSession(source) as QuireResult.Success).data
        var sawCancellation = false
        val job = launch(Dispatchers.Default) {
            try {
                session.renderPage(0, RenderTarget(targetWidthPx = 200))
                fail("Expected CancellationException")
            } catch (_: CancellationException) {
                sawCancellation = true
            }
        }

        assertThat(renderStarted.await(5, TimeUnit.SECONDS)).isTrue()
        job.cancel()
        allowFinish.countDown()
        job.join()

        assertThat(sawCancellation).isTrue()
        assertThat(allocatedBitmap).isNotNull()
        assertThat(allocatedBitmap!!.isRecycled).isTrue()

        session.close()
    }

    @Test
    fun renderCoverThumbnail_rendersPageZeroAndClosesSessionAndSource() = runTest {
        val dispatchers = testDispatchers(UnconfinedTestDispatcher(testScheduler))
        val source = FakeResolvedPdfSource(tempFolder.newFile("cover.pdf"), "cover.pdf")
        val backend = StrictSinglePageFakeBackend(
            pages = listOf(FakePageSpec(600, 900), FakePageSpec(600, 900)),
        )
        val engine = NativePdfReadEngine(
            dispatchers = dispatchers,
            backendOpener = PdfRendererBackendOpener { _, _ -> backend },
        )

        val thumbResult = engine.renderCoverThumbnail(source, targetWidthPx = 280)
        assertThat(thumbResult).isInstanceOf(QuireResult.Success::class.java)
        val bitmap = (thumbResult as QuireResult.Success).data
        assertThat(bitmap.width).isEqualTo(280)
        assertThat(bitmap.height).isEqualTo(420)
        assertThat(backend.closeCount.get()).isEqualTo(1)
        assertThat(source.closeCount.get()).isEqualTo(1)
    }

    @Test
    fun extractOutline_isLazyAndCachedAcrossCalls() = runTest {
        val dispatchers = testDispatchers(UnconfinedTestDispatcher(testScheduler))
        val source = FakeResolvedPdfSource(tempFolder.newFile("toc.pdf"), "toc.pdf")
        val backend = StrictSinglePageFakeBackend(pages = listOf(FakePageSpec(595, 842)))
        val extractorCalls = AtomicInteger(0)
        val expectedOutline = listOf(
            PdfOutlineItem(title = "Chapter 1", pageIndex = 0),
        )
        val engine = NativePdfReadEngine(
            dispatchers = dispatchers,
            backendOpener = PdfRendererBackendOpener { _, _ -> backend },
            outlineExtractor = PdfOutlineExtractor { _, _ ->
                extractorCalls.incrementAndGet()
                expectedOutline
            },
        )

        val session = (engine.openSession(source) as QuireResult.Success).data
        assertThat(extractorCalls.get()).isEqualTo(0)

        val first = session.extractOutline() as QuireResult.Success
        val second = session.extractOutline() as QuireResult.Success
        assertThat(first.data).isEqualTo(expectedOutline)
        assertThat(second.data).isEqualTo(expectedOutline)
        assertThat(extractorCalls.get()).isEqualTo(1)

        session.close()
    }

    @Test
    fun searchBoundsConverter_fromRectFs_convertsAndroidRects() {
        val rects = listOf(
            RectF(50f, 100f, 150f, 200f),
            RectF(-20f, 350f, 220f, 500f),
        )

        val normalized = SearchBoundsConverter.fromRectFs(rects, pageWidth = 200, pageHeight = 400)
        assertThat(normalized).hasSize(2)
        assertThat(normalized[0].left).isWithin(0.0001f).of(0.25f)
        assertThat(normalized[0].right).isWithin(0.0001f).of(0.75f)
        assertThat(normalized[1].left).isEqualTo(0f)
        assertThat(normalized[1].right).isEqualTo(1f)
        assertThat(normalized[1].bottom).isEqualTo(1f)
    }

    private fun testDispatchers(dispatcher: CoroutineDispatcher): QuireDispatchers =
        object : QuireDispatchers {
            override val io: CoroutineDispatcher = dispatcher
            override val default: CoroutineDispatcher = dispatcher
            override val main: CoroutineDispatcher = dispatcher
        }

    private fun realMultiThreadDispatchers(): QuireDispatchers =
        object : QuireDispatchers {
            override val io: CoroutineDispatcher = Dispatchers.IO
            override val default: CoroutineDispatcher = Dispatchers.Default
            override val main: CoroutineDispatcher = Dispatchers.Default
        }

    private data class FakePageSpec(
        val width: Int,
        val height: Int,
        val matchesByQuery: Map<String, List<List<RawRectF>>> = emptyMap(),
        val renderDelayMs: Long = 0L,
    )

    private class FakeResolvedPdfSource(
        private val file: File,
        override val displayName: String,
        private val descriptorError: Throwable? = null,
    ) : ResolvedPdfSource {
        val closeCount = AtomicInteger(0)
        override val sourceUri: Uri = Uri.parse("content://com.quire.test/$displayName")
        override val byteSize: Long = file.length()
        override val isSpooledCopy: Boolean = false

        override fun openSeekableDescriptor(): ParcelFileDescriptor {
            descriptorError?.let { throw it }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class StrictSinglePageFakeBackend(
        private val pages: List<FakePageSpec>,
        override val pdfFormType: Int = PdfRenderer.PDF_FORM_TYPE_NONE,
        private val onRenderStart: () -> Unit = {},
        private val onSearchPage: (Int) -> Unit = {},
    ) : PdfRendererBackend {
        val openPages = AtomicInteger(0)
        val maxObservedConcurrentPages = AtomicInteger(0)
        val closeCount = AtomicInteger(0)
        private val closed = AtomicBoolean(false)

        override val pageCount: Int get() = pages.size

        override fun openPage(pageIndex: Int): PdfPageBackend {
            check(!closed.get()) { "PdfRenderer is already closed" }
            val current = openPages.incrementAndGet()
            maxObservedConcurrentPages.accumulateAndGet(current, ::maxOf)
            if (current > 1) {
                openPages.decrementAndGet()
                throw IllegalStateException("Android PdfRenderer allows only ONE open page at a time (found $current)")
            }
            val spec = pages[pageIndex]
            return object : PdfPageBackend {
                private val pageClosed = AtomicBoolean(false)
                override val width: Int get() = spec.width
                override val height: Int get() = spec.height

                override fun render(bitmap: Bitmap) {
                    onRenderStart()
                    if (spec.renderDelayMs > 0L) {
                        Thread.sleep(spec.renderDelayMs)
                    }
                }

                override fun searchText(query: String): List<List<RawRectF>> {
                    onSearchPage(pageIndex)
                    return spec.matchesByQuery[query].orEmpty()
                }

                override fun close() {
                    if (pageClosed.compareAndSet(false, true)) {
                        openPages.decrementAndGet()
                    }
                }
            }
        }

        override fun close() {
            check(openPages.get() == 0) { "PdfRenderer.close() invoked while a Page is still open!" }
            if (closed.compareAndSet(false, true)) {
                closeCount.incrementAndGet()
            }
        }
    }
}
