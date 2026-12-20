package com.quire.pdf.core.pdfengine.mutation

import android.content.Context
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.pdfengine.PageRangeParser
import com.quire.pdf.core.pdfengine.PdfMutationEngine

/**
 * Factory entry point for `:app`'s manual dependency container (`QuireAppContainer`).
 */
object PdfMutationEngineFactory {

    fun createMutationEngine(
        appContext: Context,
        sourceResolver: PdfSourceResolver,
        stagingStore: StagingAndPendingStore,
        dispatchers: QuireDispatchers,
    ): PdfMutationEngine = HybridPdfMutationEngine(
        appContext = appContext.applicationContext,
        sourceResolver = sourceResolver,
        stagingStore = stagingStore,
        dispatchers = dispatchers,
    )

    fun createPageRangeParser(): PageRangeParser = DefaultPageRangeParser()
}
