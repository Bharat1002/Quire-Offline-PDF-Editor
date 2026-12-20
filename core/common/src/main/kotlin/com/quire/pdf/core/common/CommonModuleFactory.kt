package com.quire.pdf.core.common

import android.content.Context
import java.io.File

/** Bundled `:core:common` dependencies for manual constructor injection in `:app`'s `QuireAppContainer`. */
data class CommonModuleDependencies(
    val dispatchers: QuireDispatchers,
    val safUriHelper: SafUriHelper,
    val stagingAndPendingStore: StagingAndPendingStore,
    val pdfSourceResolver: PdfSourceResolver,
)

/**
 * Constructor-injected factory creating all `:core:common` service implementations
 * without reflection or DI framework overhead (ADR-009).
 */
object CommonModuleFactory {

    fun createDispatchers(): QuireDispatchers = DefaultQuireDispatchers()

    fun createSafUriHelper(context: Context): SafUriHelper {
        val appContext = context.applicationContext ?: context
        return DefaultSafUriHelper(context = appContext)
    }

    fun createStagingAndPendingStore(
        context: Context,
        dispatchers: QuireDispatchers = createDispatchers(),
    ): StagingAndPendingStore {
        val appContext = context.applicationContext ?: context
        return DefaultStagingAndPendingStore(
            context = appContext,
            dispatchers = dispatchers,
        )
    }

    fun createPdfSourceResolver(
        context: Context,
        safUriHelper: SafUriHelper = createSafUriHelper(context),
        stagingAndPendingStore: StagingAndPendingStore = createStagingAndPendingStore(context),
        dispatchers: QuireDispatchers = createDispatchers(),
    ): PdfSourceResolver {
        val appContext = context.applicationContext ?: context
        return DefaultPdfSourceResolver(
            context = appContext,
            safUriHelper = safUriHelper,
            dispatchers = dispatchers,
            importSpoolDirProvider = {
                (stagingAndPendingStore as? DefaultStagingAndPendingStore)?.importSpoolDir()
                    ?: File(appContext.cacheDir, DefaultStagingAndPendingStore.IMPORT_SPOOL_DIR_NAME)
            },
        )
    }

    fun create(context: Context): CommonModuleDependencies {
        val appContext = context.applicationContext ?: context
        val dispatchers = createDispatchers()
        val safUriHelper = createSafUriHelper(appContext)
        val stagingStore = createStagingAndPendingStore(
            context = appContext,
            dispatchers = dispatchers,
        )
        val sourceResolver = createPdfSourceResolver(
            context = appContext,
            safUriHelper = safUriHelper,
            stagingAndPendingStore = stagingStore,
            dispatchers = dispatchers,
        )
        return CommonModuleDependencies(
            dispatchers = dispatchers,
            safUriHelper = safUriHelper,
            stagingAndPendingStore = stagingStore,
            pdfSourceResolver = sourceResolver,
        )
    }
}
