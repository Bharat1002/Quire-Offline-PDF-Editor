package com.quire.pdf.core.testing

import android.graphics.Bitmap
import android.net.Uri
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.model.CompressionOutcome
import com.quire.pdf.core.model.CompressionPreset
import com.quire.pdf.core.model.EncryptionConfig
import com.quire.pdf.core.model.ImagesToPdfRequest
import com.quire.pdf.core.model.PageTransformSpec
import com.quire.pdf.core.model.PdfAnnotationCommand
import com.quire.pdf.core.model.PdfDocumentInfo
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfFormSupport
import com.quire.pdf.core.model.PdfOutlineItem
import com.quire.pdf.core.model.PdfPageInfo
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PdfSearchMatch
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.TextToPdfRequest
import com.quire.pdf.core.model.WatermarkConfig
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.pdfengine.PdfReadSession
import com.quire.pdf.core.pdfengine.ProgressSink
import com.quire.pdf.core.pdfengine.RenderTarget
import java.util.UUID

class FakePdfReadSession(
    override val info: PdfDocumentInfo = PdfDocumentInfo(
        pageCount = 5,
        isPasswordProtected = false,
        supportsTextSearch = true,
        supportsTextSelection = true,
        formSupport = PdfFormSupport.NONE,
    ),
) : PdfReadSession {
    var closed = false
    var outline: List<PdfOutlineItem> = emptyList()
    var searchResults: List<PdfSearchMatch> = emptyList()
    var pageTextByIndex: Map<Int, String> = emptyMap()

    override suspend fun getPageInfo(pageIndex: Int): QuireResult<PdfPageInfo> =
        QuireResult.Success(PdfPageInfo(pageIndex, 595f, 842f, 0))

    override suspend fun renderPage(pageIndex: Int, target: RenderTarget): QuireResult<Bitmap> {
        val w = target.targetWidthPx.coerceAtLeast(1)
        val h = ((w * 842f) / 595f).toInt().coerceAtLeast(1)
        return QuireResult.Success(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888))
    }

    override suspend fun search(query: String, onProgress: ProgressSink): QuireResult<List<PdfSearchMatch>> =
        QuireResult.Success(searchResults)

    override suspend fun extractOutline(): QuireResult<List<PdfOutlineItem>> =
        QuireResult.Success(outline)

    override suspend fun extractPageText(pageIndex: Int): QuireResult<String> =
        QuireResult.Success(pageTextByIndex[pageIndex].orEmpty())

    override fun close() {
        closed = true
    }
}

class FakePdfReadEngine : PdfReadEngine {
    var nextOpenResult: QuireResult<PdfReadSession>? = null
    var requiredPassword: String? = null
    val createdSessions = mutableListOf<FakePdfReadSession>()

    override suspend fun openSession(
        source: ResolvedPdfSource,
        password: PdfPassword?,
    ): QuireResult<PdfReadSession> {
        nextOpenResult?.let { return it }
        val req = requiredPassword
        if (req != null) {
            if (password == null || password.isEmpty()) {
                return QuireResult.Failure(PdfError.PasswordRequired(source.displayName))
            }
            if (password.asStringUnsafe() != req) {
                return QuireResult.Failure(PdfError.InvalidPassword)
            }
        }
        val session = FakePdfReadSession()
        createdSessions += session
        return QuireResult.Success(session)
    }

    override suspend fun renderCoverThumbnail(
        source: ResolvedPdfSource,
        targetWidthPx: Int,
    ): QuireResult<Bitmap> =
        QuireResult.Success(Bitmap.createBitmap(targetWidthPx.coerceAtLeast(1), 360, Bitmap.Config.ARGB_8888))
}

class FakePdfMutationEngine : PdfMutationEngine {
    var failureOverride: PdfError? = null

    private fun fakePending(name: String, pages: Int, op: String): QuireResult<PendingPdfOutput> {
        failureOverride?.let { return QuireResult.Failure(it) }
        return QuireResult.Success(
            PendingPdfOutput(
                id = UUID.randomUUID().toString(),
                suggestedFileName = name,
                byteSize = 4_096L,
                pageCount = pages,
                createdEpochMs = System.currentTimeMillis(),
                operationLabel = op,
            ),
        )
    }

    override suspend fun createFromImages(request: ImagesToPdfRequest, onProgress: ProgressSink) =
        fakePending(request.suggestedFileName, request.items.size.coerceAtLeast(1), "Images to PDF")

    override suspend fun createFromText(request: TextToPdfRequest, onProgress: ProgressSink) =
        fakePending(request.suggestedFileName, 1, "Notes to PDF")

    override suspend fun applyAnnotations(
        sourceUri: Uri,
        commands: List<PdfAnnotationCommand>,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ) = fakePending("Annotated.pdf", 1, "Annotate PDF")

    override suspend fun organizePages(
        sourceUri: Uri,
        pageSpecs: List<PageTransformSpec>,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ) = fakePending("Organized.pdf", pageSpecs.size.coerceAtLeast(1), "Organize Pages")

    override suspend fun merge(
        sourceUris: List<Uri>,
        passwordsByIndex: Map<Int, PdfPassword>,
        onProgress: ProgressSink,
    ) = fakePending("Merged.pdf", sourceUris.size.coerceAtLeast(1), "Merge PDFs")

    override suspend fun split(
        sourceUri: Uri,
        pageGroups: List<List<Int>>,
        baseFileName: String,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<List<PendingPdfOutput>> {
        failureOverride?.let { return QuireResult.Failure(it) }
        val outputs = pageGroups.mapIndexed { idx, pages ->
            PendingPdfOutput(
                id = UUID.randomUUID().toString(),
                suggestedFileName = "${baseFileName}_part_${idx + 1}.pdf",
                byteSize = 2_048L,
                pageCount = pages.size,
                createdEpochMs = System.currentTimeMillis(),
                operationLabel = "Split PDF",
            )
        }
        return QuireResult.Success(outputs)
    }

    override suspend fun compress(
        sourceUri: Uri,
        preset: CompressionPreset,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<CompressionOutcome> {
        failureOverride?.let { return QuireResult.Failure(it) }
        val pending = PendingPdfOutput(
            id = UUID.randomUUID().toString(),
            suggestedFileName = "Compressed.pdf",
            byteSize = 2_000L,
            pageCount = 1,
            createdEpochMs = System.currentTimeMillis(),
            operationLabel = "Compress PDF",
        )
        return QuireResult.Success(CompressionOutcome(originalBytes = 10_000L, pendingOutput = pending, wasReduced = true))
    }

    override suspend fun encrypt(
        sourceUri: Uri,
        config: EncryptionConfig,
        existingPassword: PdfPassword?,
        onProgress: ProgressSink,
    ) = fakePending("Locked.pdf", 1, "Encrypt PDF")

    override suspend fun decrypt(
        sourceUri: Uri,
        currentPassword: PdfPassword,
        onProgress: ProgressSink,
    ) = fakePending("Unlocked.pdf", 1, "Unlock PDF")

    override suspend fun stripMetadata(
        sourceUri: Uri,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ) = fakePending("Cleaned.pdf", 1, "Remove Metadata")

    override suspend fun applyWatermark(
        sourceUri: Uri,
        config: WatermarkConfig,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ) = fakePending("Watermarked.pdf", 1, "Watermark PDF")
}
