package com.quire.pdf.core.common

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.QuireResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal fun interface SeekabilityProber {
    fun isSeekable(pfd: ParcelFileDescriptor): Boolean
}

internal object DefaultSeekabilityProber : SeekabilityProber {
    override fun isSeekable(pfd: ParcelFileDescriptor): Boolean {
        val fd = pfd.fileDescriptor
        if (fd == null || !fd.valid()) return false
        return try {
            Os.lseek(fd, 0L, OsConstants.SEEK_CUR)
            pfd.statSize >= 0L
        } catch (_: ErrnoException) {
            false
        } catch (_: Throwable) {
            // Fallback when Os.lseek is unavailable in host JVM tests.
            pfd.statSize >= 0L
        }
    }
}

/**
 * Resolves any SAF content URI into a seekable [ResolvedPdfSource] suitable for Android's
 * [android.graphics.pdf.PdfRenderer] and disk-backed PDFBox processing.
 *
 * Non-seekable pipe-backed providers are streamed in 64 KB chunks into `cacheDir/import-spool/`
 * with free-space preflight, progress reporting, cooperative cancellation, and guaranteed cleanup.
 * Never buffers entire PDFs in memory.
 */
class DefaultPdfSourceResolver internal constructor(
    private val safUriHelper: SafUriHelper,
    private val dispatchers: QuireDispatchers,
    private val importSpoolDirProvider: () -> File,
    private val seekabilityProber: SeekabilityProber,
    private val availableBytesProvider: (File) -> Long,
    private val openDescriptor: (Uri) -> ParcelFileDescriptor?,
    private val openInputStream: (Uri) -> InputStream?,
    private val storageHeadroomBytes: Long = DEFAULT_STORAGE_HEADROOM_BYTES,
    private val minUnknownSizeBytes: Long = DEFAULT_MIN_UNKNOWN_SIZE_BYTES,
) : PdfSourceResolver {

    constructor(
        context: Context,
        safUriHelper: SafUriHelper,
        dispatchers: QuireDispatchers,
        importSpoolDirProvider: () -> File = {
            File(context.cacheDir, DefaultStagingAndPendingStore.IMPORT_SPOOL_DIR_NAME)
        },
    ) : this(
        safUriHelper = safUriHelper,
        dispatchers = dispatchers,
        importSpoolDirProvider = importSpoolDirProvider,
        seekabilityProber = DefaultSeekabilityProber,
        availableBytesProvider = { dir ->
            dir.mkdirs()
            StatFs(dir.absolutePath).availableBytes
        },
        openDescriptor = { uri -> context.contentResolver.openFileDescriptor(uri, "r") },
        openInputStream = { uri -> context.contentResolver.openInputStream(uri) },
    )

    override suspend fun resolveSeekable(
        uri: Uri,
        onProgress: (PdfOperationProgress) -> Unit,
    ): QuireResult<ResolvedPdfSource> = withContext(dispatchers.io) {
        currentCoroutineContext().ensureActive()

        val displayName = safUriHelper.queryDisplayName(uri)
        val reportedSize = safUriHelper.queryFileSizeBytes(uri)

        val descriptorResult = tryOpenDescriptor(uri, displayName)
        if (descriptorResult is DescriptorAttempt.Failure) {
            return@withContext QuireResult.Failure(descriptorResult.error)
        }

        val pfd = (descriptorResult as DescriptorAttempt.Opened).pfd
        if (pfd != null) {
            val isSeekable = try {
                seekabilityProber.isSeekable(pfd)
            } catch (_: Throwable) {
                false
            }
            if (isSeekable) {
                val effectiveSize = pfd.statSize.takeIf { it >= 0L } ?: reportedSize
                return@withContext QuireResult.Success(
                    DirectResolvedPdfSource(
                        sourceUri = uri,
                        displayName = displayName,
                        byteSize = effectiveSize,
                        initialDescriptor = pfd,
                        reopenDescriptor = {
                            openDescriptor(uri)
                                ?: throw FileNotFoundException("Unable to reopen PDF descriptor")
                        },
                    ),
                )
            }
        }

        // Non-seekable pipe or stream-only provider: stream via 64 KB buffer to import-spool.
        val inputStream = if (pfd != null) {
            ParcelFileDescriptor.AutoCloseInputStream(pfd)
        } else {
            try {
                openInputStream(uri)
            } catch (_: SecurityException) {
                return@withContext QuireResult.Failure(PdfError.PermissionRevoked)
            } catch (_: FileNotFoundException) {
                return@withContext QuireResult.Failure(PdfError.FileNotFound(safeDisplayName = displayName))
            } catch (_: IllegalArgumentException) {
                return@withContext QuireResult.Failure(PdfError.FileNotFound(safeDisplayName = displayName))
            } ?: return@withContext QuireResult.Failure(PdfError.FileNotFound(safeDisplayName = displayName))
        }

        spoolInputStream(
            uri = uri,
            displayName = displayName,
            reportedSize = reportedSize,
            inputStream = inputStream,
            onProgress = onProgress,
        )
    }

    private fun tryOpenDescriptor(uri: Uri, displayName: String): DescriptorAttempt = try {
        DescriptorAttempt.Opened(openDescriptor(uri))
    } catch (_: SecurityException) {
        DescriptorAttempt.Failure(PdfError.PermissionRevoked)
    } catch (_: FileNotFoundException) {
        DescriptorAttempt.Failure(PdfError.FileNotFound(safeDisplayName = displayName))
    } catch (_: IllegalArgumentException) {
        DescriptorAttempt.Failure(PdfError.FileNotFound(safeDisplayName = displayName))
    } catch (_: UnsupportedOperationException) {
        // Provider does not expose file descriptors; fall back to openInputStream.
        DescriptorAttempt.Opened(null)
    } catch (e: IOException) {
        DescriptorAttempt.Failure(
            PdfError.Unknown(
                safeMessage = "Failed to open document descriptor",
                causeType = e::class.java.simpleName,
            ),
        )
    }

    private suspend fun spoolInputStream(
        uri: Uri,
        displayName: String,
        reportedSize: Long?,
        inputStream: InputStream,
        onProgress: (PdfOperationProgress) -> Unit,
    ): QuireResult<ResolvedPdfSource> {
        val spoolDir = importSpoolDirProvider().apply { mkdirs() }
        val availableBytes = try {
            availableBytesProvider(spoolDir)
        } catch (_: Exception) {
            Long.MAX_VALUE
        }

        val requiredBytes = if (reportedSize != null && reportedSize > 0L) {
            reportedSize + storageHeadroomBytes
        } else {
            minUnknownSizeBytes
        }
        if (availableBytes < requiredBytes) {
            inputStream.closeQuietly()
            return QuireResult.Failure(
                PdfError.InsufficientStorage(
                    requiredBytes = requiredBytes,
                    availableBytes = availableBytes,
                ),
            )
        }

        val spoolFile = File(spoolDir, "${UUID.randomUUID()}.pdf")
        var copied = 0L
        var lastSpaceCheckBytes = 0L
        val buffer = ByteArray(STREAM_BUFFER_BYTES)

        try {
            inputStream.use { input ->
                FileOutputStream(spoolFile).use { output ->
                    onProgress(
                        PdfOperationProgress(
                            stage = PdfOperationStage.SPOOLING_INPUT,
                            completed = 0L,
                            total = reportedSize,
                        ),
                    )
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val bytesRead = input.read(buffer)
                        if (bytesRead == -1) break
                        output.write(buffer, 0, bytesRead)
                        copied += bytesRead

                        if (reportedSize == null &&
                            copied - lastSpaceCheckBytes >= SPACE_RECHECK_INTERVAL_BYTES
                        ) {
                            lastSpaceCheckBytes = copied
                            val remaining = try {
                                availableBytesProvider(spoolDir)
                            } catch (_: Exception) {
                                Long.MAX_VALUE
                            }
                            if (remaining < storageHeadroomBytes) {
                                throw InsufficientSpaceDuringSpoolException(
                                    requiredBytes = copied + storageHeadroomBytes,
                                    availableBytes = remaining,
                                )
                            }
                        }

                        onProgress(
                            PdfOperationProgress(
                                stage = PdfOperationStage.SPOOLING_INPUT,
                                completed = copied,
                                total = reportedSize,
                            ),
                        )
                    }
                    output.flush()
                }
            }
        } catch (e: CancellationException) {
            spoolFile.delete()
            throw e
        } catch (e: InsufficientSpaceDuringSpoolException) {
            spoolFile.delete()
            return QuireResult.Failure(
                PdfError.InsufficientStorage(
                    requiredBytes = e.requiredBytes,
                    availableBytes = e.availableBytes,
                ),
            )
        } catch (_: SecurityException) {
            spoolFile.delete()
            return QuireResult.Failure(PdfError.PermissionRevoked)
        } catch (e: IOException) {
            spoolFile.delete()
            if (isNoSpaceError(e)) {
                val remaining = try {
                    availableBytesProvider(spoolDir)
                } catch (_: Exception) {
                    null
                }
                return QuireResult.Failure(
                    PdfError.InsufficientStorage(
                        requiredBytes = reportedSize ?: (copied + storageHeadroomBytes),
                        availableBytes = remaining,
                    ),
                )
            }
            return QuireResult.Failure(
                PdfError.Unknown(
                    safeMessage = "Failed while reading streamed PDF input",
                    causeType = e::class.java.simpleName,
                ),
            )
        }

        return QuireResult.Success(
            SpooledResolvedPdfSource(
                sourceUri = uri,
                displayName = displayName,
                byteSize = copied,
                spoolFile = spoolFile,
            ),
        )
    }

    private fun isNoSpaceError(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is ErrnoException && current.errno == OsConstants.ENOSPC) {
                return true
            }
            val msg = current.message
            if (msg != null && msg.contains("ENOSPC", ignoreCase = true)) {
                return true
            }
            current = current.cause
        }
        return false
    }

    private fun InputStream.closeQuietly() {
        try {
            close()
        } catch (_: IOException) {
            // Ignore cleanup failure.
        }
    }

    private sealed interface DescriptorAttempt {
        data class Opened(val pfd: ParcelFileDescriptor?) : DescriptorAttempt
        data class Failure(val error: PdfError) : DescriptorAttempt
    }

    private class InsufficientSpaceDuringSpoolException(
        val requiredBytes: Long,
        val availableBytes: Long,
    ) : IOException("Insufficient storage while spooling PDF")

    private class DirectResolvedPdfSource(
        override val sourceUri: Uri,
        override val displayName: String,
        override val byteSize: Long?,
        initialDescriptor: ParcelFileDescriptor,
        private val reopenDescriptor: () -> ParcelFileDescriptor,
    ) : ResolvedPdfSource {
        override val isSpooledCopy: Boolean = false

        private val closed = AtomicBoolean(false)
        private val pendingInitialPfd = AtomicReference<ParcelFileDescriptor?>(initialDescriptor)

        override fun openSeekableDescriptor(): ParcelFileDescriptor {
            if (closed.get()) {
                throw IOException("ResolvedPdfSource has already been closed")
            }
            return pendingInitialPfd.getAndSet(null) ?: reopenDescriptor()
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                try {
                    pendingInitialPfd.getAndSet(null)?.close()
                } catch (_: IOException) {
                    // Ignore close error.
                }
            }
        }
    }

    private class SpooledResolvedPdfSource(
        override val sourceUri: Uri,
        override val displayName: String,
        override val byteSize: Long?,
        private val spoolFile: File,
    ) : ResolvedPdfSource {
        override val isSpooledCopy: Boolean = true

        private val closed = AtomicBoolean(false)

        override fun openSeekableDescriptor(): ParcelFileDescriptor {
            if (closed.get() || !spoolFile.exists()) {
                throw IOException("Spooled PDF source is closed or no longer available")
            }
            return ParcelFileDescriptor.open(spoolFile, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                spoolFile.delete()
            }
        }
    }

    companion object {
        internal const val STREAM_BUFFER_BYTES: Int = 64 * 1024
        internal const val DEFAULT_STORAGE_HEADROOM_BYTES: Long = 2L * 1024L * 1024L
        internal const val DEFAULT_MIN_UNKNOWN_SIZE_BYTES: Long = 4L * 1024L * 1024L
        internal const val SPACE_RECHECK_INTERVAL_BYTES: Long = 4L * 1024L * 1024L
    }
}
