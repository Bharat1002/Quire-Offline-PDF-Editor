package com.quire.pdf.core.database

import androidx.room.withTransaction
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.SavedSignature
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

class LocalSignatureRepository internal constructor(
    private val database: QuireDatabase,
    private val signatureDao: SignatureDao,
    private val stagingStore: StagingAndPendingStore,
    private val dispatchers: QuireDispatchers,
    private val clockEpochMs: () -> Long,
) : SignatureRepository {

    constructor(
        database: QuireDatabase,
        stagingStore: StagingAndPendingStore,
        dispatchers: QuireDispatchers,
        clockEpochMs: () -> Long = { System.currentTimeMillis() },
    ) : this(
        database = database,
        signatureDao = database.signatureDao(),
        stagingStore = stagingStore,
        dispatchers = dispatchers,
        clockEpochMs = clockEpochMs,
    )

    private val writeMutex = Mutex()

    override fun observeSignatures(): Flow<List<SavedSignature>> =
        signatureDao.observeSignatures()
            .map { entities -> entities.map { it.toModel() } }
            .flowOn(dispatchers.io)

    override suspend fun saveSignature(
        label: String,
        pngBytes: ByteArray,
        aspectRatio: Float,
    ): QuireResult<SavedSignature> {
        if (!hasValidPngHeader(pngBytes)) {
            return QuireResult.Failure(
                PdfError.OutputValidationFailed("Signature payload is not a valid PNG image"),
            )
        }
        if (!aspectRatio.isFinite() || aspectRatio <= 0f) {
            return QuireResult.Failure(
                PdfError.OutputValidationFailed("Signature aspect ratio must be positive"),
            )
        }

        val normalizedLabel = label.trim().ifEmpty { DEFAULT_SIGNATURE_LABEL }

        return withContext(dispatchers.io) {
            writeMutex.withLock {
                val signaturesDir = stagingStore.signaturesDir()
                if (!signaturesDir.exists() && !signaturesDir.mkdirs()) {
                    return@withLock QuireResult.Failure(
                        PdfError.DestinationUnavailable,
                    )
                }

                val assetKey = "sig_${UUID.randomUUID().toString().replace("-", "")}.png"
                val finalFile = SafeAssetPath.resolveChildFile(signaturesDir, assetKey)
                    ?: return@withLock QuireResult.Failure(
                        PdfError.OutputValidationFailed("Failed to allocate safe signature asset key"),
                    )
                val tmpFile = File(signaturesDir, "$assetKey.tmp")

                try {
                    writeAtomically(
                        tmpFile = tmpFile,
                        finalFile = finalFile,
                        bytes = pngBytes,
                    )
                } catch (ce: CancellationException) {
                    cleanupFilesBestEffort(tmpFile, finalFile)
                    throw ce
                } catch (t: Throwable) {
                    cleanupFilesBestEffort(tmpFile, finalFile)
                    return@withLock QuireResult.Failure(
                        PdfError.Unknown(
                            safeMessage = "Failed to write signature image file",
                            causeType = t::class.simpleName,
                        ),
                    )
                }

                val entity = SignatureEntity(
                    label = normalizedLabel,
                    assetKey = assetKey,
                    aspectRatio = aspectRatio,
                    createdEpochMs = clockEpochMs(),
                )

                try {
                    val insertedId = signatureDao.insert(entity)
                    QuireResult.Success(entity.copy(id = insertedId).toModel())
                } catch (ce: CancellationException) {
                    cleanupFilesBestEffort(tmpFile, finalFile)
                    throw ce
                } catch (t: Throwable) {
                    cleanupFilesBestEffort(tmpFile, finalFile)
                    QuireResult.Failure(
                        PdfError.Unknown(
                            safeMessage = "Failed to save signature metadata",
                            causeType = t::class.simpleName,
                        ),
                    )
                }
            }
        }
    }

    override suspend fun loadSignatureBytes(assetKey: String): ByteArray? =
        withContext(dispatchers.io) {
            val file = SafeAssetPath.resolveChildFile(
                baseDir = stagingStore.signaturesDir(),
                assetKey = assetKey,
            ) ?: return@withContext null

            if (!file.isFile || !file.canRead()) return@withContext null
            runCatching { file.readBytes() }.getOrNull()
        }

    override suspend fun deleteSignature(id: Long) {
        withContext(dispatchers.io) {
            writeMutex.withLock {
                val deleted = database.withTransaction {
                    val existing = signatureDao.getById(id)
                    if (existing != null) {
                        signatureDao.deleteById(id)
                    }
                    existing
                }

                if (deleted != null) {
                    SafeAssetPath.resolveChildFile(
                        baseDir = stagingStore.signaturesDir(),
                        assetKey = deleted.assetKey,
                    )?.let { file ->
                        runCatching { file.delete() }
                    }
                }

                reconcileOrphanedFilesLocked()
            }
        }
    }

    private suspend fun reconcileOrphanedFilesLocked() {
        val signaturesDir = stagingStore.signaturesDir()
        val files = signaturesDir.listFiles() ?: return
        val referencedKeys = signatureDao.getAllAssetKeys().toSet()

        for (file in files) {
            if (!file.isFile) continue
            val isStaleTemp = file.name.endsWith(".tmp")
            val isOrphanAsset = file.name !in referencedKeys
            if (isStaleTemp || isOrphanAsset) {
                runCatching { file.delete() }
            }
        }
    }

    private fun writeAtomically(
        tmpFile: File,
        finalFile: File,
        bytes: ByteArray,
    ) {
        FileOutputStream(tmpFile).use { fos ->
            fos.write(bytes)
            fos.flush()
            runCatching { fos.fd.sync() }
        }

        try {
            Files.move(
                tmpFile.toPath(),
                finalFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                tmpFile.toPath(),
                finalFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    private fun cleanupFilesBestEffort(vararg files: File) {
        for (file in files) {
            if (file.exists()) {
                runCatching { file.delete() }
            }
        }
    }

    private companion object {
        const val DEFAULT_SIGNATURE_LABEL: String = "Signature"
        val PNG_MAGIC_PREFIX: ByteArray = byteArrayOf(
            0x89.toByte(),
            0x50.toByte(),
            0x4E.toByte(),
            0x47.toByte(),
        )

        fun hasValidPngHeader(bytes: ByteArray): Boolean {
            if (bytes.size < PNG_MAGIC_PREFIX.size) return false
            for (index in PNG_MAGIC_PREFIX.indices) {
                if (bytes[index] != PNG_MAGIC_PREFIX[index]) return false
            }
            return true
        }
    }
}
