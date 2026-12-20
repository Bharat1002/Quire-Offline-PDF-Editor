package com.quire.pdf.core.common

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Lightweight JSON sidecar persisted alongside each durable pending output
 * (`noBackupFilesDir/pending/<pendingId>.meta.json`).
 */
@Serializable
internal data class PendingMetadataDto(
    val id: String,
    val suggestedFileName: String,
    val byteSize: Long,
    val pageCount: Int,
    val createdEpochMs: Long,
    val operationLabel: String,
    val warnings: List<String> = emptyList(),
) {
    fun toDomain(): PendingPdfOutput = PendingPdfOutput(
        id = id,
        suggestedFileName = suggestedFileName,
        byteSize = byteSize,
        pageCount = pageCount,
        createdEpochMs = createdEpochMs,
        operationLabel = operationLabel,
        warnings = warnings,
    )
}

/**
 * Enforces Quire's 3-class local storage separation (ADR-004, ADR-005):
 * - Disposable caches (`cacheDir/scratch/`, `cacheDir/import-spool/`, `cacheDir/thumbnails/`)
 * - Durable pending outputs (`noBackupFilesDir/pending/`, non-cache-evictable, non-cloud-backed)
 * - Persistent user assets (`filesDir/signatures/`)
 */
class DefaultStagingAndPendingStore internal constructor(
    private val context: Context,
    private val dispatchers: QuireDispatchers,
    private val clockMs: () -> Long,
    private val outputStreamOpener: (Uri) -> OutputStream?,
    private val destinationDeleter: (Uri) -> Boolean,
) : StagingAndPendingStore {

    constructor(
        context: Context,
        dispatchers: QuireDispatchers,
    ) : this(
        context = context,
        dispatchers = dispatchers,
        clockMs = System::currentTimeMillis,
        outputStreamOpener = { uri -> context.contentResolver.openOutputStream(uri, "w") },
        destinationDeleter = { uri -> deleteSafDestinationBestEffort(context, uri) },
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun scratchDir(): File = ensureDir(File(context.cacheDir, SCRATCH_DIR_NAME))

    internal fun importSpoolDir(): File = ensureDir(File(context.cacheDir, IMPORT_SPOOL_DIR_NAME))

    override fun thumbnailsDir(): File = ensureDir(File(context.cacheDir, THUMBNAILS_DIR_NAME))

    override fun signaturesDir(): File = ensureDir(File(context.filesDir, SIGNATURES_DIR_NAME))

    private fun pendingDir(): File = ensureDir(File(context.noBackupFilesDir, PENDING_DIR_NAME))

    override fun allocatePartFile(prefix: String): File {
        val safePrefix = prefix
            .filter { it.isLetterOrDigit() || it == '_' || it == '-' }
            .take(MAX_PREFIX_LENGTH)
            .ifEmpty { DEFAULT_PART_PREFIX }
        val fileName = "${safePrefix}_${UUID.randomUUID()}$PART_EXTENSION"
        return File(pendingDir(), fileName)
    }

    override suspend fun promoteValidatedPart(
        partFile: File,
        suggestedFileName: String,
        pageCount: Int,
        operationLabel: String,
        warnings: List<String>,
    ): QuireResult<PendingPdfOutput> = withContext(dispatchers.io) {
        currentCoroutineContext().ensureActive()

        if (!partFile.exists() || !partFile.isFile) {
            return@withContext QuireResult.Failure(
                PdfError.OutputValidationFailed("Staged PDF part file does not exist"),
            )
        }
        if (pageCount < 0) {
            return@withContext QuireResult.Failure(
                PdfError.OutputValidationFailed("Invalid page count for staged PDF"),
            )
        }

        val byteSize = partFile.length()
        if (byteSize < PDF_HEADER_BYTES.size) {
            return@withContext QuireResult.Failure(
                PdfError.OutputValidationFailed("Staged PDF file is empty or truncated"),
            )
        }

        val hasPdfHeader = try {
            hasValidPdfHeader(partFile)
        } catch (_: IOException) {
            return@withContext QuireResult.Failure(
                PdfError.OutputValidationFailed("Unable to read staged PDF header"),
            )
        }
        if (!hasPdfHeader) {
            return@withContext QuireResult.Failure(
                PdfError.OutputValidationFailed("Staged output does not start with %PDF- header"),
            )
        }

        val pendingId = UUID.randomUUID().toString()
        val pendingRoot = pendingDir()
        val targetPdf = File(pendingRoot, "$pendingId$PDF_EXTENSION")
        val metaTemp = File(pendingRoot, "$pendingId$META_TEMP_EXTENSION")
        val metaFile = File(pendingRoot, "$pendingId$META_EXTENSION")

        try {
            moveAtomicallyOrReplace(partFile, targetPdf)
        } catch (_: IOException) {
            return@withContext QuireResult.Failure(
                PdfError.OutputValidationFailed("Failed to promote staged PDF to durable storage"),
            )
        }

        val metadata = PendingMetadataDto(
            id = pendingId,
            suggestedFileName = sanitizeSuggestedFileName(suggestedFileName),
            byteSize = byteSize,
            pageCount = pageCount,
            createdEpochMs = clockMs(),
            operationLabel = operationLabel.ifBlank { DEFAULT_OPERATION_LABEL },
            warnings = warnings,
        )

        try {
            val encoded = json.encodeToString(PendingMetadataDto.serializer(), metadata)
            metaTemp.writeText(encoded, Charsets.UTF_8)
            moveAtomicallyOrReplace(metaTemp, metaFile)
        } catch (e: CancellationException) {
            metaTemp.delete()
            metaFile.delete()
            targetPdf.delete()
            throw e
        } catch (_: IOException) {
            metaTemp.delete()
            metaFile.delete()
            targetPdf.delete()
            return@withContext QuireResult.Failure(
                PdfError.OutputValidationFailed("Failed to persist pending output metadata"),
            )
        }

        QuireResult.Success(data = metadata.toDomain(), warnings = warnings)
    }

    override suspend fun listPendingOutputs(): List<PendingPdfOutput> = withContext(dispatchers.io) {
        val dir = pendingDir()
        val metaFiles = dir.listFiles { file ->
            file.isFile && file.name.endsWith(META_EXTENSION)
        } ?: return@withContext emptyList()

        val results = mutableListOf<PendingPdfOutput>()
        for (metaFile in metaFiles) {
            currentCoroutineContext().ensureActive()
            val dto = try {
                json.decodeFromString(
                    PendingMetadataDto.serializer(),
                    metaFile.readText(Charsets.UTF_8),
                )
            } catch (_: Exception) {
                null
            } ?: continue

            if (!isSafePendingId(dto.id)) continue
            val pdfFile = File(dir, "${dto.id}$PDF_EXTENSION")
            if (pdfFile.exists() && pdfFile.isFile && pdfFile.length() > 0L) {
                results.add(dto.toDomain())
            }
        }
        results.sortedByDescending { it.createdEpochMs }
    }

    override suspend fun openPendingFileForRead(pendingId: String): File? = withContext(dispatchers.io) {
        resolvePendingPdfFile(pendingId)
    }

    private fun resolvePendingPdfFile(pendingId: String): File? {
        if (!isSafePendingId(pendingId)) return null
        val dir = pendingDir()
        val candidate = File(dir, "$pendingId$PDF_EXTENSION")
        val withinPendingDir = try {
            candidate.canonicalFile.parentFile == dir.canonicalFile
        } catch (_: IOException) {
            false
        }
        if (!withinPendingDir) return null
        return candidate.takeIf { it.exists() && it.isFile && it.canRead() }
    }

    override suspend fun exportPendingToUri(
        pendingId: String,
        destinationUri: Uri,
        onProgress: (PdfOperationProgress) -> Unit,
    ): QuireResult<Long> = withContext(dispatchers.io) {
        currentCoroutineContext().ensureActive()

        val pendingPdf = resolvePendingPdfFile(pendingId)
            ?: return@withContext QuireResult.Failure(PdfError.FileNotFound())
        val totalBytes = pendingPdf.length()

        val outputStream = try {
            outputStreamOpener(destinationUri)
        } catch (_: SecurityException) {
            return@withContext QuireResult.Failure(PdfError.PermissionRevoked)
        } catch (_: FileNotFoundException) {
            return@withContext QuireResult.Failure(PdfError.DestinationUnavailable)
        } catch (_: IllegalArgumentException) {
            return@withContext QuireResult.Failure(PdfError.DestinationUnavailable)
        } catch (_: IOException) {
            return@withContext QuireResult.Failure(PdfError.DestinationUnavailable)
        } ?: return@withContext QuireResult.Failure(PdfError.DestinationUnavailable)

        var copied = 0L
        val buffer = ByteArray(STREAM_BUFFER_BYTES)

        try {
            FileInputStream(pendingPdf).use { input ->
                outputStream.use { output ->
                    onProgress(
                        PdfOperationProgress(
                            stage = PdfOperationStage.EXPORTING,
                            completed = 0L,
                            total = totalBytes,
                        ),
                    )
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val bytesRead = input.read(buffer)
                        if (bytesRead == -1) break
                        output.write(buffer, 0, bytesRead)
                        copied += bytesRead
                        onProgress(
                            PdfOperationProgress(
                                stage = PdfOperationStage.EXPORTING,
                                completed = copied,
                                total = totalBytes,
                            ),
                        )
                    }
                    output.flush()
                }
            }
        } catch (e: CancellationException) {
            // Retain pending output for retry; best-effort clean partial destination.
            destinationDeleter(destinationUri)
            throw e
        } catch (_: Throwable) {
            // Honest SAF failure handling (ADR-004): delete partial target if supported,
            // ALWAYS retain the local pending output for Retry Save / Discard.
            destinationDeleter(destinationUri)
            return@withContext QuireResult.Failure(PdfError.DestinationWriteFailed)
        }

        if (copied != totalBytes) {
            destinationDeleter(destinationUri)
            return@withContext QuireResult.Failure(PdfError.DestinationWriteFailed)
        }

        // Confirmed export completion: safe to remove the local durable pending copy.
        deletePendingArtifacts(pendingId)
        QuireResult.Success(copied)
    }

    override suspend fun discardPending(pendingId: String) = withContext(dispatchers.io) {
        if (!isSafePendingId(pendingId)) return@withContext
        deletePendingArtifacts(pendingId)
    }

    override suspend fun cleanupStartupOrphans(): Int = withContext(dispatchers.io) {
        var deletedCount = 0
        val staleCutoffMs = clockMs() - STALE_CACHE_AGE_MS

        // 1. Sweep abandoned .part / temp sidecars and mismatched orphans in pending/,
        //    strictly preserving all valid durable (<id>.pdf + <id>.meta.json) pairs.
        val pendingRoot = pendingDir()
        val pendingFiles = pendingRoot.listFiles() ?: emptyArray()
        for (file in pendingFiles) {
            currentCoroutineContext().ensureActive()
            if (!file.isFile) continue
            val name = file.name
            when {
                name.endsWith(PART_EXTENSION) || name.endsWith(META_TEMP_EXTENSION) -> {
                    if (file.delete()) deletedCount++
                }
                name.endsWith(META_EXTENSION) -> {
                    val id = name.removeSuffix(META_EXTENSION)
                    val matchingPdf = File(pendingRoot, "$id$PDF_EXTENSION")
                    if (!matchingPdf.exists() || matchingPdf.length() <= 0L) {
                        if (file.delete()) deletedCount++
                    }
                }
                name.endsWith(PDF_EXTENSION) -> {
                    val id = name.removeSuffix(PDF_EXTENSION)
                    val matchingMeta = File(pendingRoot, "$id$META_EXTENSION")
                    if (!matchingMeta.exists()) {
                        if (file.delete()) deletedCount++
                    }
                }
            }
        }

        // 2. Sweep stale (> 1 hour) files in disposable scratch/ and import-spool/ directories.
        deletedCount += deleteStaleFilesRecursive(scratchDir(), staleCutoffMs, deleteRoot = false)
        deletedCount += deleteStaleFilesRecursive(importSpoolDir(), staleCutoffMs, deleteRoot = false)

        deletedCount
    }

    override suspend fun calculateDisposableCacheBytes(): Long = withContext(dispatchers.io) {
        var total = 0L
        for (dir in disposableCacheDirs()) {
            currentCoroutineContext().ensureActive()
            total += calculateDirectoryBytes(dir)
        }
        total
    }

    override suspend fun clearDisposableCaches(): Long = withContext(dispatchers.io) {
        var freedBytes = 0L
        for (dir in disposableCacheDirs()) {
            currentCoroutineContext().ensureActive()
            freedBytes += deleteChildrenRecursive(dir)
        }
        freedBytes
    }

    private fun disposableCacheDirs(): List<File> = listOf(
        scratchDir(),
        importSpoolDir(),
        thumbnailsDir(),
    )

    private fun deletePendingArtifacts(pendingId: String) {
        val dir = pendingDir()
        File(dir, "$pendingId$PDF_EXTENSION").delete()
        File(dir, "$pendingId$META_EXTENSION").delete()
        File(dir, "$pendingId$META_TEMP_EXTENSION").delete()
    }

    private fun hasValidPdfHeader(file: File): Boolean {
        val header = ByteArray(PDF_HEADER_BYTES.size)
        FileInputStream(file).use { input ->
            var offset = 0
            while (offset < header.size) {
                val read = input.read(header, offset, header.size - offset)
                if (read == -1) return false
                offset += read
            }
        }
        return header.contentEquals(PDF_HEADER_BYTES)
    }

    private fun moveAtomicallyOrReplace(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    private suspend fun deleteStaleFilesRecursive(
        dir: File,
        staleCutoffMs: Long,
        deleteRoot: Boolean,
    ): Int {
        if (!dir.exists()) return 0
        var deleted = 0
        val children = dir.listFiles() ?: emptyArray()
        for (child in children) {
            currentCoroutineContext().ensureActive()
            if (child.isDirectory) {
                deleted += deleteStaleFilesRecursive(child, staleCutoffMs, deleteRoot = true)
            } else if (child.lastModified() < staleCutoffMs) {
                if (child.delete()) deleted++
            }
        }
        if (deleteRoot && (dir.listFiles()?.isEmpty() == true)) {
            dir.delete()
        }
        return deleted
    }

    private suspend fun calculateDirectoryBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var bytes = 0L
        val children = dir.listFiles() ?: emptyArray()
        for (child in children) {
            currentCoroutineContext().ensureActive()
            bytes += if (child.isDirectory) {
                calculateDirectoryBytes(child)
            } else {
                child.length()
            }
        }
        return bytes
    }

    private suspend fun deleteChildrenRecursive(dir: File): Long {
        if (!dir.exists()) return 0L
        var freed = 0L
        val children = dir.listFiles() ?: emptyArray()
        for (child in children) {
            currentCoroutineContext().ensureActive()
            if (child.isDirectory) {
                freed += deleteChildrenRecursive(child)
                child.delete()
            } else {
                val size = child.length()
                if (child.delete()) {
                    freed += size
                }
            }
        }
        return freed
    }

    private fun sanitizeSuggestedFileName(raw: String): String {
        val base = raw
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
            .ifEmpty { DEFAULT_SUGGESTED_FILENAME }
        return if (base.endsWith(PDF_EXTENSION, ignoreCase = true)) base else "$base$PDF_EXTENSION"
    }

    private fun isSafePendingId(pendingId: String): Boolean {
        if (pendingId.isEmpty() || pendingId.length > MAX_PENDING_ID_LENGTH) return false
        return pendingId.all { it.isLetterOrDigit() || it == '-' || it == '_' }
    }

    private fun ensureDir(dir: File): File {
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    companion object {
        internal const val SCRATCH_DIR_NAME: String = "scratch"
        internal const val IMPORT_SPOOL_DIR_NAME: String = "import-spool"
        internal const val THUMBNAILS_DIR_NAME: String = "thumbnails"
        internal const val PENDING_DIR_NAME: String = "pending"
        internal const val SIGNATURES_DIR_NAME: String = "signatures"

        internal const val STREAM_BUFFER_BYTES: Int = 64 * 1024
        internal const val STALE_CACHE_AGE_MS: Long = 60L * 60L * 1000L

        private const val PART_EXTENSION: String = ".part"
        private const val PDF_EXTENSION: String = ".pdf"
        private const val META_EXTENSION: String = ".meta.json"
        private const val META_TEMP_EXTENSION: String = ".meta.json.tmp"

        private const val DEFAULT_PART_PREFIX: String = "quire"
        private const val DEFAULT_SUGGESTED_FILENAME: String = "Quire_Document.pdf"
        private const val DEFAULT_OPERATION_LABEL: String = "PDF Export"
        private const val MAX_PREFIX_LENGTH: Int = 32
        private const val MAX_PENDING_ID_LENGTH: Int = 128

        // ASCII "%PDF-"
        private val PDF_HEADER_BYTES = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D)

        private fun deleteSafDestinationBestEffort(context: Context, destinationUri: Uri): Boolean = try {
            if (DocumentsContract.isDocumentUri(context, destinationUri)) {
                DocumentsContract.deleteDocument(context.contentResolver, destinationUri)
            } else {
                context.contentResolver.delete(destinationUri, null, null) > 0
            }
        } catch (_: Throwable) {
            // Some SAF providers do not support deleting partially written documents.
            false
        }
    }
}
