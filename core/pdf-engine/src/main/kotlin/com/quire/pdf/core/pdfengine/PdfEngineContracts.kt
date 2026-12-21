package com.quire.pdf.core.pdfengine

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
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOutlineItem
import com.quire.pdf.core.model.PdfPageInfo
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PdfSearchMatch
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.TextToPdfRequest
import com.quire.pdf.core.model.WatermarkConfig
import java.io.Closeable

typealias ProgressSink = (PdfOperationProgress) -> Unit

data class RenderTarget(
    val targetWidthPx: Int,
    val maxPixels: Int = 4_096 * 4_096,
)

/** Per-document read session owning PdfRenderer + serialized page gate. */
interface PdfReadSession : Closeable {
    val info: PdfDocumentInfo
    suspend fun getPageInfo(pageIndex: Int): QuireResult<PdfPageInfo>
    suspend fun renderPage(pageIndex: Int, target: RenderTarget): QuireResult<Bitmap>
    suspend fun search(query: String, onProgress: ProgressSink = {}): QuireResult<List<PdfSearchMatch>>
    suspend fun extractOutline(): QuireResult<List<PdfOutlineItem>>
    suspend fun extractPageText(pageIndex: Int): QuireResult<String> =
        QuireResult.Failure(com.quire.pdf.core.model.PdfError.UnsupportedFeature("Text extraction"))
}

interface PdfReadEngine {
    suspend fun openSession(
        source: ResolvedPdfSource,
        password: PdfPassword? = null,
    ): QuireResult<PdfReadSession>

    suspend fun renderCoverThumbnail(
        source: ResolvedPdfSource,
        targetWidthPx: Int = 280,
    ): QuireResult<Bitmap>
}

interface PageRangeParser {
    fun parse(expression: String, totalPages: Int): QuireResult<List<Int>>
    fun parseIntoGroups(expression: String, totalPages: Int): QuireResult<List<List<Int>>>
    fun splitEveryN(totalPages: Int, chunkSize: Int): QuireResult<List<List<Int>>>
}

/** Isolated mutation adapter; always outputs validated PendingPdfOutput (never modifies source). */
interface PdfMutationEngine {
    suspend fun createFromImages(
        request: ImagesToPdfRequest,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>

    suspend fun createFromText(
        request: TextToPdfRequest,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>

    suspend fun applyAnnotations(
        sourceUri: Uri,
        commands: List<PdfAnnotationCommand>,
        password: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>

    suspend fun organizePages(
        sourceUri: Uri,
        pageSpecs: List<PageTransformSpec>,
        password: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>

    suspend fun merge(
        sourceUris: List<Uri>,
        passwordsByIndex: Map<Int, PdfPassword> = emptyMap(),
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>

    suspend fun split(
        sourceUri: Uri,
        pageGroups: List<List<Int>>,
        baseFileName: String,
        password: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<List<PendingPdfOutput>>

    suspend fun compress(
        sourceUri: Uri,
        preset: CompressionPreset,
        password: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<CompressionOutcome>

    suspend fun encrypt(
        sourceUri: Uri,
        config: EncryptionConfig,
        existingPassword: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>

    suspend fun decrypt(
        sourceUri: Uri,
        currentPassword: PdfPassword,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>

    suspend fun stripMetadata(
        sourceUri: Uri,
        password: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>

    suspend fun applyWatermark(
        sourceUri: Uri,
        config: WatermarkConfig,
        password: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>
}
