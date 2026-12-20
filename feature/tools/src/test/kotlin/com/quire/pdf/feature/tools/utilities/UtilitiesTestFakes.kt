package com.quire.pdf.feature.tools.utilities

import android.net.Uri
import android.os.ParcelFileDescriptor
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.model.CompressionOutcome
import com.quire.pdf.core.model.CompressionPreset
import com.quire.pdf.core.model.EncryptionConfig
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.WatermarkConfig
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.ProgressSink
import com.quire.pdf.core.testing.FakePdfMutationEngine

internal class TestResolvedPdfSource(
    override val sourceUri: Uri,
    override val displayName: String = "Sample.pdf",
    override val byteSize: Long? = 12_345L,
    override val isSpooledCopy: Boolean = false,
) : ResolvedPdfSource {
    var closed: Boolean = false

    override fun openSeekableDescriptor(): ParcelFileDescriptor {
        error("openSeekableDescriptor should not be called by ViewModel unit tests")
    }

    override fun close() {
        closed = true
    }
}

internal class TestPdfSourceResolver : PdfSourceResolver {
    var nextResult: QuireResult<ResolvedPdfSource>? = null
    val createdSources = mutableListOf<TestResolvedPdfSource>()

    override suspend fun resolveSeekable(
        uri: Uri,
        onProgress: (PdfOperationProgress) -> Unit,
    ): QuireResult<ResolvedPdfSource> {
        nextResult?.let { return it }
        val source = TestResolvedPdfSource(
            sourceUri = uri,
            displayName = uri.lastPathSegment ?: "Sample.pdf",
        )
        createdSources += source
        return QuireResult.Success(source)
    }
}

internal class RecordingPdfMutationEngine(
    private val delegate: FakePdfMutationEngine = FakePdfMutationEngine(),
) : PdfMutationEngine by delegate {

    var compressHandler: (suspend (Uri, CompressionPreset, PdfPassword?, ProgressSink) -> QuireResult<CompressionOutcome>)? = null
    var encryptHandler: (suspend (Uri, EncryptionConfig, PdfPassword?, ProgressSink) -> QuireResult<PendingPdfOutput>)? = null
    var decryptHandler: (suspend (Uri, PdfPassword, ProgressSink) -> QuireResult<PendingPdfOutput>)? = null
    var stripMetadataHandler: (suspend (Uri, PdfPassword?, ProgressSink) -> QuireResult<PendingPdfOutput>)? = null
    var applyWatermarkHandler: (suspend (Uri, WatermarkConfig, PdfPassword?, ProgressSink) -> QuireResult<PendingPdfOutput>)? = null

    var compressCallCount: Int = 0
    var lastCompressPreset: CompressionPreset? = null

    var encryptCallCount: Int = 0
    var lastEncryptionConfig: EncryptionConfig? = null
    var lastCapturedUserPassword: String? = null
    var lastCapturedOwnerPassword: String? = null

    var decryptCallCount: Int = 0
    var lastCapturedDecryptPassword: String? = null

    var stripMetadataCallCount: Int = 0

    var applyWatermarkCallCount: Int = 0
    var lastWatermarkConfig: WatermarkConfig? = null

    override suspend fun compress(
        sourceUri: Uri,
        preset: CompressionPreset,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<CompressionOutcome> {
        compressCallCount++
        lastCompressPreset = preset
        return compressHandler?.invoke(sourceUri, preset, password, onProgress)
            ?: delegate.compress(sourceUri, preset, password, onProgress)
    }

    override suspend fun encrypt(
        sourceUri: Uri,
        config: EncryptionConfig,
        existingPassword: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> {
        encryptCallCount++
        lastEncryptionConfig = config
        lastCapturedUserPassword = config.userPassword.asStringUnsafe()
        lastCapturedOwnerPassword = config.ownerPassword.asStringUnsafe()
        return encryptHandler?.invoke(sourceUri, config, existingPassword, onProgress)
            ?: delegate.encrypt(sourceUri, config, existingPassword, onProgress)
    }

    override suspend fun decrypt(
        sourceUri: Uri,
        currentPassword: PdfPassword,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> {
        decryptCallCount++
        lastCapturedDecryptPassword = currentPassword.asStringUnsafe()
        return decryptHandler?.invoke(sourceUri, currentPassword, onProgress)
            ?: delegate.decrypt(sourceUri, currentPassword, onProgress)
    }

    override suspend fun stripMetadata(
        sourceUri: Uri,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> {
        stripMetadataCallCount++
        return stripMetadataHandler?.invoke(sourceUri, password, onProgress)
            ?: delegate.stripMetadata(sourceUri, password, onProgress)
    }

    override suspend fun applyWatermark(
        sourceUri: Uri,
        config: WatermarkConfig,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> {
        applyWatermarkCallCount++
        lastWatermarkConfig = config
        return applyWatermarkHandler?.invoke(sourceUri, config, password, onProgress)
            ?: delegate.applyWatermark(sourceUri, config, password, onProgress)
    }
}

internal fun PdfPassword.isZeroed(): Boolean =
    asCharArrayCopy().all { it == '\u0000' }
