package com.quire.pdf.core.common

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.QuireResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StagingAndPendingStoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.cacheDir, DefaultStagingAndPendingStore.SCRATCH_DIR_NAME).deleteRecursively()
        File(context.cacheDir, DefaultStagingAndPendingStore.IMPORT_SPOOL_DIR_NAME).deleteRecursively()
        File(context.cacheDir, DefaultStagingAndPendingStore.THUMBNAILS_DIR_NAME).deleteRecursively()
        File(context.noBackupFilesDir, DefaultStagingAndPendingStore.PENDING_DIR_NAME).deleteRecursively()
        File(context.filesDir, DefaultStagingAndPendingStore.SIGNATURES_DIR_NAME).deleteRecursively()
    }

    @Test
    fun storageDirectories_followThreeClassSeparation() {
        val store = DefaultStagingAndPendingStore(
            context = context,
            dispatchers = DefaultQuireDispatchers(),
        )

        assertThat(store.scratchDir().parentFile).isEqualTo(context.cacheDir)
        assertThat(store.importSpoolDir().parentFile).isEqualTo(context.cacheDir)
        assertThat(store.thumbnailsDir().parentFile).isEqualTo(context.cacheDir)
        assertThat(store.signaturesDir().parentFile).isEqualTo(context.filesDir)

        val part = store.allocatePartFile("merge")
        assertThat(part.parentFile).isEqualTo(
            File(context.noBackupFilesDir, DefaultStagingAndPendingStore.PENDING_DIR_NAME),
        )
        assertThat(part.name).startsWith("merge_")
        assertThat(part.name).endsWith(".part")
    }

    @Test
    fun promoteValidatedPart_atomicallyPromotesAndPersistsOpaqueMetadataRoundTrip() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var currentTime = 1_750_000_000_000L
        val store = DefaultStagingAndPendingStore(
            context = context,
            dispatchers = TestQuireDispatchers(dispatcher),
            clockMs = { currentTime },
            outputStreamOpener = { null },
            destinationDeleter = { false },
        )

        val pdfBytes = sampleValidPdfBytes(extraPaddingBytes = 1024)
        val partFile = store.allocatePartFile("compress")
        partFile.writeBytes(pdfBytes)

        val result = store.promoteValidatedPart(
            partFile = partFile,
            suggestedFileName = "Report_Compressed",
            pageCount = 4,
            operationLabel = "Compress PDF",
            warnings = listOf("1 vector page rasterized"),
        )

        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val pending = (result as QuireResult.Success).data

        // Opaque handle: must never expose filesystem paths.
        assertThat(pending.id).doesNotContain("/")
        assertThat(pending.id).doesNotContain("\\")
        assertThat(pending.id).doesNotContain(context.noBackupFilesDir.absolutePath)
        assertThat(pending.suggestedFileName).isEqualTo("Report_Compressed.pdf")
        assertThat(pending.byteSize).isEqualTo(pdfBytes.size.toLong())
        assertThat(pending.pageCount).isEqualTo(4)
        assertThat(pending.createdEpochMs).isEqualTo(currentTime)
        assertThat(pending.operationLabel).isEqualTo("Compress PDF")
        assertThat(pending.warnings).containsExactly("1 vector page rasterized")
        assertThat(partFile.exists()).isFalse()

        // Simulate fresh process restart: a new store instance discovers durable pending output.
        val restartedStore = DefaultStagingAndPendingStore(
            context = context,
            dispatchers = TestQuireDispatchers(dispatcher),
            clockMs = { currentTime + 5_000L },
            outputStreamOpener = { null },
            destinationDeleter = { false },
        )
        val listed = restartedStore.listPendingOutputs()
        assertThat(listed).containsExactly(pending)

        val readable = restartedStore.openPendingFileForRead(pending.id)
        assertThat(readable).isNotNull()
        assertThat(readable!!.readBytes()).isEqualTo(pdfBytes)

        // Path traversal attempts must be rejected cleanly.
        assertThat(restartedStore.openPendingFileForRead("../evil")).isNull()
        assertThat(restartedStore.openPendingFileForRead("nested/id")).isNull()
    }

    @Test
    fun promoteValidatedPart_rejectsEmptyOrInvalidHeaderPartFiles() = runTest {
        val store = DefaultStagingAndPendingStore(
            context = context,
            dispatchers = TestQuireDispatchers(StandardTestDispatcher(testScheduler)),
        )

        val emptyPart = store.allocatePartFile("empty").apply { createNewFile() }
        val invalidPart = store.allocatePartFile("bad").apply { writeText("NOT_A_PDF_HEADER") }

        val emptyResult = store.promoteValidatedPart(emptyPart, "a.pdf", 1, "Test")
        val invalidResult = store.promoteValidatedPart(invalidPart, "b.pdf", 1, "Test")

        assertThat((emptyResult as QuireResult.Failure).error)
            .isInstanceOf(PdfError.OutputValidationFailed::class.java)
        assertThat((invalidResult as QuireResult.Failure).error)
            .isInstanceOf(PdfError.OutputValidationFailed::class.java)
        assertThat(store.listPendingOutputs()).isEmpty()
    }

    @Test
    fun exportPendingToUri_midStreamFailureRetainsPendingForRetry_thenSuccessDeletesPending() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val destinationUri = Uri.parse("content://com.quire.pdf.test.saf/document/dest-1")
        val pdfBytes = sampleValidPdfBytes(extraPaddingBytes = 150_000)

        var failMidWrite = true
        val deletedDestinations = mutableListOf<Uri>()
        val exportedBuffer = ByteArrayOutputStream()

        val store = DefaultStagingAndPendingStore(
            context = context,
            dispatchers = TestQuireDispatchers(dispatcher),
            clockMs = { 1_750_000_000_000L },
            outputStreamOpener = {
                if (failMidWrite) {
                    object : OutputStream() {
                        private var written = 0
                        override fun write(b: Int) {
                            written++
                            if (written > 65_536) throw IOException("Simulated SAF write failure")
                        }

                        override fun write(b: ByteArray, off: Int, len: Int) {
                            written += len
                            if (written > 65_536) throw IOException("Simulated SAF write failure")
                        }
                    }
                } else {
                    exportedBuffer
                }
            },
            destinationDeleter = { uri ->
                deletedDestinations.add(uri)
                true
            },
        )

        val part = store.allocatePartFile("export")
        part.writeBytes(pdfBytes)
        val pending = (store.promoteValidatedPart(part, "Final.pdf", 2, "Merge") as QuireResult.Success).data

        // 1. Mid-stream write failure: must attempt partial delete and RETAIN pending output.
        val failedExport = store.exportPendingToUri(pending.id, destinationUri)
        assertThat(failedExport).isEqualTo(QuireResult.Failure(PdfError.DestinationWriteFailed))
        assertThat(deletedDestinations).containsExactly(destinationUri)
        assertThat(store.listPendingOutputs()).containsExactly(pending)
        assertThat(store.openPendingFileForRead(pending.id)).isNotNull()

        // 2. Retry export succeeds: streams full bytes, emits progress, then deletes pending copy.
        failMidWrite = false
        val progress = mutableListOf<PdfOperationProgress>()
        val retryExport = store.exportPendingToUri(pending.id, destinationUri) { progress.add(it) }

        assertThat(retryExport).isEqualTo(QuireResult.Success(pdfBytes.size.toLong()))
        assertThat(exportedBuffer.toByteArray()).isEqualTo(pdfBytes)
        assertThat(progress).isNotEmpty()
        assertThat(progress.all { it.stage == PdfOperationStage.EXPORTING }).isTrue()
        assertThat(progress.last().completed).isEqualTo(pdfBytes.size.toLong())
        assertThat(progress.last().total).isEqualTo(pdfBytes.size.toLong())

        assertThat(store.listPendingOutputs()).isEmpty()
        assertThat(store.openPendingFileForRead(pending.id)).isNull()
    }

    @Test
    fun exportPendingToUri_cancellationMidWrite_rethrowsAndRetainsPending() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val destinationUri = Uri.parse("content://com.quire.pdf.test.saf/document/cancel-dest")
        val pdfBytes = sampleValidPdfBytes(extraPaddingBytes = 256_000)

        var job: Job? = null
        var chunksWritten = 0
        var deleteAttempted = false
        var caughtCancellation = false

        val store = DefaultStagingAndPendingStore(
            context = context,
            dispatchers = TestQuireDispatchers(dispatcher),
            clockMs = { 1_750_000_000_000L },
            outputStreamOpener = {
                object : OutputStream() {
                    override fun write(b: Int) = Unit
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        chunksWritten++
                        if (chunksWritten == 2) {
                            job?.cancel()
                        }
                    }
                }
            },
            destinationDeleter = {
                deleteAttempted = true
                true
            },
        )

        val part = store.allocatePartFile("cancel")
        part.writeBytes(pdfBytes)
        val pending = (store.promoteValidatedPart(part, "CancelExport.pdf", 1, "Split") as QuireResult.Success).data

        job = launch {
            try {
                store.exportPendingToUri(pending.id, destinationUri)
            } catch (e: CancellationException) {
                caughtCancellation = true
                throw e
            }
        }
        job.join()

        assertThat(caughtCancellation).isTrue()
        assertThat(deleteAttempted).isTrue()
        assertThat(store.listPendingOutputs()).containsExactly(pending)
    }

    @Test
    fun cleanupStartupOrphans_removesAbandonedPartsAndStaleCachesWithoutTouchingDurableOutputs() = runTest {
        val nowMs = 1_750_000_000_000L
        val store = DefaultStagingAndPendingStore(
            context = context,
            dispatchers = TestQuireDispatchers(StandardTestDispatcher(testScheduler)),
            clockMs = { nowMs },
            outputStreamOpener = { null },
            destinationDeleter = { false },
        )

        // Valid durable pending output (must survive).
        val validPart = store.allocatePartFile("valid").apply { writeBytes(sampleValidPdfBytes()) }
        val pending = (store.promoteValidatedPart(validPart, "KeepMe.pdf", 1, "Watermark") as QuireResult.Success).data

        // Abandoned .part in pending/ (must be deleted).
        val orphanPart = store.allocatePartFile("crashed").apply { writeBytes(sampleValidPdfBytes()) }

        // Stale (> 1 hour) and fresh (< 1 hour) files in scratch/ and import-spool/.
        val staleScratch = File(store.scratchDir(), "old_pdfbox.tmp").apply {
            writeBytes(ByteArray(128))
            setLastModified(nowMs - DefaultStagingAndPendingStore.STALE_CACHE_AGE_MS - 60_000L)
        }
        val freshScratch = File(store.scratchDir(), "fresh_pdfbox.tmp").apply {
            writeBytes(ByteArray(128))
            setLastModified(nowMs - 5 * 60_000L)
        }
        val staleSpool = File(store.importSpoolDir(), "old_spool.pdf").apply {
            writeBytes(ByteArray(256))
            setLastModified(nowMs - DefaultStagingAndPendingStore.STALE_CACHE_AGE_MS - 120_000L)
        }
        val freshSpool = File(store.importSpoolDir(), "fresh_spool.pdf").apply {
            writeBytes(ByteArray(256))
            setLastModified(nowMs - 2 * 60_000L)
        }

        // Persistent signature asset (must survive).
        val signatureFile = File(store.signaturesDir(), "sig_1.png").apply { writeBytes(ByteArray(64)) }

        val deletedCount = store.cleanupStartupOrphans()

        assertThat(deletedCount).isEqualTo(3)
        assertThat(orphanPart.exists()).isFalse()
        assertThat(staleScratch.exists()).isFalse()
        assertThat(staleSpool.exists()).isFalse()

        assertThat(freshScratch.exists()).isTrue()
        assertThat(freshSpool.exists()).isTrue()
        assertThat(signatureFile.exists()).isTrue()
        assertThat(store.listPendingOutputs()).containsExactly(pending)
        assertThat(store.openPendingFileForRead(pending.id)).isNotNull()
    }

    @Test
    fun disposableCaches_calculateAndClearOnlyCacheDirsPreservingDurablePendingAndSignatures() = runTest {
        val store = DefaultStagingAndPendingStore(
            context = context,
            dispatchers = TestQuireDispatchers(StandardTestDispatcher(testScheduler)),
        )

        val scratchFile = File(store.scratchDir(), "a.tmp").apply { writeBytes(ByteArray(100)) }
        val spoolFile = File(store.importSpoolDir(), "b.pdf").apply { writeBytes(ByteArray(250)) }
        val thumbFile = File(store.thumbnailsDir(), "c.webp").apply { writeBytes(ByteArray(150)) }

        val part = store.allocatePartFile("durable").apply { writeBytes(sampleValidPdfBytes(extraPaddingBytes = 500)) }
        val pending = (store.promoteValidatedPart(part, "Durable.pdf", 3, "Sign") as QuireResult.Success).data
        val signatureFile = File(store.signaturesDir(), "my_sig.png").apply { writeBytes(ByteArray(300)) }

        assertThat(store.calculateDisposableCacheBytes()).isEqualTo(500L)

        val freed = store.clearDisposableCaches()

        assertThat(freed).isEqualTo(500L)
        assertThat(store.calculateDisposableCacheBytes()).isEqualTo(0L)
        assertThat(scratchFile.exists()).isFalse()
        assertThat(spoolFile.exists()).isFalse()
        assertThat(thumbFile.exists()).isFalse()

        // Durable classes MUST remain untouched.
        assertThat(signatureFile.exists()).isTrue()
        assertThat(store.listPendingOutputs()).containsExactly(pending)
        assertThat(store.openPendingFileForRead(pending.id)).isNotNull()
    }

    @Test
    fun discardPending_removesPdfAndSidecarMetadata() = runTest {
        val store = DefaultStagingAndPendingStore(
            context = context,
            dispatchers = TestQuireDispatchers(StandardTestDispatcher(testScheduler)),
        )

        val part = store.allocatePartFile("discard").apply { writeBytes(sampleValidPdfBytes()) }
        val pending = (store.promoteValidatedPart(part, "Discard.pdf", 1, "Encrypt") as QuireResult.Success).data
        assertThat(store.listPendingOutputs()).hasSize(1)

        store.discardPending(pending.id)

        assertThat(store.listPendingOutputs()).isEmpty()
        assertThat(store.openPendingFileForRead(pending.id)).isNull()
    }

    @Test
    fun commonModuleFactory_wiresAllCoreCommonDependencies() {
        val deps = CommonModuleFactory.create(context)

        assertThat(deps.dispatchers).isInstanceOf(DefaultQuireDispatchers::class.java)
        assertThat(deps.safUriHelper).isInstanceOf(DefaultSafUriHelper::class.java)
        assertThat(deps.stagingAndPendingStore).isInstanceOf(DefaultStagingAndPendingStore::class.java)
        assertThat(deps.pdfSourceResolver).isInstanceOf(DefaultPdfSourceResolver::class.java)
    }
}
