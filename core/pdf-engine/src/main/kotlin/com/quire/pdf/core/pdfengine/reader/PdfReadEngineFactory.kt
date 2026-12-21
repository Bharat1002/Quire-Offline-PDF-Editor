package com.quire.pdf.core.pdfengine.reader

import android.content.Context
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.pdfengine.PdfReadEngine
import java.io.File

/**
 * Public factory exporting Quire's Android 15+ native [PdfReadEngine] for `:app`'s
 * `QuireAppContainer` without exposing internal `PdfRenderer` or PDFBox implementation classes.
 */
object PdfReadEngineFactory {

    /**
     * Creates a [PdfReadEngine] wired to Quire's managed scratch directory for optional
     * disk-backed document outline (TOC) extraction.
     */
    fun create(
        context: Context,
        dispatchers: QuireDispatchers,
        stagingStore: StagingAndPendingStore,
    ): PdfReadEngine = NativePdfReadEngine(
        dispatchers = dispatchers,
        outlineExtractor = PdfBoxOutlineExtractor(
            appContext = context.applicationContext,
            dispatchers = dispatchers,
            scratchDirProvider = { stagingStore.scratchDir() },
        ),
        pageTextExtractor = PdfBoxPageTextExtractor(
            appContext = context.applicationContext,
            dispatchers = dispatchers,
            scratchDirProvider = { stagingStore.scratchDir() },
        ),
    )

    /**
     * Creates a [PdfReadEngine] using only [QuireDispatchers] and an optional scratch directory.
     */
    fun create(
        dispatchers: QuireDispatchers,
        scratchDirProvider: () -> File? = { null },
    ): PdfReadEngine = NativePdfReadEngine(
        dispatchers = dispatchers,
        outlineExtractor = PdfBoxOutlineExtractor(
            appContext = null,
            dispatchers = dispatchers,
            scratchDirProvider = scratchDirProvider,
        ),
        pageTextExtractor = PdfBoxPageTextExtractor(
            appContext = null,
            dispatchers = dispatchers,
            scratchDirProvider = scratchDirProvider,
        ),
    )
}
