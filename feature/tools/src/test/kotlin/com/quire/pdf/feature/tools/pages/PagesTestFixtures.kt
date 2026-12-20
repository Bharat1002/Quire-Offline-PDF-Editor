package com.quire.pdf.feature.tools.pages

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.CompressionOutcome
import com.quire.pdf.core.model.CompressionPreset
import com.quire.pdf.core.model.EncryptionConfig
import com.quire.pdf.core.model.ImagesToPdfRequest
import com.quire.pdf.core.model.PageTransformSpec
import com.quire.pdf.core.model.PdfAnnotationCommand
import com.quire.pdf.core.model.PdfDocumentInfo
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfFormSupport
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.TextToPdfRequest
import com.quire.pdf.core.model.WatermarkConfig
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.pdfengine.PdfReadSession
import com.quire.pdf.core.pdfengine.ProgressSink
import com.quire.pdf.core.testing.FakePdfMutationEngine
import com.quire.pdf.core.testing.FakePdfReadSession
import com.quire.pdf.core.testing.FakeStagingAndPendingStore
import java.io.File

internal class FakeResolvedPdfSource(
    override val sourceUri: Uri,
    override val displayName: String,
    override val byteSize: Long? = 4_096L,
    override val isSpooledCopy: Boolean = false,
) : ResolvedPdfSource {
    var closed: Boolean = false

    override fun openSeekableDescriptor(): ParcelFileDescriptor {
        throw UnsupportedOperationException("Not needed in unit tests with FakePdfReadEngine")
    }

    override fun close() {
        closed = true
    }
}

internal class FakePdfSourceResolver : PdfSourceResolver {
    val displayNames = mutableMapOf<String, String>()
    val byteSizes = mutableMapOf<String, Long>()
    val failuresByUri = mutableMapOf<String, PdfError>()
    val createdSources = mutableListOf<FakeResolvedPdfSource>()

    override suspend fun resolveSeekable(
        uri: Uri,
        onProgress: (PdfOperationProgress) -> Unit,
    ): QuireResult<ResolvedPdfSource> {
        failuresByUri[uri.toString()]?.let { return QuireResult.Failure(it) }
        val source = FakeResolvedPdfSource(
            sourceUri = uri,
            displayName = displayNames[uri.toString()] ?: uri.lastPathSegment ?: "Document.pdf",
            byteSize = byteSizes[uri.toString()] ?: 4_096L,
        )
        createdSources += source
        return QuireResult.Success(source)
    }
}

/**
 * Per-URI configurable read engine for multi-file scenarios (e.g., Merge with mixed encrypted &
 * plain PDFs, or Split with custom page counts).
 */
internal class ConfigurablePdfReadEngine(
    var defaultPageCount: Int = 5,
) : PdfReadEngine {
    val pageCountsByUri = mutableMapOf<String, Int>()
    val requiredPasswordsByUri = mutableMapOf<String, String>()
    val errorsByUri = mutableMapOf<String, PdfError>()
    val createdSessions = mutableListOf<FakePdfReadSession>()

    override suspend fun openSession(
        source: ResolvedPdfSource,
        password: PdfPassword?,
    ): QuireResult<PdfReadSession> {
        val key = source.sourceUri.toString()
        errorsByUri[key]?.let { return QuireResult.Failure(it) }

        val requiredPwd = requiredPasswordsByUri[key]
        if (requiredPwd != null) {
            if (password == null || password.isEmpty()) {
                return QuireResult.Failure(PdfError.PasswordRequired(source.displayName))
            }
            if (password.asStringUnsafe() != requiredPwd) {
                return QuireResult.Failure(PdfError.InvalidPassword)
            }
        }

        val pages = pageCountsByUri[key] ?: defaultPageCount
        val session = FakePdfReadSession(
            info = PdfDocumentInfo(
                pageCount = pages,
                isPasswordProtected = requiredPwd != null,
                supportsTextSearch = true,
                supportsTextSelection = true,
                formSupport = PdfFormSupport.NONE,
            ),
        )
        createdSessions += session
        return QuireResult.Success(session)
    }

    override suspend fun renderCoverThumbnail(
        source: ResolvedPdfSource,
        targetWidthPx: Int,
    ): QuireResult<Bitmap> = QuireResult.Failure(PdfError.UnsupportedFeature("Cover thumbnail"))
}

/**
 * Controllable [PdfMutationEngine] delegating to [FakePdfMutationEngine] while recording
 * invocations, seeding [FakeStagingAndPendingStore], and supporting custom handlers (warnings,
 * cancellation, failures).
 */
internal class RecordingPdfMutationEngine(
    private val stagingStore: FakeStagingAndPendingStore,
    private val delegate: FakePdfMutationEngine = FakePdfMutationEngine(),
) : PdfMutationEngine {
    val organizeCalls = mutableListOf<List<PageTransformSpec>>()
    val mergeCalls = mutableListOf<Pair<List<Uri>, Map<Int, String>>>()
    val splitCalls = mutableListOf<Pair<List<List<Int>>, String>>()

    var organizeWarnings: List<String> = emptyList()
    var mergeWarnings: List<String> = emptyList()
    var splitWarnings: List<String> = emptyList()

    var mergeInterceptor: (suspend (List<Uri>, Map<Int, PdfPassword>, ProgressSink) -> QuireResult<PendingPdfOutput>)? = null
    var organizeInterceptor: (suspend (Uri, List<PageTransformSpec>, PdfPassword?, ProgressSink) -> QuireResult<PendingPdfOutput>)? = null
    var splitInterceptor: (suspend (Uri, List<List<Int>>, String, PdfPassword?, ProgressSink) -> QuireResult<List<PendingPdfOutput>>)? = null

    override suspend fun createFromImages(request: ImagesToPdfRequest, onProgress: ProgressSink) =
        delegate.createFromImages(request, onProgress)

    override suspend fun createFromText(request: TextToPdfRequest, onProgress: ProgressSink) =
        delegate.createFromText(request, onProgress)

    override suspend fun applyAnnotations(
        sourceUri: Uri,
        commands: List<PdfAnnotationCommand>,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ) = delegate.applyAnnotations(sourceUri, commands, password, onProgress)

    override suspend fun organizePages(
        sourceUri: Uri,
        pageSpecs: List<PageTransformSpec>,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> {
        organizeCalls += pageSpecs
        organizeInterceptor?.let { return it(sourceUri, pageSpecs, password, onProgress) }
        val result = delegate.organizePages(sourceUri, pageSpecs, password, onProgress)
        return when (result) {
            is QuireResult.Success -> {
                val enriched = result.data.copy(warnings = organizeWarnings)
                stagingStore.pending[enriched.id] = enriched
                QuireResult.Success(enriched, warnings = organizeWarnings)
            }
            is QuireResult.Failure -> result
        }
    }

    override suspend fun merge(
        sourceUris: List<Uri>,
        passwordsByIndex: Map<Int, PdfPassword>,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> {
        val snapshotPasswords = passwordsByIndex.mapValues { (_, pwd) -> pwd.asStringUnsafe() }
        mergeCalls += sourceUris to snapshotPasswords
        mergeInterceptor?.let { return it(sourceUris, passwordsByIndex, onProgress) }
        val result = delegate.merge(sourceUris, passwordsByIndex, onProgress)
        return when (result) {
            is QuireResult.Success -> {
                val enriched = result.data.copy(warnings = mergeWarnings)
                stagingStore.pending[enriched.id] = enriched
                QuireResult.Success(enriched, warnings = mergeWarnings)
            }
            is QuireResult.Failure -> result
        }
    }

    override suspend fun split(
        sourceUri: Uri,
        pageGroups: List<List<Int>>,
        baseFileName: String,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<List<PendingPdfOutput>> {
        splitCalls += pageGroups to baseFileName
        splitInterceptor?.let { return it(sourceUri, pageGroups, baseFileName, password, onProgress) }
        val result = delegate.split(sourceUri, pageGroups, baseFileName, password, onProgress)
        return when (result) {
            is QuireResult.Success -> {
                val outputs = result.data.mapIndexed { idx, pending ->
                    pending.copy(
                        suggestedFileName = "${baseFileName}_part${idx + 1}.pdf",
                        warnings = splitWarnings,
                    )
                }
                outputs.forEach { stagingStore.pending[it.id] = it }
                QuireResult.Success(outputs, warnings = splitWarnings)
            }
            is QuireResult.Failure -> result
        }
    }

    override suspend fun compress(
        sourceUri: Uri,
        preset: CompressionPreset,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<CompressionOutcome> = delegate.compress(sourceUri, preset, password, onProgress)

    override suspend fun encrypt(
        sourceUri: Uri,
        config: EncryptionConfig,
        existingPassword: PdfPassword?,
        onProgress: ProgressSink,
    ) = delegate.encrypt(sourceUri, config, existingPassword, onProgress)

    override suspend fun decrypt(
        sourceUri: Uri,
        currentPassword: PdfPassword,
        onProgress: ProgressSink,
    ) = delegate.decrypt(sourceUri, currentPassword, onProgress)

    override suspend fun stripMetadata(
        sourceUri: Uri,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ) = delegate.stripMetadata(sourceUri, password, onProgress)

    override suspend fun applyWatermark(
        sourceUri: Uri,
        config: WatermarkConfig,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ) = delegate.applyWatermark(sourceUri, config, password, onProgress)
}

/**
 * [StagingAndPendingStore] wrapper adding per-pending-ID failure overrides for partial batch
 * export failure tests while delegating everything else to [FakeStagingAndPendingStore].
 */
internal class PerItemStagingStore(
    val delegate: FakeStagingAndPendingStore,
) : StagingAndPendingStore by delegate {
    val exportFailureByPendingId = mutableMapOf<String, PdfError>()
    val discardedIds = mutableListOf<String>()

    override suspend fun exportPendingToUri(
        pendingId: String,
        destinationUri: Uri,
        onProgress: (PdfOperationProgress) -> Unit,
    ): QuireResult<Long> {
        exportFailureByPendingId[pendingId]?.let { return QuireResult.Failure(it) }
        return delegate.exportPendingToUri(pendingId, destinationUri, onProgress)
    }

    override suspend fun discardPending(pendingId: String) {
        discardedIds += pendingId
        delegate.discardPending(pendingId)
    }
}

internal fun createTempStagingStore(): FakeStagingAndPendingStore {
    val dir = File(System.getProperty("java.io.tmpdir"), "quire_pages_test_${System.nanoTime()}").apply {
        mkdirs()
        deleteOnExit()
    }
    return FakeStagingAndPendingStore(dir)
}
