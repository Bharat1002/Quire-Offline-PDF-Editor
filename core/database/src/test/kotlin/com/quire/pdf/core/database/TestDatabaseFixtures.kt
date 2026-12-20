package com.quire.pdf.core.database

import android.net.Uri
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.File

internal class TestIoDispatchers(
    override val io: CoroutineDispatcher = Dispatchers.IO,
    override val default: CoroutineDispatcher = Dispatchers.Default,
    override val main: CoroutineDispatcher = Dispatchers.Unconfined,
) : QuireDispatchers

internal class FakeStagingAndPendingStore(
    rootDir: File,
) : StagingAndPendingStore {
    private val scratch = File(rootDir, "scratch").apply { mkdirs() }
    private val thumbnails = File(rootDir, "thumbnails").apply { mkdirs() }
    private val signatures = File(rootDir, "signatures").apply { mkdirs() }

    override fun scratchDir(): File = scratch

    override fun thumbnailsDir(): File = thumbnails

    override fun signaturesDir(): File = signatures

    override fun allocatePartFile(prefix: String): File =
        File(scratch, "${prefix}_${System.nanoTime()}.part")

    override suspend fun promoteValidatedPart(
        partFile: File,
        suggestedFileName: String,
        pageCount: Int,
        operationLabel: String,
        warnings: List<String>,
    ): QuireResult<PendingPdfOutput> = throw UnsupportedOperationException("Not used in database tests")

    override suspend fun listPendingOutputs(): List<PendingPdfOutput> = emptyList()

    override suspend fun openPendingFileForRead(pendingId: String): File? = null

    override suspend fun exportPendingToUri(
        pendingId: String,
        destinationUri: Uri,
        onProgress: (PdfOperationProgress) -> Unit,
    ): QuireResult<Long> = throw UnsupportedOperationException("Not used in database tests")

    override suspend fun discardPending(pendingId: String) = Unit

    override suspend fun cleanupStartupOrphans(): Int = 0

    override suspend fun calculateDisposableCacheBytes(): Long = 0L

    override suspend fun clearDisposableCaches(): Long = 0L
}

internal fun validPngBytes(payload: ByteArray = byteArrayOf(1, 2, 3, 4)): ByteArray =
    byteArrayOf(
        0x89.toByte(),
        0x50.toByte(),
        0x4E.toByte(),
        0x47.toByte(),
        0x0D.toByte(),
        0x0A.toByte(),
        0x1A.toByte(),
        0x0A.toByte(),
    ) + payload
