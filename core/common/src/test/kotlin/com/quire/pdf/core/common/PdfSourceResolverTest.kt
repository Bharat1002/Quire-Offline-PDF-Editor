package com.quire.pdf.core.common

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfSourceResolverTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var provider: TestSafProvider
    private lateinit var safUriHelper: SafUriHelper
    private lateinit var spoolDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        provider = Robolectric.buildContentProvider(TestSafProvider::class.java)
            .create(TestSafProvider.AUTHORITY)
            .get()
        safUriHelper = DefaultSafUriHelper(context)
        spoolDir = File(context.cacheDir, DefaultStagingAndPendingStore.IMPORT_SPOOL_DIR_NAME).apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @Test
    fun resolveSeekable_seekableProviderDescriptor_opensDirectlyWithoutSpooling() = runTest {
        val pdfBytes = sampleValidPdfBytes(extraPaddingBytes = 4096)
        val file = tempFolder.newFile("direct.pdf").apply { writeBytes(pdfBytes) }
        val uri = TestSafProvider.docUri("direct")
        provider.entries[uri] = TestSafProvider.Entry(
            displayName = "Direct.pdf",
            size = pdfBytes.size.toLong(),
            file = file,
        )

        val resolver = DefaultPdfSourceResolver(
            context = context,
            safUriHelper = safUriHelper,
            dispatchers = TestQuireDispatchers(StandardTestDispatcher(testScheduler)),
            importSpoolDirProvider = { spoolDir },
        )

        val result = resolver.resolveSeekable(uri)

        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val source = (result as QuireResult.Success).data
        source.use {
            assertThat(it.isSpooledCopy).isFalse()
            assertThat(it.displayName).isEqualTo("Direct.pdf")
            assertThat(it.byteSize).isEqualTo(pdfBytes.size.toLong())
            assertThat(spoolDir.listFiles().orEmpty()).isEmpty()

            ParcelFileDescriptor.AutoCloseInputStream(it.openSeekableDescriptor()).use { stream ->
                assertThat(stream.readBytes()).isEqualTo(pdfBytes)
            }
        }
    }

    @Test
    fun resolveSeekable_nonSeekablePipe_spoolsInChunksEmitsProgressAndDeletesOnClose() = runTest {
        val pdfBytes = sampleValidPdfBytes(extraPaddingBytes = 200_000)
        val backingFile = tempFolder.newFile("pipe_backing.pdf").apply { writeBytes(pdfBytes) }
        val uri = TestSafProvider.docUri("pipe")
        provider.entries[uri] = TestSafProvider.Entry(
            displayName = "PipeAttachment.pdf",
            size = pdfBytes.size.toLong(),
            file = backingFile,
        )

        val progressEvents = mutableListOf<PdfOperationProgress>()
        val resolver = DefaultPdfSourceResolver(
            safUriHelper = safUriHelper,
            dispatchers = TestQuireDispatchers(StandardTestDispatcher(testScheduler)),
            importSpoolDirProvider = { spoolDir },
            seekabilityProber = SeekabilityProber { false }, // Force pipe-backed path
            availableBytesProvider = { 512L * 1024L * 1024L },
            openDescriptor = { target -> context.contentResolver.openFileDescriptor(target, "r") },
            openInputStream = { ByteArrayInputStream(pdfBytes) },
        )

        val result = resolver.resolveSeekable(uri) { progressEvents.add(it) }

        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val source = (result as QuireResult.Success).data
        try {
            assertThat(source.isSpooledCopy).isTrue()
            assertThat(source.displayName).isEqualTo("PipeAttachment.pdf")
            assertThat(source.byteSize).isEqualTo(pdfBytes.size.toLong())
            assertThat(spoolDir.listFiles().orEmpty()).hasLength(1)

            assertThat(progressEvents).isNotEmpty()
            assertThat(progressEvents.all { it.stage == PdfOperationStage.SPOOLING_INPUT }).isTrue()
            assertThat(progressEvents.first().completed).isEqualTo(0L)
            assertThat(progressEvents.last().completed).isEqualTo(pdfBytes.size.toLong())
            assertThat(progressEvents.last().total).isEqualTo(pdfBytes.size.toLong())

            ParcelFileDescriptor.AutoCloseInputStream(source.openSeekableDescriptor()).use { stream ->
                assertThat(stream.readBytes()).isEqualTo(pdfBytes)
            }
        } finally {
            source.close()
        }

        // Closing a spooled source MUST delete its temporary spool file.
        assertThat(spoolDir.listFiles().orEmpty()).isEmpty()
    }

    @Test
    fun resolveSeekable_large100MbPipeInput_streamsWithFixed64KbBufferAndCleansUp() = runTest(timeout = 60.seconds) {
        val totalBytes = 100L * 1024L * 1024L
        val uri = TestSafProvider.docUri("large-pipe")
        provider.entries[uri] = TestSafProvider.Entry(
            displayName = "Large100MB.pdf",
            size = totalBytes,
        )

        var maxBufferRequested = 0
        val syntheticStream = object : InputStream() {
            private val header = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII)
            private var emitted = 0L

            override fun read(): Int {
                if (emitted >= totalBytes) return -1
                val value = if (emitted < header.size) header[emitted.toInt()].toInt() and 0xFF else 0x20
                emitted++
                return value
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len > maxBufferRequested) maxBufferRequested = len
                if (emitted >= totalBytes) return -1
                val toWrite = minOf(len.toLong(), totalBytes - emitted).toInt()
                var i = 0
                while (i < toWrite && emitted < header.size) {
                    b[off + i] = header[emitted.toInt()]
                    emitted++
                    i++
                }
                if (i < toWrite) {
                    java.util.Arrays.fill(b, off + i, off + toWrite, 0x20.toByte())
                    emitted += (toWrite - i)
                }
                return toWrite
            }
        }

        val resolver = DefaultPdfSourceResolver(
            safUriHelper = safUriHelper,
            dispatchers = TestQuireDispatchers(StandardTestDispatcher(testScheduler)),
            importSpoolDirProvider = { spoolDir },
            seekabilityProber = SeekabilityProber { false },
            availableBytesProvider = { totalBytes + 64L * 1024L * 1024L },
            openDescriptor = { null },
            openInputStream = { syntheticStream },
        )

        val result = resolver.resolveSeekable(uri)

        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val source = (result as QuireResult.Success).data
        try {
            assertThat(source.isSpooledCopy).isTrue()
            assertThat(source.byteSize).isEqualTo(totalBytes)
            assertThat(maxBufferRequested).isAtMost(DefaultPdfSourceResolver.STREAM_BUFFER_BYTES)
            val spooledFiles = spoolDir.listFiles().orEmpty()
            assertThat(spooledFiles).hasLength(1)
            assertThat(spooledFiles.first().length()).isEqualTo(totalBytes)
        } finally {
            source.close()
        }

        assertThat(spoolDir.listFiles().orEmpty()).isEmpty()
    }

    @Test
    fun resolveSeekable_cancellationMidSpool_rethrowsCancellationAndDeletesPartialFile() = runTest {
        val uri = TestSafProvider.docUri("cancel-pipe")
        provider.entries[uri] = TestSafProvider.Entry(
            displayName = "CancelMe.pdf",
            size = 10L * 1024L * 1024L,
        )

        val dispatcher = StandardTestDispatcher(testScheduler)
        var job: Job? = null
        var chunksServed = 0
        var caughtCancellation = false

        val cancellingStream = object : InputStream() {
            override fun read(): Int = 0x20
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                chunksServed++
                if (chunksServed == 3) {
                    job?.cancel()
                }
                java.util.Arrays.fill(b, off, off + len, 0x20.toByte())
                return len
            }
        }

        val resolver = DefaultPdfSourceResolver(
            safUriHelper = safUriHelper,
            dispatchers = TestQuireDispatchers(dispatcher),
            importSpoolDirProvider = { spoolDir },
            seekabilityProber = SeekabilityProber { false },
            availableBytesProvider = { 512L * 1024L * 1024L },
            openDescriptor = { null },
            openInputStream = { cancellingStream },
        )

        job = launch {
            try {
                resolver.resolveSeekable(uri)
            } catch (e: CancellationException) {
                caughtCancellation = true
                throw e
            }
        }
        job.join()

        assertThat(caughtCancellation).isTrue()
        assertThat(job.isCancelled).isTrue()
        assertThat(spoolDir.listFiles().orEmpty()).isEmpty()
    }

    @Test
    fun resolveSeekable_insufficientStorage_rejectsBeforeSpooling() = runTest {
        val uri = TestSafProvider.docUri("low-space")
        provider.entries[uri] = TestSafProvider.Entry(
            displayName = "Big.pdf",
            size = 10L * 1024L * 1024L,
        )

        val resolver = DefaultPdfSourceResolver(
            safUriHelper = safUriHelper,
            dispatchers = TestQuireDispatchers(StandardTestDispatcher(testScheduler)),
            importSpoolDirProvider = { spoolDir },
            seekabilityProber = SeekabilityProber { false },
            availableBytesProvider = { 512L },
            openDescriptor = { null },
            openInputStream = { ByteArrayInputStream(sampleValidPdfBytes()) },
        )

        val result = resolver.resolveSeekable(uri)

        assertThat(result).isInstanceOf(QuireResult.Failure::class.java)
        val error = (result as QuireResult.Failure).error
        assertThat(error).isInstanceOf(PdfError.InsufficientStorage::class.java)
        assertThat((error as PdfError.InsufficientStorage).availableBytes).isEqualTo(512L)
        assertThat(spoolDir.listFiles().orEmpty()).isEmpty()
    }

    @Test
    fun resolveSeekable_securityAndNotFoundErrors_mapToTypedPdfErrors() = runTest {
        val revokedUri = TestSafProvider.docUri("revoked-source")
        val missingUri = Uri.parse("content://${TestSafProvider.AUTHORITY}/document/missing")

        val resolver = DefaultPdfSourceResolver(
            safUriHelper = safUriHelper,
            dispatchers = TestQuireDispatchers(StandardTestDispatcher(testScheduler)),
            importSpoolDirProvider = { spoolDir },
            seekabilityProber = DefaultSeekabilityProber,
            availableBytesProvider = { 100L * 1024L * 1024L },
            openDescriptor = { uri ->
                if (uri == revokedUri) throw SecurityException("Revoked")
                throw FileNotFoundException("Missing")
            },
            openInputStream = { null },
        )

        val revokedResult = resolver.resolveSeekable(revokedUri)
        val missingResult = resolver.resolveSeekable(missingUri)

        assertThat((revokedResult as QuireResult.Failure).error).isEqualTo(PdfError.PermissionRevoked)
        assertThat((missingResult as QuireResult.Failure).error).isInstanceOf(PdfError.FileNotFound::class.java)
    }
}
