package com.quire.pdf.core.pdfengine.mutation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.StyleSpan
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.CompressionOutcome
import com.quire.pdf.core.model.CompressionPreset
import com.quire.pdf.core.model.EncryptionConfig
import com.quire.pdf.core.model.ImageToPdfItem
import com.quire.pdf.core.model.ImagesToPdfRequest
import com.quire.pdf.core.model.PageTransformSpec
import com.quire.pdf.core.model.PdfAnnotationCommand
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPageSize
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.RotationDegrees
import com.quire.pdf.core.model.TextToPdfRequest
import com.quire.pdf.core.model.WatermarkConfig
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.ProgressSink
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import android.graphics.Matrix as AndroidMatrix

/**
 * Isolated, offline, disk-backed PDF mutation engine combining:
 * - `PDFBox-Android` (lazy-initialized, temp-file-only scratch) for images-to-PDF,
 *   annotation/signature flattening, page organization, merge, split, image-only
 *   compression, AES-256 encryption/decryption, metadata stripping, and watermarks.
 * - Native Android `PdfDocument` + `StaticLayout` for crisp vector text-to-PDF
 *   with full Unicode and Indic script shaping.
 *
 * Guarantees:
 * - Source PDFs are NEVER modified; every output is written to a `.part` file,
 *   structurally validated by [PdfOutputValidator], and atomically promoted via
 *   [StagingAndPendingStore.promoteValidatedPart].
 * - Partial `.part` files are always deleted on failure or cancellation.
 * - [CancellationException] is always rethrown.
 */
class HybridPdfMutationEngine(
    private val appContext: Context,
    private val sourceResolver: PdfSourceResolver,
    private val stagingStore: StagingAndPendingStore,
    private val dispatchers: QuireDispatchers,
    private val validator: PdfOutputValidator = PdfOutputValidator(stagingStore::scratchDir),
) : PdfMutationEngine {

    // -------------------------------------------------------------------------
    // 1. Images -> PDF
    // -------------------------------------------------------------------------

    override suspend fun createFromImages(
        request: ImagesToPdfRequest,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> = withContext(dispatchers.io) {
        if (request.items.isEmpty()) {
            return@withContext QuireResult.Failure(
                PdfError.InvalidPageRange("No images selected", 0),
            )
        }
        val total = request.items.size.toLong()
        val quality = request.jpegQuality.coerceIn(10, 100) / 100f
        val marginPt = request.margin.marginPt

        withPartFile("images") { partFile ->
            try {
                onProgress(PdfOperationProgress(PdfOperationStage.PREPARING, 0L, total))
                PdfBoxInitializer.ensureInitialized(appContext)

                val warnings = mutableListOf<String>()
                var addedPages = 0
                val scratch = PdfBoxInitializer.createScratchMemorySetting(stagingStore.scratchDir())

                PDDocument(scratch).use { document ->
                    for ((index, item) in request.items.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        onProgress(
                            PdfOperationProgress(
                                stage = PdfOperationStage.PROCESSING_PAGES,
                                completed = index.toLong(),
                                total = total,
                                itemLabel = "Image ${index + 1} of $total",
                            ),
                        )

                        val preparedBitmap = decodeAndPrepareImage(item)
                            ?: return@withPartFile QuireResult.Failure(
                                PdfError.CorruptedDocument("Unable to decode image ${index + 1}."),
                            )

                        try {
                            val pageRect = computeImagePageRect(
                                bitmapWidth = preparedBitmap.width,
                                bitmapHeight = preparedBitmap.height,
                                pageSize = request.pageSize,
                                marginPt = marginPt,
                            )
                            val page = PDPage(pageRect)
                            document.addPage(page)

                            val pdImage = JPEGFactory.createFromImage(document, preparedBitmap, quality)
                            val availW = (pageRect.width - 2f * marginPt).coerceAtLeast(1f)
                            val availH = (pageRect.height - 2f * marginPt).coerceAtLeast(1f)
                            val scale = min(availW / preparedBitmap.width, availH / preparedBitmap.height)
                            val drawW = preparedBitmap.width * scale
                            val drawH = preparedBitmap.height * scale
                            val drawX = marginPt + (availW - drawW) / 2f
                            val drawY = marginPt + (availH - drawH) / 2f

                            PDPageContentStream(document, page).use { cs ->
                                cs.drawImage(pdImage, drawX, drawY, drawW, drawH)
                            }
                            addedPages++
                        } finally {
                            if (!preparedBitmap.isRecycled) {
                                preparedBitmap.recycle()
                            }
                        }
                    }

                    currentCoroutineContext().ensureActive()
                    onProgress(PdfOperationProgress(PdfOperationStage.WRITING_OUTPUT, total, total))
                    document.save(partFile)
                }

                validateAndPromote(
                    partFile = partFile,
                    expectedMinPages = addedPages.coerceAtLeast(1),
                    suggestedFileName = ensurePdfExtension(request.suggestedFileName, "Quire_Images.pdf"),
                    operationLabel = "Images to PDF",
                    warnings = warnings,
                    onProgress = onProgress,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                QuireResult.Failure(mapException(t, displayName = null, hadPassword = false))
            }
        }
    }

    // -------------------------------------------------------------------------
    // 2. Text / Notes -> PDF (Native Android PdfDocument + StaticLayout)
    // -------------------------------------------------------------------------

    override suspend fun createFromText(
        request: TextToPdfRequest,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> = withContext(dispatchers.io) {
        val blocks = TextDocumentParser.parse(request.title, request.bodyText)
        if (blocks.isEmpty()) {
            return@withContext QuireResult.Failure(
                PdfError.Unknown("Document text cannot be empty."),
            )
        }

        withPartFile("text") { partFile ->
            try {
                onProgress(PdfOperationProgress(PdfOperationStage.PREPARING))
                PdfBoxInitializer.ensureInitialized(appContext)

                val effectivePageSize = when (request.pageSize) {
                    PdfPageSize.FIT_TO_IMAGE -> PdfPageSize.A4
                    else -> request.pageSize
                }
                val pageWidth = effectivePageSize.widthPt.roundToInt()
                val pageHeight = effectivePageSize.heightPt.roundToInt()
                val margin = request.margin.marginPt.coerceAtLeast(18f)
                val contentWidth = (pageWidth - 2f * margin).roundToInt().coerceAtLeast(100)
                val contentBottom = pageHeight - margin

                val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(20, 20, 24)
                    textSize = 20f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
                val h1Paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(28, 28, 34)
                    textSize = 16f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
                val h2Paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(42, 42, 50)
                    textSize = 14f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
                val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(32, 32, 36)
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT
                }
                val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(190, 190, 198)
                    strokeWidth = 0.75f
                }

                val pdfDocument = PdfDocument()
                var pageNumber = 0
                try {
                    var currentPage: PdfDocument.Page? = null
                    var cursorY = margin
                    var drewOnCurrentPage = false

                    fun startNewPage() {
                        currentPage?.let { pdfDocument.finishPage(it) }
                        pageNumber++
                        val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
                        currentPage = pdfDocument.startPage(info)
                        cursorY = margin
                        drewOnCurrentPage = false
                    }

                    fun ensureSpace(neededHeight: Float) {
                        if (currentPage == null) {
                            startNewPage()
                        } else if (drewOnCurrentPage && cursorY + neededHeight > contentBottom) {
                            startNewPage()
                        }
                    }

                    fun drawPaginatedLayout(
                        layout: StaticLayout,
                        drawX: Float,
                        extraAfterPt: Float,
                        leadingPrefix: String? = null,
                        prefixPaint: TextPaint = bodyPaint,
                        prefixX: Float = margin,
                    ) {
                        val lineCount = layout.lineCount
                        var lineIndex = 0
                        var prefixDrawn = false

                        while (lineIndex < lineCount) {
                            val firstLineHeight =
                                (layout.getLineBottom(lineIndex) - layout.getLineTop(lineIndex)).toFloat()
                            ensureSpace(firstLineHeight)

                            val batchStartLine = lineIndex
                            val batchStartTop = layout.getLineTop(batchStartLine)
                            var batchEndLine = batchStartLine

                            while (batchEndLine + 1 < lineCount) {
                                val nextBottom = layout.getLineBottom(batchEndLine + 1)
                                if (cursorY + (nextBottom - batchStartTop) <= contentBottom) {
                                    batchEndLine++
                                } else {
                                    break
                                }
                            }

                            val batchEndBottom = layout.getLineBottom(batchEndLine)
                            val batchHeight = (batchEndBottom - batchStartTop).toFloat()
                            val canvas = requireNotNull(currentPage).canvas

                            if (!prefixDrawn && leadingPrefix != null) {
                                val baseline = cursorY + (layout.getLineBaseline(batchStartLine) - batchStartTop)
                                canvas.drawText(leadingPrefix, prefixX, baseline, prefixPaint)
                                prefixDrawn = true
                            }

                            canvas.save()
                            canvas.clipRect(
                                drawX,
                                cursorY,
                                drawX + layout.width.toFloat(),
                                cursorY + batchHeight,
                            )
                            canvas.translate(drawX, cursorY - batchStartTop.toFloat())
                            layout.draw(canvas)
                            canvas.restore()

                            cursorY += batchHeight
                            drewOnCurrentPage = true
                            lineIndex = batchEndLine + 1

                            if (lineIndex < lineCount) {
                                startNewPage()
                            }
                        }

                        cursorY += extraAfterPt
                    }

                    startNewPage()
                    val totalBlocks = blocks.size.toLong()
                    val listIndentPt = 18f

                    for ((index, block) in blocks.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        onProgress(
                            PdfOperationProgress(
                                stage = PdfOperationStage.PROCESSING_PAGES,
                                completed = index.toLong(),
                                total = totalBlocks,
                            ),
                        )

                        when (block) {
                            is TextBlock.Title -> {
                                val layout = buildStaticLayout(block.text, titlePaint, contentWidth)
                                drawPaginatedLayout(layout, margin, extraAfterPt = 10f)
                                val canvas = requireNotNull(currentPage).canvas
                                if (cursorY + 4f <= contentBottom) {
                                    canvas.drawLine(margin, cursorY - 4f, pageWidth - margin, cursorY - 4f, dividerPaint)
                                    cursorY += 8f
                                }
                            }
                            is TextBlock.Heading1 -> {
                                if (drewOnCurrentPage) cursorY += 6f
                                val layout = buildStaticLayout(block.text, h1Paint, contentWidth)
                                drawPaginatedLayout(layout, margin, extraAfterPt = 5f)
                            }
                            is TextBlock.Heading2 -> {
                                if (drewOnCurrentPage) cursorY += 4f
                                val layout = buildStaticLayout(block.text, h2Paint, contentWidth)
                                drawPaginatedLayout(layout, margin, extraAfterPt = 4f)
                            }
                            is TextBlock.Divider -> {
                                ensureSpace(16f)
                                val lineY = cursorY + 8f
                                requireNotNull(currentPage).canvas.drawLine(
                                    margin,
                                    lineY,
                                    pageWidth - margin,
                                    lineY,
                                    dividerPaint,
                                )
                                cursorY += 16f
                                drewOnCurrentPage = true
                            }
                            is TextBlock.BulletItem -> {
                                val text = buildSpannable(block.runs)
                                val availWidth = (contentWidth - listIndentPt.roundToInt()).coerceAtLeast(60)
                                val layout = buildStaticLayout(text, bodyPaint, availWidth)
                                drawPaginatedLayout(
                                    layout = layout,
                                    drawX = margin + listIndentPt,
                                    extraAfterPt = 3f,
                                    leadingPrefix = "•",
                                    prefixPaint = bodyPaint,
                                    prefixX = margin + 4f,
                                )
                            }
                            is TextBlock.NumberedItem -> {
                                val text = buildSpannable(block.runs)
                                val labelWidth = bodyPaint.measureText(block.numberLabel + " ")
                                val indent = max(listIndentPt, labelWidth + 4f)
                                val availWidth = (contentWidth - indent.roundToInt()).coerceAtLeast(60)
                                val layout = buildStaticLayout(text, bodyPaint, availWidth)
                                drawPaginatedLayout(
                                    layout = layout,
                                    drawX = margin + indent,
                                    extraAfterPt = 3f,
                                    leadingPrefix = block.numberLabel,
                                    prefixPaint = bodyPaint,
                                    prefixX = margin,
                                )
                            }
                            is TextBlock.Paragraph -> {
                                val text = buildSpannable(block.runs)
                                val layout = buildStaticLayout(text, bodyPaint, contentWidth)
                                drawPaginatedLayout(layout, margin, extraAfterPt = 4f)
                            }
                            is TextBlock.Spacer -> {
                                if (drewOnCurrentPage) {
                                    cursorY = min(cursorY + 8f, contentBottom)
                                }
                            }
                        }
                    }

                    currentPage?.let { pdfDocument.finishPage(it) }
                    currentCoroutineContext().ensureActive()
                    onProgress(PdfOperationProgress(PdfOperationStage.WRITING_OUTPUT))
                    FileOutputStream(partFile).use { out ->
                        pdfDocument.writeTo(out)
                        out.flush()
                    }
                } finally {
                    pdfDocument.close()
                }

                validateAndPromote(
                    partFile = partFile,
                    expectedMinPages = pageNumber.coerceAtLeast(1),
                    suggestedFileName = ensurePdfExtension(request.suggestedFileName, "Quire_Note.pdf"),
                    operationLabel = "Text to PDF",
                    onProgress = onProgress,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                QuireResult.Failure(mapException(t, displayName = null, hadPassword = false))
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3. Apply Annotations (Ink strokes, Highlighter, TextBox, SignatureStamp)
    // -------------------------------------------------------------------------

    override suspend fun applyAnnotations(
        sourceUri: Uri,
        commands: List<PdfAnnotationCommand>,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> = withContext(dispatchers.io) {
        if (commands.isEmpty()) {
            return@withContext QuireResult.Failure(
                PdfError.Unknown("No annotations to save."),
            )
        }

        val resolvedResult = resolveSource(sourceUri, onProgress)
        if (resolvedResult is QuireResult.Failure) return@withContext resolvedResult
        val resolved = (resolvedResult as QuireResult.Success).data

        withPartFile("annotated") { partFile ->
            resolved.use { source ->
                try {
                    PdfBoxInitializer.ensureInitialized(appContext)
                    val warnings = mutableListOf<String>()
                    val pageCount: Int

                    openDocument(source, password).use { doc ->
                        pageCount = doc.numberOfPages
                        val invalidCmd = commands.firstOrNull { it.pageIndex !in 0 until pageCount }
                        if (invalidCmd != null) {
                            return@withPartFile QuireResult.Failure(
                                PdfError.InvalidPageRange("page ${invalidCmd.pageIndex + 1}", pageCount),
                            )
                        }

                        if (doc.isEncrypted) {
                            doc.isAllSecurityToBeRemoved = true
                            warnings += ENCRYPTION_REMOVED_WARNING
                        }

                        val groupedByPage = commands.groupBy { it.pageIndex }
                        val signatureCache = HashMap<String, PDImageXObject>()
                        val totalPagesToProcess = groupedByPage.size.toLong()
                        var processedCount = 0L
                        var hadNonWinAnsiWarning = false

                        for ((pageIndex, pageCommands) in groupedByPage) {
                            currentCoroutineContext().ensureActive()
                            onProgress(
                                PdfOperationProgress(
                                    stage = PdfOperationStage.PROCESSING_PAGES,
                                    completed = processedCount,
                                    total = totalPagesToProcess,
                                    itemLabel = "Page ${pageIndex + 1}",
                                ),
                            )

                            val page = doc.getPage(pageIndex)
                            val cropBox = PageCoordinateMapper.effectiveCropBox(page)
                            val rotation = page.rotation
                            val visualW = PageCoordinateMapper.visualWidth(cropBox, rotation)
                            val visualH = PageCoordinateMapper.visualHeight(cropBox, rotation)
                            val visualToPdf = PageCoordinateMapper.visualToPdfMatrix(cropBox, rotation)

                            PDPageContentStream(
                                doc,
                                page,
                                PDPageContentStream.AppendMode.APPEND,
                                true,
                                true,
                            ).use { cs ->
                                for (cmd in pageCommands) {
                                    currentCoroutineContext().ensureActive()
                                    when (cmd) {
                                        is PdfAnnotationCommand.InkStroke -> {
                                            drawInkStroke(cs, cmd, cropBox, rotation, visualW)
                                        }
                                        is PdfAnnotationCommand.TextBox -> {
                                            val substituted = drawTextBox(
                                                cs = cs,
                                                cmd = cmd,
                                                visualToPdf = visualToPdf,
                                                visualW = visualW,
                                                visualH = visualH,
                                            )
                                            if (substituted) hadNonWinAnsiWarning = true
                                        }
                                        is PdfAnnotationCommand.SignatureStamp -> {
                                            val sigImage = signatureCache.getOrPut(cmd.signatureAssetKey) {
                                                loadSignatureImage(doc, cmd.signatureAssetKey)
                                                    ?: return@withPartFile QuireResult.Failure(
                                                        PdfError.FileNotFound("Signature asset"),
                                                    )
                                            }
                                            drawSignatureStamp(
                                                cs = cs,
                                                cmd = cmd,
                                                sigImage = sigImage,
                                                visualToPdf = visualToPdf,
                                                visualW = visualW,
                                                visualH = visualH,
                                            )
                                        }
                                    }
                                }
                            }
                            processedCount++
                        }

                        if (hadNonWinAnsiWarning) {
                            warnings += NON_WINANSI_WARNING
                        }

                        currentCoroutineContext().ensureActive()
                        onProgress(PdfOperationProgress(PdfOperationStage.WRITING_OUTPUT))
                        doc.save(partFile)
                    }

                    validateAndPromote(
                        partFile = partFile,
                        expectedMinPages = pageCount.coerceAtLeast(1),
                        suggestedFileName = deriveOutputFileName(source.displayName, "annotated"),
                        operationLabel = "Annotated PDF",
                        warnings = warnings,
                        onProgress = onProgress,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    QuireResult.Failure(
                        mapException(t, source.displayName, password != null && !password.isEmpty()),
                    )
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 4. Organize Pages (Reorder, Rotate, Delete, Extract — Zero Rasterization)
    // -------------------------------------------------------------------------

    override suspend fun organizePages(
        sourceUri: Uri,
        pageSpecs: List<PageTransformSpec>,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> = withContext(dispatchers.io) {
        if (pageSpecs.isEmpty()) {
            return@withContext QuireResult.Failure(
                PdfError.InvalidPageRange("No pages selected", 0),
            )
        }

        val resolvedResult = resolveSource(sourceUri, onProgress)
        if (resolvedResult is QuireResult.Failure) return@withContext resolvedResult
        val resolved = (resolvedResult as QuireResult.Success).data

        withPartFile("organized") { partFile ->
            resolved.use { source ->
                try {
                    PdfBoxInitializer.ensureInitialized(appContext)
                    val warnings = mutableListOf<String>()

                    openDocument(source, password).use { srcDoc ->
                        val srcCount = srcDoc.numberOfPages
                        val outOfRange = pageSpecs.firstOrNull { it.sourcePageIndex !in 0 until srcCount }
                        if (outOfRange != null) {
                            return@withPartFile QuireResult.Failure(
                                PdfError.InvalidPageRange("page ${outOfRange.sourcePageIndex + 1}", srcCount),
                            )
                        }

                        collectStructuralWarnings(srcDoc, warnings)
                        val scratch = PdfBoxInitializer.createScratchMemorySetting(stagingStore.scratchDir())
                        val total = pageSpecs.size.toLong()

                        PDDocument(scratch).use { destDoc ->
                            copyBasicInfo(srcDoc, destDoc)
                            for ((index, spec) in pageSpecs.withIndex()) {
                                currentCoroutineContext().ensureActive()
                                onProgress(
                                    PdfOperationProgress(
                                        stage = PdfOperationStage.PROCESSING_PAGES,
                                        completed = index.toLong(),
                                        total = total,
                                    ),
                                )
                                val srcPage = srcDoc.getPage(spec.sourcePageIndex)
                                val importedPage = destDoc.importPage(srcPage)
                                val combinedRotation =
                                    ((srcPage.rotation + spec.additionalRotation.degrees) % 360 + 360) % 360
                                importedPage.rotation = combinedRotation
                            }

                            currentCoroutineContext().ensureActive()
                            onProgress(PdfOperationProgress(PdfOperationStage.WRITING_OUTPUT, total, total))
                            destDoc.save(partFile)
                        }
                    }

                    validateAndPromote(
                        partFile = partFile,
                        expectedMinPages = pageSpecs.size,
                        suggestedFileName = deriveOutputFileName(source.displayName, "organized"),
                        operationLabel = "Organize Pages",
                        warnings = warnings,
                        onProgress = onProgress,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    QuireResult.Failure(
                        mapException(t, source.displayName, password != null && !password.isEmpty()),
                    )
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 5. Merge PDFs (Disk-backed PDFMergerUtility + per-input passwords)
    // -------------------------------------------------------------------------

    override suspend fun merge(
        sourceUris: List<Uri>,
        passwordsByIndex: Map<Int, PdfPassword>,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> = withContext(dispatchers.io) {
        try {
            if (sourceUris.size < 2) {
                return@withContext QuireResult.Failure(
                    PdfError.InvalidPageRange("Select at least 2 PDFs to merge", sourceUris.size),
                )
            }

            withPartFile("merged") { partFile ->
                val openSources = ArrayList<ResolvedPdfSource>()
                val openDocs = ArrayList<PDDocument>()
                val warnings = mutableListOf<String>()
                var currentDisplayName: String? = null
                var currentHadPassword = false
                var totalMergedPages = 0

                try {
                    PdfBoxInitializer.ensureInitialized(appContext)
                    val totalInputs = sourceUris.size.toLong()
                    val scratch = PdfBoxInitializer.createScratchMemorySetting(stagingStore.scratchDir())
                    val merger = PDFMergerUtility().apply {
                        isIgnoreAcroFormErrors = true
                    }

                    PDDocument(scratch).use { destDoc ->
                        for ((index, uri) in sourceUris.withIndex()) {
                            currentCoroutineContext().ensureActive()
                            onProgress(
                                PdfOperationProgress(
                                    stage = PdfOperationStage.PROCESSING_PAGES,
                                    completed = index.toLong(),
                                    total = totalInputs,
                                    itemLabel = "Document ${index + 1} of $totalInputs",
                                ),
                            )

                            val resolvedResult = resolveSource(uri, onProgress)
                            if (resolvedResult is QuireResult.Failure) {
                                return@withPartFile resolvedResult
                            }
                            val resolved = (resolvedResult as QuireResult.Success).data
                            openSources.add(resolved)
                            currentDisplayName = resolved.displayName

                            val pwd = passwordsByIndex[index]
                            currentHadPassword = pwd != null && !pwd.isEmpty()

                            val srcDoc = openDocument(resolved, pwd)
                            openDocs.add(srcDoc)
                            if (srcDoc.isEncrypted) {
                                srcDoc.isAllSecurityToBeRemoved = true
                            }
                            collectStructuralWarnings(srcDoc, warnings)
                            totalMergedPages += srcDoc.numberOfPages
                            merger.appendDocument(destDoc, srcDoc)
                        }

                        currentCoroutineContext().ensureActive()
                        onProgress(PdfOperationProgress(PdfOperationStage.WRITING_OUTPUT, totalInputs, totalInputs))
                        destDoc.save(partFile)
                    }

                    val firstName = openSources.firstOrNull()?.displayName ?: "Quire.pdf"
                    validateAndPromote(
                        partFile = partFile,
                        expectedMinPages = totalMergedPages.coerceAtLeast(1),
                        suggestedFileName = deriveOutputFileName(firstName, "merged"),
                        operationLabel = "Merge PDFs",
                        warnings = warnings.distinct(),
                        onProgress = onProgress,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    QuireResult.Failure(mapException(t, currentDisplayName, currentHadPassword))
                } finally {
                    openDocs.forEach { runCatching { it.close() } }
                    openSources.forEach { runCatching { it.close() } }
                }
            }
        } finally {
            passwordsByIndex.values.forEach { it.clear() }
        }
    }

    // -------------------------------------------------------------------------
    // 6. Split PDF
    // -------------------------------------------------------------------------

    override suspend fun split(
        sourceUri: Uri,
        pageGroups: List<List<Int>>,
        baseFileName: String,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<List<PendingPdfOutput>> = withContext(dispatchers.io) {
        if (pageGroups.isEmpty() || pageGroups.any { it.isEmpty() }) {
            return@withContext QuireResult.Failure(
                PdfError.InvalidPageRange("Empty split group", 0),
            )
        }

        val resolvedResult = resolveSource(sourceUri, onProgress)
        if (resolvedResult is QuireResult.Failure) return@withContext resolvedResult
        val resolved = (resolvedResult as QuireResult.Success).data

        val promoted = mutableListOf<PendingPdfOutput>()
        val cleanBase = stripPdfExtension(baseFileName.ifBlank { resolved.displayName })

        resolved.use { source ->
            try {
                PdfBoxInitializer.ensureInitialized(appContext)
                val warnings = mutableListOf<String>()

                openDocument(source, password).use { srcDoc ->
                    val srcCount = srcDoc.numberOfPages
                    for (group in pageGroups) {
                        val bad = group.firstOrNull { it !in 0 until srcCount }
                        if (bad != null) {
                            return@withContext QuireResult.Failure(
                                PdfError.InvalidPageRange("page ${bad + 1}", srcCount),
                            )
                        }
                    }

                    collectStructuralWarnings(srcDoc, warnings)
                    val totalGroups = pageGroups.size.toLong()

                    for ((groupIndex, group) in pageGroups.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        onProgress(
                            PdfOperationProgress(
                                stage = PdfOperationStage.PROCESSING_PAGES,
                                completed = groupIndex.toLong(),
                                total = totalGroups,
                                itemLabel = "Part ${groupIndex + 1} of $totalGroups",
                            ),
                        )

                        val partResult = withPartFile("split_${groupIndex + 1}") { partFile ->
                            val scratch =
                                PdfBoxInitializer.createScratchMemorySetting(stagingStore.scratchDir())
                            PDDocument(scratch).use { destDoc ->
                                copyBasicInfo(srcDoc, destDoc)
                                for (pageIndex in group) {
                                    currentCoroutineContext().ensureActive()
                                    destDoc.importPage(srcDoc.getPage(pageIndex))
                                }
                                destDoc.save(partFile)
                            }
                            validateAndPromote(
                                partFile = partFile,
                                expectedMinPages = group.size,
                                suggestedFileName = "${cleanBase}_part${groupIndex + 1}.pdf",
                                operationLabel = "Split PDF (Part ${groupIndex + 1})",
                                warnings = warnings,
                                onProgress = onProgress,
                            )
                        }

                        when (partResult) {
                            is QuireResult.Success -> promoted.add(partResult.data)
                            is QuireResult.Failure -> {
                                discardAllPending(promoted)
                                return@withContext partResult
                            }
                        }
                    }
                }

                QuireResult.Success(promoted, warnings = warnings)
            } catch (ce: CancellationException) {
                discardAllPending(promoted)
                throw ce
            } catch (t: Throwable) {
                discardAllPending(promoted)
                QuireResult.Failure(
                    mapException(t, source.displayName, password != null && !password.isEmpty()),
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // 7. Compress PDF (Image-Only Downsampling & Re-Encoding; Non-Growth Guard)
    // -------------------------------------------------------------------------

    override suspend fun compress(
        sourceUri: Uri,
        preset: CompressionPreset,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<CompressionOutcome> = withContext(dispatchers.io) {
        val resolvedResult = resolveSource(sourceUri, onProgress)
        if (resolvedResult is QuireResult.Failure) return@withContext resolvedResult
        val resolved = (resolvedResult as QuireResult.Success).data

        withPartFile("compressed") { partFile ->
            resolved.use { source ->
                try {
                    PdfBoxInitializer.ensureInitialized(appContext)
                    val warnings = mutableListOf<String>()
                    val originalBytes = resolveOriginalSizeBytes(source)
                    val pageCount: Int

                    openDocument(source, password).use { doc ->
                        pageCount = doc.numberOfPages
                        if (doc.isEncrypted) {
                            doc.isAllSecurityToBeRemoved = true
                            warnings += ENCRYPTION_REMOVED_WARNING
                        }

                        val replacedCache = IdentityHashMap<COSStream, PDImageXObject>()
                        val visitedResources = Collections.newSetFromMap(IdentityHashMap<PDResources, Boolean>())
                        val totalPages = pageCount.toLong()

                        for (pageIndex in 0 until pageCount) {
                            currentCoroutineContext().ensureActive()
                            onProgress(
                                PdfOperationProgress(
                                    stage = PdfOperationStage.PROCESSING_PAGES,
                                    completed = pageIndex.toLong(),
                                    total = totalPages,
                                    itemLabel = "Page ${pageIndex + 1} of $pageCount",
                                ),
                            )
                            val page = doc.getPage(pageIndex)
                            val resources = page.resources ?: continue
                            val box = PageCoordinateMapper.effectiveCropBox(page)
                            val maxW = ((box.width / 72f) * preset.targetDpi).roundToInt().coerceAtLeast(256)
                            val maxH = ((box.height / 72f) * preset.targetDpi).roundToInt().coerceAtLeast(256)

                            compressResourcesImages(
                                doc = doc,
                                resources = resources,
                                maxTargetW = maxW,
                                maxTargetH = maxH,
                                jpegQuality = preset.jpegQuality / 100f,
                                replacedCache = replacedCache,
                                visitedResources = visitedResources,
                            )
                        }

                        currentCoroutineContext().ensureActive()
                        onProgress(PdfOperationProgress(PdfOperationStage.WRITING_OUTPUT, totalPages, totalPages))
                        doc.save(partFile)
                    }

                    val outputBytes = partFile.length()
                    if (originalBytes > 0L && outputBytes >= originalBytes) {
                        partFile.delete()
                        warnings += "This PDF is already optimized; compression would not reduce its size."
                        return@withPartFile QuireResult.Success(
                            data = CompressionOutcome(
                                originalBytes = originalBytes,
                                pendingOutput = null,
                                wasReduced = false,
                            ),
                            warnings = warnings,
                        )
                    }

                    val promotedResult = validateAndPromote(
                        partFile = partFile,
                        expectedMinPages = pageCount.coerceAtLeast(1),
                        suggestedFileName = deriveOutputFileName(source.displayName, "compressed"),
                        operationLabel = "Compress PDF",
                        warnings = warnings,
                        onProgress = onProgress,
                    )

                    when (promotedResult) {
                        is QuireResult.Success -> QuireResult.Success(
                            data = CompressionOutcome(
                                originalBytes = if (originalBytes > 0L) originalBytes else promotedResult.data.byteSize,
                                pendingOutput = promotedResult.data,
                                wasReduced = true,
                            ),
                            warnings = warnings,
                        )
                        is QuireResult.Failure -> promotedResult
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    QuireResult.Failure(
                        mapException(t, source.displayName, password != null && !password.isEmpty()),
                    )
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 8. Encrypt PDF (AES-256)
    // -------------------------------------------------------------------------

    override suspend fun encrypt(
        sourceUri: Uri,
        config: EncryptionConfig,
        existingPassword: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> = withContext(dispatchers.io) {
        try {
            if (config.userPassword.isEmpty() && config.ownerPassword.isEmpty()) {
                return@withContext QuireResult.Failure(PdfError.InvalidPassword)
            }
            val userPwd = config.userPassword.asStringUnsafe()
            val ownerPwd = if (config.ownerPassword.isEmpty()) userPwd else config.ownerPassword.asStringUnsafe()

            val resolvedResult = resolveSource(sourceUri, onProgress)
            if (resolvedResult is QuireResult.Failure) return@withContext resolvedResult
            val resolved = (resolvedResult as QuireResult.Success).data

            withPartFile("encrypted") { partFile ->
                resolved.use { source ->
                    try {
                        onProgress(PdfOperationProgress(PdfOperationStage.PREPARING))
                        PdfBoxInitializer.ensureInitialized(appContext)
                        val pageCount: Int

                        openDocument(source, existingPassword).use { doc ->
                            currentCoroutineContext().ensureActive()
                            pageCount = doc.numberOfPages

                            val permissions = AccessPermission().apply {
                                setCanPrint(config.allowPrinting)
                                setCanPrintDegraded(config.allowPrinting)
                                setCanExtractContent(config.allowCopyingText)
                                setCanExtractForAccessibility(true)
                            }
                            val policy = StandardProtectionPolicy(ownerPwd, userPwd, permissions).apply {
                                encryptionKeyLength = 256
                                isPreferAES = true
                            }
                            doc.protect(policy)

                            currentCoroutineContext().ensureActive()
                            onProgress(PdfOperationProgress(PdfOperationStage.WRITING_OUTPUT))
                            doc.save(partFile)
                        }

                        validateAndPromote(
                            partFile = partFile,
                            expectedMinPages = pageCount.coerceAtLeast(1),
                            suggestedFileName = deriveOutputFileName(source.displayName, "protected"),
                            operationLabel = "Encrypt PDF (AES-256)",
                            openPassword = userPwd,
                            expectedEncrypted = true,
                            onProgress = onProgress,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        QuireResult.Failure(
                            mapException(
                                t,
                                source.displayName,
                                existingPassword != null && !existingPassword.isEmpty(),
                            ),
                        )
                    }
                }
            }
        } finally {
            config.userPassword.clear()
            config.ownerPassword.clear()
            existingPassword?.clear()
        }
    }

    // -------------------------------------------------------------------------
    // 9. Decrypt PDF
    // -------------------------------------------------------------------------

    override suspend fun decrypt(
        sourceUri: Uri,
        currentPassword: PdfPassword,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> = withContext(dispatchers.io) {
        try {
            val resolvedResult = resolveSource(sourceUri, onProgress)
            if (resolvedResult is QuireResult.Failure) return@withContext resolvedResult
            val resolved = (resolvedResult as QuireResult.Success).data

            withPartFile("unlocked") { partFile ->
                resolved.use { source ->
                    try {
                        onProgress(PdfOperationProgress(PdfOperationStage.PREPARING))
                        PdfBoxInitializer.ensureInitialized(appContext)
                        val warnings = mutableListOf<String>()
                        val pageCount: Int

                        openDocument(source, currentPassword).use { doc ->
                            currentCoroutineContext().ensureActive()
                            pageCount = doc.numberOfPages
                            if (!doc.isEncrypted) {
                                warnings += "This PDF was not password-protected."
                            }
                            doc.isAllSecurityToBeRemoved = true

                            currentCoroutineContext().ensureActive()
                            onProgress(PdfOperationProgress(PdfOperationStage.WRITING_OUTPUT))
                            doc.save(partFile)
                        }

                        validateAndPromote(
                            partFile = partFile,
                            expectedMinPages = pageCount.coerceAtLeast(1),
                            suggestedFileName = deriveOutputFileName(source.displayName, "unlocked"),
                            operationLabel = "Decrypt PDF",
                            warnings = warnings,
                            openPassword = null,
                            expectedEncrypted = false,
                            onProgress = onProgress,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        QuireResult.Failure(
                            mapException(t, source.displayName, !currentPassword.isEmpty()),
                        )
                    }
                }
            }
        } finally {
            currentPassword.clear()
        }
    }

    // -------------------------------------------------------------------------
    // 10. Strip Metadata
    // -------------------------------------------------------------------------

    override suspend fun stripMetadata(
        sourceUri: Uri,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> = withContext(dispatchers.io) {
        val resolvedResult = resolveSource(sourceUri, onProgress)
        if (resolvedResult is QuireResult.Failure) return@withContext resolvedResult
        val resolved = (resolvedResult as QuireResult.Success).data

        withPartFile("stripped") { partFile ->
            resolved.use { source ->
                try {
                    onProgress(PdfOperationProgress(PdfOperationStage.PREPARING))
                    PdfBoxInitializer.ensureInitialized(appContext)
                    val warnings = mutableListOf<String>()
                    val pageCount: Int

                    openDocument(source, password).use { doc ->
                        currentCoroutineContext().ensureActive()
                        pageCount = doc.numberOfPages

                        if (doc.isEncrypted) {
                            doc.isAllSecurityToBeRemoved = true
                            warnings += ENCRYPTION_REMOVED_WARNING
                        }

                        // Clear PDDocumentInformation dictionary & replace with blank info
                        doc.documentInformation?.cosObject?.clear()
                        doc.documentInformation = PDDocumentInformation()

                        // Strip document-level XMP metadata stream
                        doc.documentCatalog.metadata = null
                        doc.documentCatalog.cosObject.removeItem(COSName.METADATA)

                        // Strip per-page XMP metadata streams
                        for (i in 0 until pageCount) {
                            currentCoroutineContext().ensureActive()
                            val page = doc.getPage(i)
                            page.metadata = null
                            page.cosObject.removeItem(COSName.METADATA)
                        }

                        warnings += METADATA_STRIP_HONEST_WARNING

                        currentCoroutineContext().ensureActive()
                        onProgress(PdfOperationProgress(PdfOperationStage.WRITING_OUTPUT))
                        doc.save(partFile)
                    }

                    validateAndPromote(
                        partFile = partFile,
                        expectedMinPages = pageCount.coerceAtLeast(1),
                        suggestedFileName = deriveOutputFileName(source.displayName, "cleaned"),
                        operationLabel = "Strip Metadata",
                        warnings = warnings,
                        onProgress = onProgress,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    QuireResult.Failure(
                        mapException(t, source.displayName, password != null && !password.isEmpty()),
                    )
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 11. Apply Watermark (Vector Diagonal Transparent HELVETICA_BOLD)
    // -------------------------------------------------------------------------

    override suspend fun applyWatermark(
        sourceUri: Uri,
        config: WatermarkConfig,
        password: PdfPassword?,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> = withContext(dispatchers.io) {
        if (config.text.isBlank()) {
            return@withContext QuireResult.Failure(
                PdfError.Unknown("Watermark text cannot be empty."),
            )
        }

        val resolvedResult = resolveSource(sourceUri, onProgress)
        if (resolvedResult is QuireResult.Failure) return@withContext resolvedResult
        val resolved = (resolvedResult as QuireResult.Success).data

        withPartFile("watermarked") { partFile ->
            resolved.use { source ->
                try {
                    onProgress(PdfOperationProgress(PdfOperationStage.PREPARING))
                    PdfBoxInitializer.ensureInitialized(appContext)
                    val warnings = mutableListOf<String>()
                    val pageCount: Int

                    openDocument(source, password).use { doc ->
                        pageCount = doc.numberOfPages
                        val targetPages = config.pageIndices ?: (0 until pageCount).toSet()
                        val badPage = targetPages.firstOrNull { it !in 0 until pageCount }
                        if (badPage != null) {
                            return@withPartFile QuireResult.Failure(
                                PdfError.InvalidPageRange("page ${badPage + 1}", pageCount),
                            )
                        }

                        if (doc.isEncrypted) {
                            doc.isAllSecurityToBeRemoved = true
                            warnings += ENCRYPTION_REMOVED_WARNING
                        }

                        val font = PDType1Font.HELVETICA_BOLD
                        val (safeText, wasSubstituted) = sanitizeForType1Font(config.text.trim(), font)
                        if (wasSubstituted) {
                            warnings += NON_WINANSI_WARNING
                        }

                        val fontSize = config.fontSizePt.coerceIn(8f, 200f)
                        val opacity = config.opacity.coerceIn(0.05f, 1f)
                        val r = Color.red(config.argbColor)
                        val g = Color.green(config.argbColor)
                        val b = Color.blue(config.argbColor)
                        val textWidth = font.getStringWidth(safeText) / 1000f * fontSize
                        val capHeight = (font.fontDescriptor?.capHeight ?: 700f) / 1000f * fontSize
                        val angleRad = Math.toRadians(config.angleDegrees.toDouble())
                        val sortedPages = targetPages.sorted()
                        val total = sortedPages.size.toLong()

                        for ((idx, pageIndex) in sortedPages.withIndex()) {
                            currentCoroutineContext().ensureActive()
                            onProgress(
                                PdfOperationProgress(
                                    stage = PdfOperationStage.PROCESSING_PAGES,
                                    completed = idx.toLong(),
                                    total = total,
                                    itemLabel = "Page ${pageIndex + 1}",
                                ),
                            )

                            val page = doc.getPage(pageIndex)
                            val cropBox = PageCoordinateMapper.effectiveCropBox(page)
                            val rotation = page.rotation
                            val visualW = PageCoordinateMapper.visualWidth(cropBox, rotation)
                            val visualH = PageCoordinateMapper.visualHeight(cropBox, rotation)
                            val visualToPdf = PageCoordinateMapper.visualToPdfMatrix(cropBox, rotation)

                            PDPageContentStream(
                                doc,
                                page,
                                PDPageContentStream.AppendMode.APPEND,
                                true,
                                true,
                            ).use { cs ->
                                cs.saveGraphicsState()
                                cs.transform(visualToPdf)

                                val gState = PDExtendedGraphicsState().apply {
                                    nonStrokingAlphaConstant = opacity
                                    strokingAlphaConstant = opacity
                                }
                                cs.setGraphicsStateParameters(gState)
                                cs.setNonStrokingColor(r / 255f, g / 255f, b / 255f)

                                cs.transform(Matrix.getTranslateInstance(visualW / 2f, visualH / 2f))
                                cs.transform(Matrix.getRotateInstance(angleRad, 0f, 0f))

                                cs.beginText()
                                cs.setFont(font, fontSize)
                                cs.newLineAtOffset(-textWidth / 2f, -capHeight / 2f)
                                cs.showText(safeText)
                                cs.endText()

                                cs.restoreGraphicsState()
                            }
                        }

                        currentCoroutineContext().ensureActive()
                        onProgress(PdfOperationProgress(PdfOperationStage.WRITING_OUTPUT, total, total))
                        doc.save(partFile)
                    }

                    validateAndPromote(
                        partFile = partFile,
                        expectedMinPages = pageCount.coerceAtLeast(1),
                        suggestedFileName = deriveOutputFileName(source.displayName, "watermarked"),
                        operationLabel = "Watermark PDF",
                        warnings = warnings,
                        onProgress = onProgress,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    QuireResult.Failure(
                        mapException(t, source.displayName, password != null && !password.isEmpty()),
                    )
                }
            }
        }
    }

    // =========================================================================
    // Private Helpers
    // =========================================================================

    private suspend fun <T> withPartFile(
        prefix: String,
        block: suspend (File) -> QuireResult<T>,
    ): QuireResult<T> {
        val partFile = stagingStore.allocatePartFile(prefix)
        try {
            return block(partFile)
        } catch (ce: CancellationException) {
            runCatching { if (partFile.exists()) partFile.delete() }
            throw ce
        } finally {
            // If promotion succeeded, partFile was renamed away and no longer exists.
            runCatching { if (partFile.exists()) partFile.delete() }
        }
    }

    private suspend fun resolveSource(
        uri: Uri,
        onProgress: ProgressSink,
    ): QuireResult<ResolvedPdfSource> {
        currentCoroutineContext().ensureActive()
        return sourceResolver.resolveSeekable(uri, onProgress)
    }

    private fun openDocument(
        source: ResolvedPdfSource,
        password: PdfPassword?,
    ): PDDocument {
        val scratch = PdfBoxInitializer.createScratchMemorySetting(stagingStore.scratchDir())
        val pwdString = password?.asStringUnsafe() ?: ""
        return source.openSeekableDescriptor().use { pfd ->
            FileInputStream(pfd.fileDescriptor).use { inputStream ->
                PDDocument.load(inputStream, pwdString, scratch)
            }
        }
    }

    private suspend fun validateAndPromote(
        partFile: File,
        expectedMinPages: Int,
        suggestedFileName: String,
        operationLabel: String,
        warnings: List<String> = emptyList(),
        openPassword: String? = null,
        expectedEncrypted: Boolean? = null,
        onProgress: ProgressSink,
    ): QuireResult<PendingPdfOutput> {
        currentCoroutineContext().ensureActive()
        onProgress(PdfOperationProgress(PdfOperationStage.VALIDATING))
        val validation = validator.validate(
            partFile = partFile,
            expectedMinPages = expectedMinPages,
            openPassword = openPassword,
            expectedEncrypted = expectedEncrypted,
        )
        if (validation is QuireResult.Failure) {
            runCatching { partFile.delete() }
            return validation
        }
        val meta = (validation as QuireResult.Success).data
        return stagingStore.promoteValidatedPart(
            partFile = partFile,
            suggestedFileName = suggestedFileName,
            pageCount = meta.pageCount,
            operationLabel = operationLabel,
            warnings = warnings,
        )
    }

    private suspend fun discardAllPending(items: List<PendingPdfOutput>) {
        for (item in items) {
            runCatching { stagingStore.discardPending(item.id) }
        }
    }

    // --- Image Decoding & Preparation ---

    private fun decodeAndPrepareImage(item: ImageToPdfItem): Bitmap? {
        val uri = Uri.parse(item.uriString)
        val exifOrientation = readExifOrientation(uri)

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        appContext.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        } ?: return null

        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        val sampleSize = computeInSampleSize(rawW, rawH, MAX_IMAGE_LONG_EDGE_PX)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        var current: Bitmap = appContext.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        try {
            // 1. Apply EXIF orientation so bitmap matches upright UI preview
            val exifMatrix = buildExifMatrix(exifOrientation)
            if (exifMatrix != null) {
                val oriented = Bitmap.createBitmap(
                    current,
                    0,
                    0,
                    current.width,
                    current.height,
                    exifMatrix,
                    true,
                )
                if (oriented !== current) {
                    current.recycle()
                    current = oriented
                }
            }

            // 2. Apply normalized crop (if provided)
            val crop = item.cropNormalized?.clamped()
            if (crop != null && crop.width > 0.01f && crop.height > 0.01f) {
                val leftPx = (crop.left * current.width).roundToInt().coerceIn(0, current.width - 1)
                val topPx = (crop.top * current.height).roundToInt().coerceIn(0, current.height - 1)
                val cropW = (crop.width * current.width).roundToInt().coerceIn(1, current.width - leftPx)
                val cropH = (crop.height * current.height).roundToInt().coerceIn(1, current.height - topPx)
                if (leftPx > 0 || topPx > 0 || cropW < current.width || cropH < current.height) {
                    val cropped = Bitmap.createBitmap(current, leftPx, topPx, cropW, cropH)
                    if (cropped !== current) {
                        current.recycle()
                        current = cropped
                    }
                }
            }

            // 3. Apply explicit user rotation
            if (item.rotation != RotationDegrees.DEG_0) {
                val rotMatrix = AndroidMatrix().apply { postRotate(item.rotation.degrees.toFloat()) }
                val rotated = Bitmap.createBitmap(
                    current,
                    0,
                    0,
                    current.width,
                    current.height,
                    rotMatrix,
                    true,
                )
                if (rotated !== current) {
                    current.recycle()
                    current = rotated
                }
            }

            // 4. Cap long edge to MAX_IMAGE_LONG_EDGE_PX to prevent OOM on 50MP+ photos
            val longEdge = max(current.width, current.height)
            if (longEdge > MAX_IMAGE_LONG_EDGE_PX) {
                val scale = MAX_IMAGE_LONG_EDGE_PX.toFloat() / longEdge.toFloat()
                val targetW = (current.width * scale).roundToInt().coerceAtLeast(1)
                val targetH = (current.height * scale).roundToInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(current, targetW, targetH, true)
                if (scaled !== current) {
                    current.recycle()
                    current = scaled
                }
            }

            // 5. Composite onto opaque white background so alpha PNGs never render black in JPEG
            val flattened = Bitmap.createBitmap(current.width, current.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(flattened)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(current, 0f, 0f, null)
            current.recycle()
            return flattened
        } catch (t: Throwable) {
            if (!current.isRecycled) current.recycle()
            throw t
        }
    }

    private fun readExifOrientation(uri: Uri): Int = runCatching {
        appContext.contentResolver.openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } ?: ExifInterface.ORIENTATION_NORMAL
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun buildExifMatrix(orientation: Int): AndroidMatrix? {
        val m = AndroidMatrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.postRotate(90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.postRotate(270f)
                m.postScale(-1f, 1f)
            }
            else -> return null
        }
        return m
    }

    private fun computeInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        var curMax = max(width, height)
        while (curMax / 2 >= maxEdge) {
            sample *= 2
            curMax /= 2
        }
        return sample
    }

    private fun computeImagePageRect(
        bitmapWidth: Int,
        bitmapHeight: Int,
        pageSize: PdfPageSize,
        marginPt: Float,
    ): PDRectangle = when (pageSize) {
        PdfPageSize.A4 -> PDRectangle(PdfPageSize.A4.widthPt, PdfPageSize.A4.heightPt)
        PdfPageSize.LETTER -> PDRectangle(PdfPageSize.LETTER.widthPt, PdfPageSize.LETTER.heightPt)
        PdfPageSize.FIT_TO_IMAGE -> {
            val longEdge = max(bitmapWidth, bitmapHeight).toFloat().coerceAtLeast(1f)
            val ptScale = if (longEdge > FIT_PAGE_MAX_EDGE_PT) FIT_PAGE_MAX_EDGE_PT / longEdge else 1f
            PDRectangle(
                bitmapWidth * ptScale + 2f * marginPt,
                bitmapHeight * ptScale + 2f * marginPt,
            )
        }
    }

    // --- Text-to-PDF Helpers ---

    private fun buildSpannable(runs: List<InlineRun>): SpannableStringBuilder {
        val builder = SpannableStringBuilder()
        for (run in runs) {
            val start = builder.length
            builder.append(run.text)
            val end = builder.length
            val style = when {
                run.isBold && run.isItalic -> Typeface.BOLD_ITALIC
                run.isBold -> Typeface.BOLD
                run.isItalic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            if (style != Typeface.NORMAL && end > start) {
                builder.setSpan(StyleSpan(style), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return builder
    }

    private fun buildStaticLayout(
        text: CharSequence,
        paint: TextPaint,
        widthPx: Int,
    ): StaticLayout = StaticLayout.Builder
        .obtain(text, 0, text.length, paint, widthPx.coerceAtLeast(1))
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(0f, 1.25f)
        .setIncludePad(false)
        .build()

    // --- Annotation Drawing Helpers ---

    private fun drawInkStroke(
        cs: PDPageContentStream,
        cmd: PdfAnnotationCommand.InkStroke,
        cropBox: PDRectangle,
        rotation: Int,
        visualW: Float,
    ) {
        if (cmd.points.isEmpty()) return
        cs.saveGraphicsState()

        val rawAlpha = Color.alpha(cmd.argbColor) / 255f
        val r = Color.red(cmd.argbColor)
        val g = Color.green(cmd.argbColor)
        val b = Color.blue(cmd.argbColor)

        if (cmd.isHighlighter) {
            val effAlpha = if (rawAlpha >= 0.99f) 0.35f else rawAlpha.coerceIn(0.05f, 1f)
            val gState = PDExtendedGraphicsState().apply {
                strokingAlphaConstant = effAlpha
                nonStrokingAlphaConstant = effAlpha
                blendMode = BlendMode.MULTIPLY
            }
            cs.setGraphicsStateParameters(gState)
        } else if (rawAlpha < 0.995f) {
            val effAlpha = rawAlpha.coerceIn(0.05f, 1f)
            val gState = PDExtendedGraphicsState().apply {
                strokingAlphaConstant = effAlpha
                nonStrokingAlphaConstant = effAlpha
            }
            cs.setGraphicsStateParameters(gState)
        }

        cs.setStrokingColor(r / 255f, g / 255f, b / 255f)
        cs.setLineCapStyle(1) // Round cap
        cs.setLineJoinStyle(1) // Round join
        val strokeWidthPt = (cmd.strokeWidthFraction * visualW).coerceAtLeast(0.5f)
        cs.setLineWidth(strokeWidthPt)

        val mapped = cmd.points.map { PageCoordinateMapper.mapPoint(it, cropBox, rotation) }
        when (mapped.size) {
            1 -> {
                val p = mapped[0]
                cs.moveTo(p.x, p.y)
                cs.lineTo(p.x + 0.1f, p.y)
                cs.stroke()
            }
            2 -> {
                cs.moveTo(mapped[0].x, mapped[0].y)
                cs.lineTo(mapped[1].x, mapped[1].y)
                cs.stroke()
            }
            else -> {
                // Smooth quadratic midpoint Bezier converted exactly to cubic Bezier
                cs.moveTo(mapped[0].x, mapped[0].y)
                var prevX = mapped[0].x
                var prevY = mapped[0].y
                for (i in 1 until mapped.size - 1) {
                    val ctrl = mapped[i]
                    val next = mapped[i + 1]
                    val midX = (ctrl.x + next.x) / 2f
                    val midY = (ctrl.y + next.y) / 2f
                    val c1x = prevX + (2f / 3f) * (ctrl.x - prevX)
                    val c1y = prevY + (2f / 3f) * (ctrl.y - prevY)
                    val c2x = midX + (2f / 3f) * (ctrl.x - midX)
                    val c2y = midY + (2f / 3f) * (ctrl.y - midY)
                    cs.curveTo(c1x, c1y, c2x, c2y, midX, midY)
                    prevX = midX
                    prevY = midY
                }
                val last = mapped.last()
                cs.lineTo(last.x, last.y)
                cs.stroke()
            }
        }

        cs.restoreGraphicsState()
    }

    private fun drawTextBox(
        cs: PDPageContentStream,
        cmd: PdfAnnotationCommand.TextBox,
        visualToPdf: Matrix,
        visualW: Float,
        visualH: Float,
    ): Boolean {
        if (cmd.text.isBlank()) return false
        val font = PDType1Font.HELVETICA
        val fontSize = cmd.fontSizePt.coerceIn(6f, 144f)
        val clamped = cmd.boundsNormalized.clamped()
        val boxLeft = clamped.left * visualW
        val boxTop = (1f - clamped.top) * visualH
        val boxWidth = (clamped.width * visualW).coerceAtLeast(24f)
        val leading = fontSize * 1.25f

        val (safeText, wasSubstituted) = sanitizeForType1Font(cmd.text, font)
        val wrappedLines = wrapLinesForFont(safeText, font, fontSize, boxWidth)
        if (wrappedLines.isEmpty()) return wasSubstituted

        cs.saveGraphicsState()
        cs.transform(visualToPdf)

        val alpha = Color.alpha(cmd.argbColor) / 255f
        if (alpha < 0.995f) {
            val gState = PDExtendedGraphicsState().apply {
                nonStrokingAlphaConstant = alpha.coerceIn(0.05f, 1f)
            }
            cs.setGraphicsStateParameters(gState)
        }
        cs.setNonStrokingColor(
            Color.red(cmd.argbColor) / 255f,
            Color.green(cmd.argbColor) / 255f,
            Color.blue(cmd.argbColor) / 255f,
        )

        cs.beginText()
        cs.setFont(font, fontSize)
        cs.newLineAtOffset(boxLeft, boxTop - fontSize)
        for ((idx, line) in wrappedLines.withIndex()) {
            if (idx > 0) {
                cs.newLineAtOffset(0f, -leading)
            }
            if (line.isNotEmpty()) {
                cs.showText(line)
            }
        }
        cs.endText()
        cs.restoreGraphicsState()
        return wasSubstituted
    }

    private fun loadSignatureImage(doc: PDDocument, assetKey: String): PDImageXObject? {
        if (assetKey.isBlank() || assetKey.contains("..") || assetKey.contains('/') || assetKey.contains('\\')) {
            return null
        }
        val sigDir = stagingStore.signaturesDir()
        val file = File(sigDir, assetKey)
        val canonicalParent = runCatching { file.canonicalFile.parentFile }.getOrNull()
        val canonicalDir = runCatching { sigDir.canonicalFile }.getOrNull()
        if (canonicalParent != canonicalDir || !file.isFile) {
            return null
        }
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return null
        return try {
            LosslessFactory.createFromImage(doc, bitmap)
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    private fun drawSignatureStamp(
        cs: PDPageContentStream,
        cmd: PdfAnnotationCommand.SignatureStamp,
        sigImage: PDImageXObject,
        visualToPdf: Matrix,
        visualW: Float,
        visualH: Float,
    ) {
        val clamped = cmd.boundsNormalized.clamped()
        val w = clamped.width * visualW
        val h = clamped.height * visualH
        if (w <= 0.5f || h <= 0.5f) return
        val x = clamped.left * visualW
        val y = (1f - clamped.bottom) * visualH

        cs.saveGraphicsState()
        cs.transform(visualToPdf)

        if (cmd.rotationDegrees != 0f) {
            val cx = x + w / 2f
            val cy = y + h / 2f
            cs.transform(Matrix.getTranslateInstance(cx, cy))
            cs.transform(Matrix.getRotateInstance(Math.toRadians(-cmd.rotationDegrees.toDouble()), 0f, 0f))
            cs.drawImage(sigImage, -w / 2f, -h / 2f, w, h)
        } else {
            cs.drawImage(sigImage, x, y, w, h)
        }

        cs.restoreGraphicsState()
    }

    // --- Compression Helpers ---

    private suspend fun compressResourcesImages(
        doc: PDDocument,
        resources: PDResources,
        maxTargetW: Int,
        maxTargetH: Int,
        jpegQuality: Float,
        replacedCache: IdentityHashMap<COSStream, PDImageXObject>,
        visitedResources: MutableSet<PDResources>,
    ) {
        if (!visitedResources.add(resources)) return

        for (name in resources.xObjectNames) {
            currentCoroutineContext().ensureActive()
            val xObject = runCatching { resources.getXObject(name) }.getOrNull() ?: continue

            when (xObject) {
                is PDFormXObject -> {
                    val formRes = xObject.resources
                    if (formRes != null) {
                        compressResourcesImages(
                            doc = doc,
                            resources = formRes,
                            maxTargetW = maxTargetW,
                            maxTargetH = maxTargetH,
                            jpegQuality = jpegQuality,
                            replacedCache = replacedCache,
                            visitedResources = visitedResources,
                        )
                    }
                }
                is PDImageXObject -> {
                    val stream = xObject.cosObject
                    val cached = replacedCache[stream]
                    if (cached != null) {
                        resources.put(name, cached)
                        continue
                    }

                    // Preserve stencils, soft masks / alpha transparency, and tiny icons (< 64px)
                    if (xObject.isStencil) continue
                    if (xObject.width < MIN_COMPRESS_IMAGE_EDGE_PX || xObject.height < MIN_COMPRESS_IMAGE_EDGE_PX) {
                        continue
                    }
                    val hasTransparency = runCatching {
                        xObject.softMask != null || xObject.mask != null || xObject.colorKeyMask != null
                    }.getOrDefault(true)
                    if (hasTransparency) continue

                    val originalStreamLen = stream.length
                    val scale = min(
                        1f,
                        min(
                            maxTargetW.toFloat() / xObject.width.toFloat(),
                            maxTargetH.toFloat() / xObject.height.toFloat(),
                        ),
                    )
                    val isJpeg = xObject.suffix.equals("jpg", ignoreCase = true)
                    if (scale >= 0.98f && isJpeg && originalStreamLen < MIN_REENCODE_JPEG_BYTES) {
                        continue
                    }

                    val decoded = runCatching { xObject.image }.getOrNull() ?: continue
                    var working: Bitmap = decoded
                    try {
                        if (scale < 0.98f) {
                            val newW = (decoded.width * scale).roundToInt().coerceAtLeast(1)
                            val newH = (decoded.height * scale).roundToInt().coerceAtLeast(1)
                            val scaled = Bitmap.createScaledBitmap(decoded, newW, newH, true)
                            if (scaled !== decoded) {
                                decoded.recycle()
                                working = scaled
                            }
                        }

                        val candidate = JPEGFactory.createFromImage(doc, working, jpegQuality)
                        if (candidate.cosObject.length < originalStreamLen) {
                            resources.put(name, candidate)
                            replacedCache[stream] = candidate
                        }
                    } finally {
                        if (!working.isRecycled) {
                            working.recycle()
                        }
                    }
                }
            }
        }
    }

    // --- Font & Misc Helpers ---

    private fun sanitizeForType1Font(input: String, font: PDFont): Pair<String, Boolean> {
        val sb = StringBuilder(input.length)
        var substituted = false
        for (ch in input) {
            when (ch) {
                '\r' -> Unit
                '\t' -> sb.append("    ")
                '\n' -> sb.append('\n')
                else -> {
                    val encoded = runCatching { font.encode(ch.toString()) }.isSuccess
                    if (encoded) {
                        sb.append(ch)
                    } else {
                        sb.append('?')
                        substituted = true
                    }
                }
            }
        }
        return sb.toString() to substituted
    }

    private fun wrapLinesForFont(
        text: String,
        font: PDFont,
        fontSizePt: Float,
        maxWidthPt: Float,
    ): List<String> {
        val result = ArrayList<String>()
        for (paragraph in text.split('\n')) {
            if (paragraph.isEmpty()) {
                result.add("")
                continue
            }
            val words = paragraph.split(' ')
            val currentLine = StringBuilder()
            for (word in words) {
                val candidate = if (currentLine.isEmpty()) word else "$currentLine $word"
                val width = runCatching { font.getStringWidth(candidate) / 1000f * fontSizePt }
                    .getOrDefault(0f)
                if (width <= maxWidthPt || currentLine.isEmpty()) {
                    currentLine.clear()
                    currentLine.append(candidate)
                } else {
                    result.add(currentLine.toString())
                    currentLine.clear()
                    currentLine.append(word)
                }
            }
            if (currentLine.isNotEmpty()) {
                result.add(currentLine.toString())
            }
        }
        return result
    }

    private fun copyBasicInfo(src: PDDocument, dest: PDDocument) {
        val srcInfo = src.documentInformation ?: return
        val destInfo = PDDocumentInformation()
        srcInfo.title?.let { destInfo.title = it }
        srcInfo.author?.let { destInfo.author = it }
        srcInfo.subject?.let { destInfo.subject = it }
        srcInfo.keywords?.let { destInfo.keywords = it }
        dest.documentInformation = destInfo
    }

    private fun collectStructuralWarnings(doc: PDDocument, warnings: MutableList<String>) {
        val hasXfa = runCatching { doc.documentCatalog.acroForm?.hasXFA() == true }.getOrDefault(false)
        if (hasXfa && XFA_WARNING !in warnings) {
            warnings += XFA_WARNING
        }
        val hasStructTree = runCatching { doc.documentCatalog.structureTreeRoot != null }.getOrDefault(false)
        if (hasStructTree && STRUCTURE_TAG_WARNING !in warnings) {
            warnings += STRUCTURE_TAG_WARNING
        }
    }

    private fun resolveOriginalSizeBytes(source: ResolvedPdfSource): Long {
        source.byteSize?.let { if (it > 0L) return it }
        return runCatching {
            source.openSeekableDescriptor().use { pfd -> pfd.statSize.coerceAtLeast(0L) }
        }.getOrDefault(0L)
    }

    private fun stripPdfExtension(name: String): String {
        val trimmed = name.trim().ifEmpty { "Quire_Document" }
        return if (trimmed.endsWith(".pdf", ignoreCase = true)) {
            trimmed.dropLast(4).ifEmpty { "Quire_Document" }
        } else {
            trimmed
        }
    }

    private fun ensurePdfExtension(name: String, fallback: String): String {
        val base = name.trim().ifEmpty { fallback }
        return if (base.endsWith(".pdf", ignoreCase = true)) base else "$base.pdf"
    }

    private fun deriveOutputFileName(displayName: String, suffix: String): String =
        "${stripPdfExtension(displayName)}_$suffix.pdf"

    private fun mapException(
        throwable: Throwable,
        displayName: String?,
        hadPassword: Boolean,
    ): PdfError = when (throwable) {
        is InvalidPasswordException -> {
            if (hadPassword) PdfError.InvalidPassword else PdfError.PasswordRequired(displayName)
        }
        is SecurityException -> PdfError.PermissionRevoked
        is FileNotFoundException -> PdfError.FileNotFound(displayName)
        is OutOfMemoryError -> PdfError.Unknown(
            safeMessage = "Not enough memory to process this document.",
            causeType = "OutOfMemoryError",
        )
        is IOException -> {
            val msg = throwable.message.orEmpty()
            when {
                msg.contains("ENOSPC", ignoreCase = true) ||
                    msg.contains("No space left", ignoreCase = true) -> {
                    PdfError.InsufficientStorage(requiredBytes = null, availableBytes = null)
                }
                msg.contains("crypt", ignoreCase = true) ||
                    msg.contains("security handler", ignoreCase = true) -> {
                    PdfError.UnsupportedEncryption
                }
                else -> PdfError.CorruptedDocument("Unable to process PDF document.")
            }
        }
        else -> PdfError.Unknown(
            safeMessage = "Unexpected error while processing PDF.",
            causeType = throwable::class.java.simpleName,
        )
    }

    private companion object {
        const val MAX_IMAGE_LONG_EDGE_PX = 2480
        const val FIT_PAGE_MAX_EDGE_PT = 842f
        const val MIN_COMPRESS_IMAGE_EDGE_PX = 64
        const val MIN_REENCODE_JPEG_BYTES = 100 * 1024L

        const val ENCRYPTION_REMOVED_WARNING =
            "Password protection was removed on the saved copy; use Encrypt to re-protect it."
        const val NON_WINANSI_WARNING =
            "Some non-Latin characters could not be rendered with the standard PDF font and were replaced with '?'."
        const val METADATA_STRIP_HONEST_WARNING =
            "Document info and XMP metadata were removed. Embedded attachments, comments, or visual page content may still contain identifying details."
        const val XFA_WARNING =
            "This document contains XFA form data that may not be preserved in the output copy."
        const val STRUCTURE_TAG_WARNING =
            "Accessibility structure tags may not be preserved when reorganizing or merging pages."
    }
}
