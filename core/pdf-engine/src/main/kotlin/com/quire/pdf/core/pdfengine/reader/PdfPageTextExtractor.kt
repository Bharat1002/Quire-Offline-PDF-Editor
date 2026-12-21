package com.quire.pdf.core.pdfengine.reader

import android.content.Context
import android.os.ParcelFileDescriptor
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.model.PdfPassword
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

internal fun interface PdfPageTextExtractor {
    suspend fun extractPageText(
        source: ResolvedPdfSource,
        pageIndex: Int,
        password: PdfPassword?,
    ): String
}

/**
 * Lazy, disk-backed per-page text extractor for strictly offline Read Aloud (TTS).
 *
 * Uses PDFBox-Android's [PDFTextStripper] scoped to a single 1-based page with
 * `MemoryUsageSetting.setupTempFileOnly()`, initializing resources lazily on `dispatchers.io`
 * only when Read Aloud is explicitly invoked.
 */
internal class PdfBoxPageTextExtractor(
    private val appContext: Context?,
    private val dispatchers: QuireDispatchers,
    private val scratchDirProvider: () -> File?,
) : PdfPageTextExtractor {

    override suspend fun extractPageText(
        source: ResolvedPdfSource,
        pageIndex: Int,
        password: PdfPassword?,
    ): String = withContext(dispatchers.io) {
        currentCoroutineContext().ensureActive()
        ensureResourcesInitialized()
        val memorySetting = createDiskBackedMemorySetting()
        val passwordStr = password?.takeUnless { it.isEmpty() }?.asStringUnsafe().orEmpty()

        source.openSeekableDescriptor().use { pfd ->
            ParcelFileDescriptor.AutoCloseInputStream(pfd)
                .buffered(STREAM_BUFFER_BYTES)
                .use { inputStream ->
                    PDDocument.load(inputStream, passwordStr, memorySetting).use { doc ->
                        extractFromDocument(doc, pageIndex)
                    }
                }
        }
    }

    internal suspend fun extractFromFile(
        file: File,
        pageIndex: Int,
        password: PdfPassword? = null,
    ): String = withContext(dispatchers.io) {
        currentCoroutineContext().ensureActive()
        ensureResourcesInitialized()
        val memorySetting = createDiskBackedMemorySetting()
        val passwordStr = password?.takeUnless { it.isEmpty() }?.asStringUnsafe().orEmpty()

        PDDocument.load(file, passwordStr, memorySetting).use { doc ->
            extractFromDocument(doc, pageIndex)
        }
    }

    internal suspend fun extractFromDocument(document: PDDocument, pageIndex: Int): String {
        currentCoroutineContext().ensureActive()
        val totalPages = document.numberOfPages
        if (pageIndex !in 0 until totalPages) return ""

        val stripper = PDFTextStripper().apply {
            sortByPosition = true
            startPage = pageIndex + 1
            endPage = pageIndex + 1
        }
        val raw = stripper.getText(document).orEmpty()
        currentCoroutineContext().ensureActive()
        return normalizeExtractedText(raw)
    }

    private fun ensureResourcesInitialized() {
        val ctx = appContext ?: return
        synchronized(INIT_LOCK) {
            if (!resourcesInitialized) {
                PDFBoxResourceLoader.init(ctx.applicationContext)
                resourcesInitialized = true
            }
        }
    }

    private fun createDiskBackedMemorySetting(): MemoryUsageSetting {
        val base = MemoryUsageSetting.setupTempFileOnly()
        val dir = runCatching { scratchDirProvider() }.getOrNull()
        return if (dir != null && (dir.exists() || dir.mkdirs())) {
            base.setTempDir(dir)
        } else {
            base
        }
    }

    internal companion object {
        private const val STREAM_BUFFER_BYTES = 64 * 1024
        private val INIT_LOCK = Any()

        @Volatile
        private var resourcesInitialized = false

        fun normalizeExtractedText(raw: String): String =
            raw.replace("\r\n", "\n")
                .replace('\r', '\n')
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
                .trim()
    }
}
