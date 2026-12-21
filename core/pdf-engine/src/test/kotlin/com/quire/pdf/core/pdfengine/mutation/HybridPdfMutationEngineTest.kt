package com.quire.pdf.core.pdfengine.mutation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.CompressionPreset
import com.quire.pdf.core.model.EncryptionConfig
import com.quire.pdf.core.model.ImageToPdfItem
import com.quire.pdf.core.model.ImagesToPdfRequest
import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.NormalizedRect
import com.quire.pdf.core.model.PageMargin
import com.quire.pdf.core.model.PageTransformSpec
import com.quire.pdf.core.model.PdfAnnotationCommand
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfPageSize
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.RotationDegrees
import com.quire.pdf.core.model.WatermarkConfig
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HybridPdfMutationEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var stagingStore: FakeStagingAndPendingStore
    private lateinit var sourceResolver: FakeFilePdfSourceResolver
    private lateinit var engine: HybridPdfMutationEngine

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        stagingStore = FakeStagingAndPendingStore(tempFolder.root)
        sourceResolver = FakeFilePdfSourceResolver()
        val dispatchers = object : QuireDispatchers {
            override val io: CoroutineDispatcher = Dispatchers.Unconfined
            override val default: CoroutineDispatcher = Dispatchers.Unconfined
            override val main: CoroutineDispatcher = Dispatchers.Unconfined
        }
        engine = PdfMutationEngineFactory.createMutationEngine(
            appContext = context,
            sourceResolver = sourceResolver,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
        ) as HybridPdfMutationEngine
    }

    @Test
    fun createFromImages_buildsValidatedMultiPagePdfFromFileUrisAndHandlesCorruptInput() = runBlocking {
        val jpegFile = writeSyntheticImage("scan_1.jpg", 320, 480, Bitmap.CompressFormat.JPEG)
        val pngFile = writeSyntheticImage("photo_2.png", 400, 300, Bitmap.CompressFormat.PNG)

        val result = engine.createFromImages(
            ImagesToPdfRequest(
                items = listOf(
                    ImageToPdfItem(
                        uriString = Uri.fromFile(jpegFile).toString(),
                        rotation = RotationDegrees.DEG_90,
                        cropNormalized = NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f),
                    ),
                    ImageToPdfItem(
                        uriString = Uri.fromFile(pngFile).toString(),
                        rotation = RotationDegrees.DEG_0,
                    ),
                ),
                pageSize = PdfPageSize.A4,
                margin = PageMargin.SMALL,
                jpegQuality = 85,
                suggestedFileName = "Scanned_Notes.pdf",
            ),
        )

        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val pending = (result as QuireResult.Success).data
        assertThat(pending.pageCount).isEqualTo(2)
        assertThat(pending.suggestedFileName).isEqualTo("Scanned_Notes.pdf")
        assertNoOrphanPartFiles()

        val outputFile = requireNotNull(stagingStore.openPendingFileForRead(pending.id))
        openPdf(outputFile).use { doc ->
            assertThat(doc.numberOfPages).isEqualTo(2)
        }

        // Empty/unreadable image returns clean Unknown error (not misleading "damaged PDF") and cleans .part
        val emptyImg = tempFolder.newFile("empty.jpg")
        val badResult = engine.createFromImages(
            ImagesToPdfRequest(
                items = listOf(ImageToPdfItem(uriString = Uri.fromFile(emptyImg).toString())),
            ),
        )
        assertThat(badResult).isInstanceOf(QuireResult.Failure::class.java)
        assertThat((badResult as QuireResult.Failure).error).isInstanceOf(PdfError.Unknown::class.java)
        assertNoOrphanPartFiles()
    }

    @Test
    fun organizePages_reordersDeletesAndAppliesAdditiveRotation() = runBlocking {
        val sourceFile = createSyntheticPdf(
            name = "source.pdf",
            pageRotations = listOf(0, 90, 180),
        )

        val result = engine.organizePages(
            sourceUri = Uri.fromFile(sourceFile),
            pageSpecs = listOf(
                PageTransformSpec(sourcePageIndex = 2, additionalRotation = RotationDegrees.DEG_90),
                PageTransformSpec(sourcePageIndex = 0, additionalRotation = RotationDegrees.DEG_270),
            ),
        )

        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val pending = (result as QuireResult.Success).data
        assertThat(pending.pageCount).isEqualTo(2)
        assertNoOrphanPartFiles()

        val outputFile = requireNotNull(stagingStore.openPendingFileForRead(pending.id))
        openPdf(outputFile).use { doc ->
            assertThat(doc.numberOfPages).isEqualTo(2)
            // Page 2 had 180 + 90 = 270; Page 0 had 0 + 270 = 270
            assertThat(doc.getPage(0).rotation).isEqualTo(270)
            assertThat(doc.getPage(1).rotation).isEqualTo(270)
        }
    }

    @Test
    fun merge_combinesPlainAndEncryptedPdfsAndClearsPasswords() = runBlocking {
        val plainPdf = createSyntheticPdf("plain.pdf", pageRotations = listOf(0, 0))
        val protectedPdf = createEncryptedPdf("protected.pdf", pages = 1, userPwd = "secret42")
        val pwd = PdfPassword.from("secret42")

        val result = engine.merge(
            sourceUris = listOf(Uri.fromFile(plainPdf), Uri.fromFile(protectedPdf)),
            passwordsByIndex = mapOf(1 to pwd),
        )

        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val pending = (result as QuireResult.Success).data
        assertThat(pending.pageCount).isEqualTo(3)
        // Password buffer must be zeroed out after merge
        assertThat(pwd.asCharArrayCopy().all { it == '\u0000' }).isTrue()
        assertNoOrphanPartFiles()

        // Wrong password returns PdfError.InvalidPassword and leaves no .part files
        val badResult = engine.merge(
            sourceUris = listOf(Uri.fromFile(plainPdf), Uri.fromFile(protectedPdf)),
            passwordsByIndex = mapOf(1 to PdfPassword.from("wrong")),
        )
        assertThat(badResult).isEqualTo(QuireResult.Failure(PdfError.InvalidPassword))
        assertNoOrphanPartFiles()
    }

    @Test
    fun split_producesValidatedPendingOutputPerPageGroup() = runBlocking {
        val sourceFile = createSyntheticPdf("book.pdf", pageRotations = List(5) { 0 })

        val result = engine.split(
            sourceUri = Uri.fromFile(sourceFile),
            pageGroups = listOf(listOf(0, 1), listOf(2, 3), listOf(4)),
            baseFileName = "book.pdf",
        )

        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val outputs = (result as QuireResult.Success).data
        assertThat(outputs).hasSize(3)
        assertThat(outputs.map { it.pageCount }).containsExactly(2, 2, 1).inOrder()
        assertThat(outputs.map { it.suggestedFileName })
            .containsExactly("book_part1.pdf", "book_part2.pdf", "book_part3.pdf")
            .inOrder()
        assertNoOrphanPartFiles()
    }

    @Test
    fun encryptAndDecrypt_aes256RoundTripAndPasswordClearing() = runBlocking {
        val sourceFile = createSyntheticPdf("contract.pdf", pageRotations = listOf(0, 0))
        val userPwd = PdfPassword.from("openMe2026")
        val ownerPwd = PdfPassword.from("ownerKey2026")

        val encryptResult = engine.encrypt(
            sourceUri = Uri.fromFile(sourceFile),
            config = EncryptionConfig(
                userPassword = userPwd,
                ownerPassword = ownerPwd,
                allowPrinting = true,
                allowCopyingText = false,
            ),
        )

        assertThat(encryptResult).isInstanceOf(QuireResult.Success::class.java)
        assertThat(userPwd.asCharArrayCopy().all { it == '\u0000' }).isTrue()
        assertThat(ownerPwd.asCharArrayCopy().all { it == '\u0000' }).isTrue()
        assertNoOrphanPartFiles()

        val encryptedPending = (encryptResult as QuireResult.Success).data
        val encryptedFile = requireNotNull(stagingStore.openPendingFileForRead(encryptedPending.id))

        openPdf(encryptedFile, password = "openMe2026").use { doc ->
            assertThat(doc.isEncrypted).isTrue()
            assertThat(doc.numberOfPages).isEqualTo(2)
        }

        // Now decrypt using the user password
        val decryptPwd = PdfPassword.from("openMe2026")
        val decryptResult = engine.decrypt(
            sourceUri = Uri.fromFile(encryptedFile),
            currentPassword = decryptPwd,
        )

        assertThat(decryptResult).isInstanceOf(QuireResult.Success::class.java)
        assertThat(decryptPwd.asCharArrayCopy().all { it == '\u0000' }).isTrue()
        assertNoOrphanPartFiles()

        val decryptedPending = (decryptResult as QuireResult.Success).data
        val decryptedFile = requireNotNull(stagingStore.openPendingFileForRead(decryptedPending.id))
        openPdf(decryptedFile, password = "").use { doc ->
            assertThat(doc.isEncrypted).isFalse()
            assertThat(doc.numberOfPages).isEqualTo(2)
        }
    }

    @Test
    fun stripMetadata_clearsInfoAndXmpAndIncludesHonestWarning() = runBlocking {
        val file = tempFolder.newFile("with-meta.pdf")
        PdfBoxInitializer.ensureInitialized(context)
        PDDocument(PdfBoxInitializer.createScratchMemorySetting(stagingStore.scratchDir())).use { doc ->
            doc.addPage(PDPage(PDRectangle.A4))
            doc.documentInformation = PDDocumentInformation().apply {
                title = "Confidential"
                author = "Jane Doe"
                subject = "Internal"
                creator = "SecretTool"
                producer = "SecretProducer"
            }
            val xmpBytes = "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"></x:xmpmeta>".encodeToByteArray()
            doc.documentCatalog.metadata = PDMetadata(doc, xmpBytes.inputStream())
            doc.save(file)
        }

        val result = engine.stripMetadata(sourceUri = Uri.fromFile(file))

        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val success = result as QuireResult.Success
        assertThat(success.warnings).isNotEmpty()
        assertThat(success.warnings.joinToString(" ")).contains("XMP")
        assertNoOrphanPartFiles()

        val cleanedFile = requireNotNull(stagingStore.openPendingFileForRead(success.data.id))
        openPdf(cleanedFile).use { doc ->
            assertThat(doc.documentInformation.title).isNull()
            assertThat(doc.documentInformation.author).isNull()
            assertThat(doc.documentInformation.subject).isNull()
            assertThat(doc.documentInformation.creator).isNull()
            assertThat(doc.documentCatalog.metadata).isNull()
        }
    }

    @Test
    fun applyWatermark_addsVectorWatermarkToSelectedPages() = runBlocking {
        val sourceFile = createSyntheticPdf("report.pdf", pageRotations = listOf(0, 90, 270))

        val result = engine.applyWatermark(
            sourceUri = Uri.fromFile(sourceFile),
            config = WatermarkConfig(
                text = "CONFIDENTIAL",
                opacity = 0.3f,
                angleDegrees = 45f,
                fontSizePt = 42f,
                pageIndices = setOf(0, 2),
            ),
        )

        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val pending = (result as QuireResult.Success).data
        assertThat(pending.pageCount).isEqualTo(3)
        assertNoOrphanPartFiles()

        val outputFile = requireNotNull(stagingStore.openPendingFileForRead(pending.id))
        openPdf(outputFile).use { doc ->
            assertThat(doc.getPage(0).hasContents()).isTrue()
            assertThat(doc.getPage(2).hasContents()).isTrue()
        }
    }

    @Test
    fun applyAnnotations_flattensInkHighlighterAndTextBoxOnRotatedPage() = runBlocking {
        val sourceFile = createSyntheticPdf("rotated.pdf", pageRotations = listOf(90))

        val commands = listOf(
            PdfAnnotationCommand.InkStroke(
                id = "ink-1",
                pageIndex = 0,
                points = listOf(
                    NormalizedPoint(0.1f, 0.2f),
                    NormalizedPoint(0.3f, 0.25f),
                    NormalizedPoint(0.6f, 0.4f),
                ),
                argbColor = Color.RED,
                strokeWidthFraction = 0.005f,
                isHighlighter = false,
            ),
            PdfAnnotationCommand.InkStroke(
                id = "hi-1",
                pageIndex = 0,
                points = listOf(
                    NormalizedPoint(0.2f, 0.5f),
                    NormalizedPoint(0.8f, 0.5f),
                ),
                argbColor = Color.YELLOW,
                strokeWidthFraction = 0.025f,
                isHighlighter = true,
            ),
            PdfAnnotationCommand.TextBox(
                id = "txt-1",
                pageIndex = 0,
                boundsNormalized = NormalizedRect(0.1f, 0.6f, 0.7f, 0.8f),
                text = "Approved offline",
                argbColor = Color.BLUE,
                fontSizePt = 14f,
            ),
        )

        val result = engine.applyAnnotations(
            sourceUri = Uri.fromFile(sourceFile),
            commands = commands,
        )

        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val pending = (result as QuireResult.Success).data
        assertThat(pending.pageCount).isEqualTo(1)
        assertNoOrphanPartFiles()

        val outputFile = requireNotNull(stagingStore.openPendingFileForRead(pending.id))
        openPdf(outputFile).use { doc ->
            assertThat(doc.numberOfPages).isEqualTo(1)
            assertThat(doc.getPage(0).hasContents()).isTrue()
        }
    }

    @Test
    fun compress_vectorOnlyPdf_neverPromotesLargerFile() = runBlocking {
        val sourceFile = createSyntheticPdf("vector-only.pdf", pageRotations = listOf(0))

        val result = engine.compress(
            sourceUri = Uri.fromFile(sourceFile),
            preset = CompressionPreset.BALANCED,
        )

        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val outcome = (result as QuireResult.Success).data
        assertThat(outcome.wasReduced).isFalse()
        assertThat(outcome.pendingOutput).isNull()
        assertThat(outcome.originalBytes).isEqualTo(sourceFile.length())
        assertNoOrphanPartFiles()
    }

    @Test
    fun corruptInputPdf_returnsCorruptedDocumentAndCleansPartFile() = runBlocking {
        val corrupt = tempFolder.newFile("broken.pdf").apply {
            writeText("NOT A VALID PDF FILE")
        }

        val result = engine.stripMetadata(sourceUri = Uri.fromFile(corrupt))

        assertThat(result).isInstanceOf(QuireResult.Failure::class.java)
        assertThat((result as QuireResult.Failure).error)
            .isInstanceOf(PdfError.CorruptedDocument::class.java)
        assertNoOrphanPartFiles()
    }

    @Test
    fun cancelledCoroutine_rethrowsCancellationExceptionAndCleansPartFile() = runBlocking {
        val sourceFile = createSyntheticPdf("cancel.pdf", pageRotations = listOf(0, 0, 0))

        // 1. Pre-cancelled coroutine
        val cancelledJob = Job().apply { cancel() }
        var caughtPreCancel = false
        try {
            withContext(cancelledJob) {
                engine.organizePages(
                    sourceUri = Uri.fromFile(sourceFile),
                    pageSpecs = listOf(PageTransformSpec(0)),
                )
            }
        } catch (_: CancellationException) {
            caughtPreCancel = true
        }
        assertThat(caughtPreCancel).isTrue()
        assertNoOrphanPartFiles()

        // 2. Mid-operation cancellation after .part allocation
        val activeJob = Job()
        var caughtMidCancel = false
        try {
            withContext(activeJob) {
                engine.organizePages(
                    sourceUri = Uri.fromFile(sourceFile),
                    pageSpecs = listOf(
                        PageTransformSpec(0),
                        PageTransformSpec(1),
                        PageTransformSpec(2),
                    ),
                    onProgress = { progress ->
                        if (progress.stage == com.quire.pdf.core.model.PdfOperationStage.PROCESSING_PAGES) {
                            activeJob.cancel()
                        }
                    },
                )
            }
        } catch (_: CancellationException) {
            caughtMidCancel = true
        }
        assertThat(caughtMidCancel).isTrue()
        assertNoOrphanPartFiles()
    }

    // =========================================================================
    // Test Helpers & Fakes
    // =========================================================================

    private fun writeSyntheticImage(
        name: String,
        width: Int,
        height: Int,
        format: Bitmap.CompressFormat,
    ): File {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(30, 90, 180))
        val file = tempFolder.newFile(name)
        FileOutputStream(file).use { out ->
            bmp.compress(format, 90, out)
        }
        bmp.recycle()
        return file
    }

    private fun createSyntheticPdf(name: String, pageRotations: List<Int>): File {
        PdfBoxInitializer.ensureInitialized(context)
        val file = tempFolder.newFile(name)
        PDDocument(PdfBoxInitializer.createScratchMemorySetting(stagingStore.scratchDir())).use { doc ->
            for (rot in pageRotations) {
                val page = PDPage(PDRectangle.A4).apply { rotation = rot }
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.setStrokingColor(0, 0, 0)
                    cs.moveTo(36f, 36f)
                    cs.lineTo(200f, 200f)
                    cs.stroke()
                }
            }
            doc.save(file)
        }
        return file
    }

    private fun createEncryptedPdf(name: String, pages: Int, userPwd: String): File {
        PdfBoxInitializer.ensureInitialized(context)
        val file = tempFolder.newFile(name)
        PDDocument(PdfBoxInitializer.createScratchMemorySetting(stagingStore.scratchDir())).use { doc ->
            repeat(pages) {
                doc.addPage(PDPage(PDRectangle.A4))
            }
            val policy = StandardProtectionPolicy("owner_$userPwd", userPwd, AccessPermission()).apply {
                encryptionKeyLength = 256
                isPreferAES = true
            }
            doc.protect(policy)
            doc.save(file)
        }
        return file
    }

    private fun openPdf(file: File, password: String = ""): PDDocument {
        PdfBoxInitializer.ensureInitialized(context)
        return PDDocument.load(
            file,
            password,
            PdfBoxInitializer.createScratchMemorySetting(stagingStore.scratchDir()),
        )
    }

    private fun assertNoOrphanPartFiles() {
        val orphans = stagingStore.pendingDir.listFiles { f -> f.name.endsWith(".part") }.orEmpty()
        assertThat(orphans).isEmpty()
    }

    private class FakeFilePdfSourceResolver : PdfSourceResolver {
        override suspend fun resolveSeekable(
            uri: Uri,
            onProgress: (PdfOperationProgress) -> Unit,
        ): QuireResult<ResolvedPdfSource> {
            val path = uri.path ?: return QuireResult.Failure(PdfError.FileNotFound())
            val file = File(path)
            if (!file.exists()) {
                return QuireResult.Failure(PdfError.FileNotFound(file.name))
            }
            return QuireResult.Success(
                object : ResolvedPdfSource {
                    override val sourceUri: Uri = uri
                    override val displayName: String = file.name
                    override val byteSize: Long = file.length()
                    override val isSpooledCopy: Boolean = false
                    override fun openSeekableDescriptor(): ParcelFileDescriptor =
                        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                    override fun close() = Unit
                },
            )
        }
    }

    private class FakeStagingAndPendingStore(root: File) : StagingAndPendingStore {
        val scratch = File(root, "scratch").apply { mkdirs() }
        val thumbs = File(root, "thumbs").apply { mkdirs() }
        val sigs = File(root, "signatures").apply { mkdirs() }
        val pendingDir = File(root, "pending").apply { mkdirs() }
        private val records = ConcurrentHashMap<String, Pair<PendingPdfOutput, File>>()

        override fun scratchDir(): File = scratch
        override fun thumbnailsDir(): File = thumbs
        override fun signaturesDir(): File = sigs

        override fun allocatePartFile(prefix: String): File =
            File(pendingDir, "${prefix}_${UUID.randomUUID()}.part")

        override suspend fun promoteValidatedPart(
            partFile: File,
            suggestedFileName: String,
            pageCount: Int,
            operationLabel: String,
            warnings: List<String>,
        ): QuireResult<PendingPdfOutput> {
            val id = UUID.randomUUID().toString()
            val target = File(pendingDir, "$id.pdf")
            if (!partFile.renameTo(target)) {
                return QuireResult.Failure(PdfError.OutputValidationFailed("Rename failed"))
            }
            val output = PendingPdfOutput(
                id = id,
                suggestedFileName = suggestedFileName,
                byteSize = target.length(),
                pageCount = pageCount,
                createdEpochMs = System.currentTimeMillis(),
                operationLabel = operationLabel,
                warnings = warnings,
            )
            records[id] = output to target
            return QuireResult.Success(output, warnings = warnings)
        }

        override suspend fun listPendingOutputs(): List<PendingPdfOutput> =
            records.values.map { it.first }

        override suspend fun openPendingFileForRead(pendingId: String): File? =
            records[pendingId]?.second

        override suspend fun exportPendingToUri(
            pendingId: String,
            destinationUri: Uri,
            onProgress: (PdfOperationProgress) -> Unit,
        ): QuireResult<Long> = QuireResult.Failure(PdfError.DestinationUnavailable)

        override suspend fun discardPending(pendingId: String) {
            records.remove(pendingId)?.second?.delete()
        }

        override suspend fun cleanupStartupOrphans(): Int = 0
        override suspend fun calculateDisposableCacheBytes(): Long = 0L
        override suspend fun clearDisposableCaches(): Long = 0L
    }
}
