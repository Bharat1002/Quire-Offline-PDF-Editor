package com.quire.pdf

import android.content.Context
import com.quire.pdf.core.common.CommonModuleDependencies
import com.quire.pdf.core.common.CommonModuleFactory
import com.quire.pdf.core.database.DatabaseDependencies
import com.quire.pdf.core.database.DatabaseModuleFactory
import com.quire.pdf.core.pdfengine.PageRangeParser
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.pdfengine.mutation.PdfMutationEngineFactory
import com.quire.pdf.core.pdfengine.reader.PdfReadEngineFactory
import com.quire.pdf.feature.viewer.reader.PageBitmapCache

/**
 * Manual constructor-injected application composition root (ADR-009).
 * Zero Hilt/KAPT runtime overhead, instant startup, explicit dependency ownership.
 */
class QuireAppContainer(appContext: Context) {
    val common: CommonModuleDependencies = CommonModuleFactory.create(appContext)

    val database: DatabaseDependencies = DatabaseModuleFactory(
        applicationContext = appContext,
        stagingStore = common.stagingAndPendingStore,
        dispatchers = common.dispatchers,
    ).create()

    val pdfReadEngine: PdfReadEngine = PdfReadEngineFactory.create(
        context = appContext,
        dispatchers = common.dispatchers,
        stagingStore = common.stagingAndPendingStore,
    )

    val pdfMutationEngine: PdfMutationEngine = PdfMutationEngineFactory.createMutationEngine(
        appContext = appContext,
        sourceResolver = common.pdfSourceResolver,
        stagingStore = common.stagingAndPendingStore,
        dispatchers = common.dispatchers,
    )

    val pageRangeParser: PageRangeParser = PdfMutationEngineFactory.createPageRangeParser()

    val pageBitmapCache: PageBitmapCache = PageBitmapCache.fromContext(appContext)
}
