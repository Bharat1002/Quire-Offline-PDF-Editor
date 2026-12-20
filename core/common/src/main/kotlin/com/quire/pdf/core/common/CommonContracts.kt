package com.quire.pdf.core.common

import android.net.Uri
import android.os.ParcelFileDescriptor
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import kotlinx.coroutines.CoroutineDispatcher
import java.io.Closeable
import java.io.File

interface QuireDispatchers {
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
    val main: CoroutineDispatcher
}

data class UriAccess(
    val canRead: Boolean,
    val canWrite: Boolean,
    val hasPersistedReadGrant: Boolean,
    val hasPersistedWriteGrant: Boolean,
    val isTemporaryGrant: Boolean,
)

interface SafUriHelper {
    fun inspectAndPersistIfGranted(uri: Uri, intentFlags: Int): UriAccess
    fun inspectAccess(uri: Uri): UriAccess
    fun queryDisplayName(uri: Uri): String
    fun queryFileSizeBytes(uri: Uri): Long?
    fun queryVersionHint(uri: Uri): String?
}

/** Opaque seekable read handle owned by the engine session. */
interface ResolvedPdfSource : Closeable {
    val sourceUri: Uri
    val displayName: String
    val byteSize: Long?
    val isSpooledCopy: Boolean
    fun openSeekableDescriptor(): ParcelFileDescriptor
}

interface PdfSourceResolver {
    suspend fun resolveSeekable(
        uri: Uri,
        onProgress: (PdfOperationProgress) -> Unit = {},
    ): QuireResult<ResolvedPdfSource>
}

/** Owns the 3-class local directories and durable pending-output lifecycle. */
interface StagingAndPendingStore {
    fun scratchDir(): File
    fun thumbnailsDir(): File
    fun signaturesDir(): File
    fun allocatePartFile(prefix: String = "quire"): File

    suspend fun promoteValidatedPart(
        partFile: File,
        suggestedFileName: String,
        pageCount: Int,
        operationLabel: String,
        warnings: List<String> = emptyList(),
    ): QuireResult<PendingPdfOutput>

    suspend fun listPendingOutputs(): List<PendingPdfOutput>

    suspend fun openPendingFileForRead(pendingId: String): File?

    suspend fun exportPendingToUri(
        pendingId: String,
        destinationUri: Uri,
        onProgress: (PdfOperationProgress) -> Unit = {},
    ): QuireResult<Long>

    suspend fun discardPending(pendingId: String)

    suspend fun cleanupStartupOrphans(): Int

    suspend fun calculateDisposableCacheBytes(): Long

    suspend fun clearDisposableCaches(): Long
}
