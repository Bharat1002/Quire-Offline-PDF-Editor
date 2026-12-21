package com.quire.pdf.core.pdfengine.reader

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.model.PdfDocumentInfo
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfFormSupport
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfOutlineItem
import com.quire.pdf.core.model.PdfPageInfo
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PdfSearchMatch
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.pdfengine.PdfReadSession
import com.quire.pdf.core.pdfengine.ProgressSink
import com.quire.pdf.core.pdfengine.RenderTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android 15+ native [PdfReadEngine] backed by platform `android.graphics.pdf.PdfRenderer` V2.
 *
 * Ownership contract:
 * - [openSession] takes ownership of [ResolvedPdfSource] ONLY when returning [QuireResult.Success];
 *   closing the returned [PdfReadSession] closes both `PdfRenderer` and [ResolvedPdfSource].
 *   On failure or cancellation, `openSession` cleans up any descriptor it opened while leaving
 *   [source] open so callers can retry (e.g., after prompting for a password) or close it themselves.
 * - [renderCoverThumbnail] is a one-shot helper that renders page 0 promptly and closes both
 *   the renderer and [source] before returning.
 */
class NativePdfReadEngine internal constructor(
    private val dispatchers: QuireDispatchers,
    private val backendOpener: PdfRendererBackendOpener = AndroidPdfRendererBackendOpener,
    private val outlineExtractor: PdfOutlineExtractor = PdfOutlineExtractor { _, _ -> emptyList() },
    private val pageTextExtractor: PdfPageTextExtractor = PdfPageTextExtractor { _, _, _ -> "" },
    private val bitmapFactory: (widthPx: Int, heightPx: Int) -> Bitmap = ::createWhiteBitmap,
) : PdfReadEngine {

    override suspend fun openSession(
        source: ResolvedPdfSource,
        password: PdfPassword?,
    ): QuireResult<PdfReadSession> = withContext(dispatchers.io) {
        currentCoroutineContext().ensureActive()

        val pfd = try {
            source.openSeekableDescriptor()
        } catch (t: Throwable) {
            return@withContext QuireResult.Failure(
                PdfReadErrorMapper.mapDescriptorOpenError(t, source.displayName),
            )
        }

        val passwordProvided = password != null && !password.isEmpty()
        val backend = try {
            currentCoroutineContext().ensureActive()
            backendOpener.open(pfd, password)
        } catch (t: Throwable) {
            runCatching { pfd.close() }
            return@withContext QuireResult.Failure(
                PdfReadErrorMapper.mapRendererOpenError(
                    error = t,
                    passwordProvided = passwordProvided,
                    safeDisplayName = source.displayName,
                ),
            )
        }

        val pageCount = try {
            backend.pageCount
        } catch (t: Throwable) {
            runCatching { backend.close() }
            runCatching { pfd.close() }
            return@withContext QuireResult.Failure(
                PdfReadErrorMapper.mapRuntimeError(t, "Unable to inspect PDF page count."),
            )
        }

        if (pageCount <= 0) {
            runCatching { backend.close() }
            runCatching { pfd.close() }
            return@withContext QuireResult.Failure(
                PdfError.CorruptedDocument("PDF document contains no pages."),
            )
        }

        val formSupport = try {
            PdfReadErrorMapper.mapFormType(backend.pdfFormType)
        } catch (t: Throwable) {
            if (t is CancellationException) {
                runCatching { backend.close() }
                runCatching { pfd.close() }
                throw t
            }
            PdfFormSupport.NONE
        }

        val info = PdfDocumentInfo(
            pageCount = pageCount,
            isPasswordProtected = passwordProvided,
            supportsTextSearch = true,
            supportsTextSelection = true,
            formSupport = formSupport,
        )

        val passwordCopy = password
            ?.takeUnless { it.isEmpty() }
            ?.let { PdfPassword(it.asCharArrayCopy()) }

        // Guard against cancellation immediately prior to returning so resources never leak.
        if (!currentCoroutineContext().isActive) {
            passwordCopy?.clear()
            runCatching { backend.close() }
            runCatching { pfd.close() }
            currentCoroutineContext().ensureActive()
        }

        QuireResult.Success(
            NativePdfReadSession(
                info = info,
                source = source,
                pfd = pfd,
                backend = backend,
                passwordCopy = passwordCopy,
                dispatchers = dispatchers,
                outlineExtractor = outlineExtractor,
                pageTextExtractor = pageTextExtractor,
                bitmapFactory = bitmapFactory,
            ),
        )
    }

    override suspend fun renderCoverThumbnail(
        source: ResolvedPdfSource,
        targetWidthPx: Int,
    ): QuireResult<Bitmap> = withContext(dispatchers.io) {
        var sessionOwnedSource = false
        try {
            currentCoroutineContext().ensureActive()
            if (targetWidthPx <= 0) {
                return@withContext QuireResult.Failure(
                    PdfError.Unknown("Thumbnail target width must be positive."),
                )
            }
            when (val openResult = openSession(source = source, password = null)) {
                is QuireResult.Failure -> openResult
                is QuireResult.Success -> {
                    sessionOwnedSource = true
                    openResult.data.use { session ->
                        session.renderPage(
                            pageIndex = 0,
                            target = RenderTarget(
                                targetWidthPx = targetWidthPx,
                                maxPixels = THUMBNAIL_MAX_PIXELS,
                            ),
                        )
                    }
                }
            }
        } finally {
            if (!sessionOwnedSource) {
                runCatching { source.close() }
            }
        }
    }

    internal companion object {
        const val THUMBNAIL_MAX_PIXELS: Int = 1_024 * 1_024

        private fun createWhiteBitmap(widthPx: Int, heightPx: Int): Bitmap =
            Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.WHITE)
            }
    }
}

/**
 * Active per-document native read session enforcing Android 15 `PdfRenderer`'s strict
 * single-open-page invariant via [pageMutex] and providing idempotent, race-free [close].
 */
class NativePdfReadSession internal constructor(
    override val info: PdfDocumentInfo,
    private val source: ResolvedPdfSource,
    private val pfd: ParcelFileDescriptor,
    private val backend: PdfRendererBackend,
    private val passwordCopy: PdfPassword?,
    private val dispatchers: QuireDispatchers,
    private val outlineExtractor: PdfOutlineExtractor,
    private val pageTextExtractor: PdfPageTextExtractor,
    private val bitmapFactory: (widthPx: Int, heightPx: Int) -> Bitmap,
) : PdfReadSession {

    private val pageMutex = Mutex()
    private val outlineMutex = Mutex()
    private val passwordLock = Any()

    private val closed = AtomicBoolean(false)
    private val resourcesClosed = AtomicBoolean(false)

    private val pageInfoCache = ConcurrentHashMap<Int, PdfPageInfo>()

    @Volatile
    private var cachedOutline: List<PdfOutlineItem>? = null

    override suspend fun getPageInfo(pageIndex: Int): QuireResult<PdfPageInfo> {
        if (closed.get()) return closedFailure()
        if (pageIndex !in 0 until info.pageCount) return invalidPageFailure(pageIndex)

        pageInfoCache[pageIndex]?.let { cached ->
            if (!closed.get()) return QuireResult.Success(cached)
        }

        return withContext(dispatchers.io) {
            currentCoroutineContext().ensureActive()
            withPageGate("Unable to inspect PDF page dimensions.") {
                pageInfoCache[pageIndex]?.let { return@withPageGate QuireResult.Success(it) }
                backend.openPage(pageIndex).use { page ->
                    val width = page.width
                    val height = page.height
                    if (width <= 0 || height <= 0) {
                        return@withPageGate QuireResult.Failure(
                            PdfError.CorruptedDocument("PDF page has invalid dimensions."),
                        )
                    }
                    // Android PdfRenderer.Page dimensions already reflect the displayed CropBox
                    // orientation (post-/Rotate), so rotation relative to rendered output is 0.
                    val pageInfo = PdfPageInfo(
                        pageIndex = pageIndex,
                        widthPt = width.toFloat(),
                        heightPt = height.toFloat(),
                        rotationDegrees = 0,
                    )
                    pageInfoCache[pageIndex] = pageInfo
                    QuireResult.Success(pageInfo)
                }
            }
        }
    }

    override suspend fun renderPage(
        pageIndex: Int,
        target: RenderTarget,
    ): QuireResult<Bitmap> {
        if (closed.get()) return closedFailure()
        if (pageIndex !in 0 until info.pageCount) return invalidPageFailure(pageIndex)
        if (target.targetWidthPx <= 0 || target.maxPixels <= 0) {
            return QuireResult.Failure(PdfError.Unknown("Render target dimensions must be positive."))
        }

        return withContext(dispatchers.io) {
            currentCoroutineContext().ensureActive()
            withPageGate("Unable to render PDF page.") {
                backend.openPage(pageIndex).use { page ->
                    val dimensions = RenderDimensionCalculator.compute(
                        pageWidthPt = page.width,
                        pageHeightPt = page.height,
                        target = target,
                    ) ?: return@withPageGate QuireResult.Failure(
                        PdfError.CorruptedDocument("PDF page has invalid dimensions."),
                    )

                    currentCoroutineContext().ensureActive()

                    val bitmap = bitmapFactory(dimensions.widthPx, dimensions.heightPx)
                    try {
                        page.render(bitmap)
                        currentCoroutineContext().ensureActive()
                        QuireResult.Success(bitmap)
                    } catch (t: Throwable) {
                        // Bitmap has not been handed to callers or Compose; recycle immediately so
                        // cancellations and render failures never leak pixel buffers.
                        runCatching { bitmap.recycle() }
                        throw t
                    }
                }
            }
        }
    }

    override suspend fun search(
        query: String,
        onProgress: ProgressSink,
    ): QuireResult<List<PdfSearchMatch>> {
        if (closed.get()) return closedFailure()
        if (query.isBlank()) return QuireResult.Success(emptyList())

        return withContext(dispatchers.io) {
            val totalPages = info.pageCount
            val matches = mutableListOf<PdfSearchMatch>()

            for (pageIndex in 0 until totalPages) {
                currentCoroutineContext().ensureActive()
                if (closed.get()) return@withContext closedFailure()

                // Acquire pageMutex per page rather than across the entire document so concurrent
                // renderPage calls for visible pages are never starved during long searches.
                val pageResult = withPageGate("Unable to search PDF text.") {
                    backend.openPage(pageIndex).use { page ->
                        val pageWidth = page.width
                        val pageHeight = page.height
                        val rawMatches = page.searchText(query)
                        val pageMatches = buildList {
                            var matchIdx = 0
                            for (rawRects in rawMatches) {
                                currentCoroutineContext().ensureActive()
                                val normalized = SearchBoundsConverter.fromRawRects(
                                    rects = rawRects,
                                    pageWidth = pageWidth,
                                    pageHeight = pageHeight,
                                )
                                if (normalized.isNotEmpty()) {
                                    add(
                                        PdfSearchMatch(
                                            pageIndex = pageIndex,
                                            matchIndexOnPage = matchIdx++,
                                            boundsNormalized = normalized,
                                        ),
                                    )
                                }
                            }
                        }
                        QuireResult.Success(pageMatches)
                    }
                }

                when (pageResult) {
                    is QuireResult.Failure -> return@withContext pageResult
                    is QuireResult.Success -> matches.addAll(pageResult.data)
                }

                currentCoroutineContext().ensureActive()
                onProgress(
                    PdfOperationProgress(
                        stage = PdfOperationStage.PROCESSING_PAGES,
                        completed = (pageIndex + 1).toLong(),
                        total = totalPages.toLong(),
                    ),
                )
            }

            QuireResult.Success(matches)
        }
    }

    override suspend fun extractOutline(): QuireResult<List<PdfOutlineItem>> {
        if (closed.get()) return closedFailure()
        cachedOutline?.let { return QuireResult.Success(it) }

        return withContext(dispatchers.io) {
            currentCoroutineContext().ensureActive()
            outlineMutex.withLock {
                if (closed.get()) return@withLock closedFailure()
                cachedOutline?.let { return@withLock QuireResult.Success(it) }

                val localPassword = synchronized(passwordLock) {
                    if (closed.get()) {
                        null
                    } else {
                        passwordCopy?.let { PdfPassword(it.asCharArrayCopy()) }
                    }
                }

                try {
                    currentCoroutineContext().ensureActive()
                    val outline = outlineExtractor.extract(source, localPassword)
                    cachedOutline = outline
                    QuireResult.Success(outline)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    QuireResult.Failure(
                        PdfReadErrorMapper.mapRuntimeError(t, "Unable to extract PDF outline."),
                    )
                } finally {
                    localPassword?.clear()
                }
            }
        }
    }

    override suspend fun extractPageText(pageIndex: Int): QuireResult<String> {
        if (closed.get()) return closedFailure()
        if (pageIndex !in 0 until info.pageCount) return invalidPageFailure(pageIndex)

        return withContext(dispatchers.io) {
            currentCoroutineContext().ensureActive()
            val localPassword = synchronized(passwordLock) {
                if (closed.get()) null else passwordCopy?.let { PdfPassword(it.asCharArrayCopy()) }
            }
            if (closed.get()) {
                localPassword?.clear()
                return@withContext closedFailure()
            }
            try {
                val text = pageTextExtractor.extractPageText(source, pageIndex, localPassword)
                QuireResult.Success(text)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                QuireResult.Failure(
                    PdfReadErrorMapper.mapRuntimeError(t, "Unable to extract text from this page."),
                )
            } finally {
                localPassword?.clear()
            }
        }
    }

    /**
     * Idempotent, non-blocking session teardown.
     *
     * Guarantees `PdfRenderer.close()` is never invoked concurrently with an open
     * `PdfRenderer.Page`: if a page operation currently holds [pageMutex], resource cleanup
     * is deferred to immediately after that page closes and unlocks [pageMutex].
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        pageInfoCache.clear()
        cachedOutline = null
        tryFinalizeResourcesIfIdle()
    }

    private suspend fun <T> withPageGate(
        safeErrorMessage: String,
        block: suspend () -> QuireResult<T>,
    ): QuireResult<T> {
        try {
            return pageMutex.withLock {
                if (closed.get()) {
                    closeResourcesOnce()
                    return@withLock closedFailure()
                }
                currentCoroutineContext().ensureActive()
                try {
                    block()
                } catch (t: Throwable) {
                    QuireResult.Failure(PdfReadErrorMapper.mapRuntimeError(t, safeErrorMessage))
                }
            }
        } finally {
            // Post-unlock handoff closes resources safely if close() raced with our active lock.
            if (closed.get()) {
                tryFinalizeResourcesIfIdle()
            }
        }
    }

    private fun tryFinalizeResourcesIfIdle() {
        if (!resourcesClosed.get() && pageMutex.tryLock()) {
            try {
                if (closed.get()) {
                    closeResourcesOnce()
                }
            } finally {
                pageMutex.unlock()
            }
        }
    }

    private fun closeResourcesOnce() {
        if (!resourcesClosed.compareAndSet(false, true)) return
        synchronized(passwordLock) {
            passwordCopy?.clear()
        }
        runCatching { backend.close() }
        runCatching { pfd.close() }
        runCatching { source.close() }
    }

    private fun closedFailure(): QuireResult.Failure =
        QuireResult.Failure(PdfError.Unknown("PDF session is already closed."))

    private fun invalidPageFailure(pageIndex: Int): QuireResult.Failure =
        QuireResult.Failure(
            PdfError.InvalidPageRange(
                expression = (pageIndex + 1).toString(),
                pageCount = info.pageCount,
            ),
        )
}
