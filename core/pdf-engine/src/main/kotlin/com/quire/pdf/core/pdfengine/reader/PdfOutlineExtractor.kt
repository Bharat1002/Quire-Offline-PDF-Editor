package com.quire.pdf.core.pdfengine.reader

import android.content.Context
import android.os.ParcelFileDescriptor
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.model.PdfOutlineItem
import com.quire.pdf.core.model.PdfPassword
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap

internal fun interface PdfOutlineExtractor {
    suspend fun extract(
        source: ResolvedPdfSource,
        password: PdfPassword?,
    ): List<PdfOutlineItem>
}

/**
 * Lazy, disk-backed document outline (TOC) extractor using PDFBox-Android's catalog parser.
 *
 * Strictly adheres to Quire's memory & safety invariants:
 * - Never buffers entire PDFs in RAM (`MemoryUsageSetting.setupTempFileOnly()` pointed at scratchDir).
 * - Initializes `PDFBoxResourceLoader` lazily and thread-safely on `dispatchers.io`.
 * - Guards against malformed/cyclic outline dictionaries via identity-based cycle detection,
 *   a strict [MAX_OUTLINE_DEPTH] cap (8 levels), and a total item ceiling ([MAX_OUTLINE_ITEMS]).
 * - Always rethrows [CancellationException]; degrades gracefully to `emptyList()` on optional TOC errors.
 */
internal class PdfBoxOutlineExtractor(
    private val appContext: Context?,
    private val dispatchers: QuireDispatchers,
    private val scratchDirProvider: () -> File?,
) : PdfOutlineExtractor {

    override suspend fun extract(
        source: ResolvedPdfSource,
        password: PdfPassword?,
    ): List<PdfOutlineItem> = withContext(dispatchers.io) {
        currentCoroutineContext().ensureActive()
        ensureResourcesInitialized()
        val memorySetting = createDiskBackedMemorySetting()
        val passwordStr = password?.takeUnless { it.isEmpty() }?.asStringUnsafe().orEmpty()

        try {
            source.openSeekableDescriptor().use { pfd ->
                ParcelFileDescriptor.AutoCloseInputStream(pfd)
                    .buffered(STREAM_BUFFER_BYTES)
                    .use { inputStream ->
                        PDDocument.load(inputStream, passwordStr, memorySetting).use { doc ->
                            extractFromDocument(doc)
                        }
                    }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyList()
        }
    }

    internal suspend fun extractFromFile(
        file: File,
        password: PdfPassword? = null,
    ): List<PdfOutlineItem> = withContext(dispatchers.io) {
        currentCoroutineContext().ensureActive()
        ensureResourcesInitialized()
        val memorySetting = createDiskBackedMemorySetting()
        val passwordStr = password?.takeUnless { it.isEmpty() }?.asStringUnsafe().orEmpty()

        try {
            PDDocument.load(file, passwordStr, memorySetting).use { doc ->
                extractFromDocument(doc)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyList()
        }
    }

    internal suspend fun extractFromDocument(document: PDDocument): List<PdfOutlineItem> {
        val outline = document.documentCatalog?.documentOutline ?: return emptyList()
        val totalPages = document.numberOfPages
        if (totalPages <= 0) return emptyList()

        // Pre-index page COSDictionary -> 0-based index once for O(1) destination lookup.
        val pageIndexByCos = IdentityHashMap<COSDictionary, Int>(totalPages)
        var idx = 0
        for (page in document.pages) {
            currentCoroutineContext().ensureActive()
            page.cosObject?.let { pageIndexByCos[it] = idx }
            idx++
        }

        val visited: MutableSet<COSDictionary> = Collections.newSetFromMap(IdentityHashMap())
        val counter = IntArray(1)
        return extractChildren(
            parent = outline,
            document = document,
            pageIndexByCos = pageIndexByCos,
            totalPages = totalPages,
            depth = 0,
            visited = visited,
            counter = counter,
        )
    }

    private suspend fun extractChildren(
        parent: PDOutlineNode,
        document: PDDocument,
        pageIndexByCos: IdentityHashMap<COSDictionary, Int>,
        totalPages: Int,
        depth: Int,
        visited: MutableSet<COSDictionary>,
        counter: IntArray,
    ): List<PdfOutlineItem> {
        if (depth >= MAX_OUTLINE_DEPTH || counter[0] >= MAX_OUTLINE_ITEMS) {
            return emptyList()
        }

        val items = mutableListOf<PdfOutlineItem>()
        var current: PDOutlineItem? = runCatching { parent.firstChild }.getOrNull()

        while (current != null && counter[0] < MAX_OUTLINE_ITEMS) {
            currentCoroutineContext().ensureActive()

            val cosDict = current.cosObject
            if (cosDict == null || !visited.add(cosDict)) {
                // Cyclic outline reference detected; terminate this sibling chain safely.
                break
            }
            counter[0]++

            val children = if (depth + 1 < MAX_OUTLINE_DEPTH) {
                extractChildren(
                    parent = current,
                    document = document,
                    pageIndexByCos = pageIndexByCos,
                    totalPages = totalPages,
                    depth = depth + 1,
                    visited = visited,
                    counter = counter,
                )
            } else {
                emptyList()
            }

            val directPageIndex = resolvePageIndex(current, document, pageIndexByCos, totalPages)
            val effectivePageIndex = when {
                directPageIndex != null -> directPageIndex
                children.isNotEmpty() -> children.first().pageIndex
                else -> null
            }

            if (effectivePageIndex != null) {
                val rawTitle = runCatching { current.title }.getOrNull()?.trim().orEmpty()
                val title = rawTitle.ifEmpty { "Page ${effectivePageIndex + 1}" }
                items += PdfOutlineItem(
                    title = title,
                    pageIndex = effectivePageIndex,
                    children = children,
                )
            }

            current = runCatching { current.nextSibling }.getOrNull()
        }

        return items
    }

    private fun resolvePageIndex(
        item: PDOutlineItem,
        document: PDDocument,
        pageIndexByCos: IdentityHashMap<COSDictionary, Int>,
        totalPages: Int,
    ): Int? {
        val page = runCatching { item.findDestinationPage(document) }.getOrNull() ?: return null
        val cos = page.cosObject ?: return null
        val index = pageIndexByCos[cos] ?: return null
        return index.takeIf { it in 0 until totalPages }
    }

    private fun ensureResourcesInitialized() {
        val ctx = appContext ?: return
        if (!PDFBoxResourceLoader.isReady()) {
            synchronized(resourceInitLock) {
                if (!PDFBoxResourceLoader.isReady()) {
                    PDFBoxResourceLoader.init(ctx)
                }
            }
        }
    }

    private fun createDiskBackedMemorySetting(): MemoryUsageSetting {
        val setting = MemoryUsageSetting.setupTempFileOnly()
        val scratchDir = scratchDirProvider()
        if (scratchDir != null) {
            if (!scratchDir.exists()) {
                scratchDir.mkdirs()
            }
            if (scratchDir.isDirectory && scratchDir.canWrite()) {
                setting.setTempDir(scratchDir)
            }
        }
        return setting
    }

    internal companion object {
        const val MAX_OUTLINE_DEPTH = 8
        const val MAX_OUTLINE_ITEMS = 2_000
        private const val STREAM_BUFFER_BYTES = 64 * 1024
        private val resourceInitLock = Any()
    }
}
