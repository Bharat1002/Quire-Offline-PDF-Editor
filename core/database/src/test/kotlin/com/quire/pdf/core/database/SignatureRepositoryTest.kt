package com.quire.pdf.core.database

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.QuireResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SignatureRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: QuireDatabase
    private lateinit var stagingStore: FakeStagingAndPendingStore
    private lateinit var repository: LocalSignatureRepository
    private val clock = AtomicLong(50_000L)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, QuireDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        stagingStore = FakeStagingAndPendingStore(tempFolder.newFolder("sig_staging"))
        repository = LocalSignatureRepository(
            database = database,
            stagingStore = stagingStore,
            dispatchers = TestIoDispatchers(),
            clockEpochMs = { clock.getAndAdd(1_000L) },
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun saveSignature_writesFileAtomicallyAndInsertsMetadataRow() = runBlocking {
        val pngBytes = validPngBytes(byteArrayOf(10, 20, 30, 40, 50))

        repository.observeSignatures().test {
            assertThat(awaitItem()).isEmpty()

            val result = repository.saveSignature(
                label = "  Work Signature  ",
                pngBytes = pngBytes,
                aspectRatio = 2.5f,
            )
            assertThat(result).isInstanceOf(QuireResult.Success::class.java)
            val saved = (result as QuireResult.Success).data
            assertThat(saved.id).isGreaterThan(0L)
            assertThat(saved.label).isEqualTo("Work Signature")
            assertThat(saved.aspectRatio).isWithin(0.001f).of(2.5f)
            assertThat(saved.assetKey).endsWith(".png")
            assertThat(saved.assetKey).doesNotContain("/")
            assertThat(saved.assetKey).doesNotContain("\\")

            val observed = awaitItem()
            assertThat(observed).containsExactly(saved)

            // File exists cleanly with no leftover .tmp files
            val files = stagingStore.signaturesDir().listFiles()?.map { it.name }.orEmpty()
            assertThat(files).containsExactly(saved.assetKey)

            // Round-trip bytes match
            val loaded = repository.loadSignatureBytes(saved.assetKey)
            assertThat(loaded).isEqualTo(pngBytes)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun saveSignature_rejectsNonPngHeaderAndInvalidAspectRatioWithoutWritingFiles() = runBlocking {
        val notPng = "%PDF-1.7 not a png".toByteArray()
        val badHeaderResult = repository.saveSignature("Bad", notPng, aspectRatio = 2.0f)
        assertThat(badHeaderResult).isInstanceOf(QuireResult.Failure::class.java)
        assertThat((badHeaderResult as QuireResult.Failure).error)
            .isInstanceOf(PdfError.OutputValidationFailed::class.java)

        val badRatioResult = repository.saveSignature("Bad Ratio", validPngBytes(), aspectRatio = 0f)
        assertThat(badRatioResult).isInstanceOf(QuireResult.Failure::class.java)

        assertThat(stagingStore.signaturesDir().listFiles().orEmpty()).isEmpty()
        repository.observeSignatures().test {
            assertThat(awaitItem()).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun loadSignatureBytes_blocksPathTraversalAttempts() = runBlocking {
        val secretFile = File(stagingStore.signaturesDir().parentFile, "secret.txt").apply {
            writeText("top-secret")
        }

        assertThat(repository.loadSignatureBytes("../${secretFile.name}")).isNull()
        assertThat(repository.loadSignatureBytes("..\\${secretFile.name}")).isNull()
        assertThat(repository.loadSignatureBytes(secretFile.absolutePath)).isNull()
        assertThat(repository.loadSignatureBytes("sub/sig.png")).isNull()
        assertThat(repository.loadSignatureBytes("")).isNull()
    }

    @Test
    fun deleteSignature_removesRowPhysicalFileAndReconcilesOrphans() = runBlocking {
        val saved = (repository.saveSignature("Primary", validPngBytes(), 2.0f) as QuireResult.Success).data
        val orphanPng = File(stagingStore.signaturesDir(), "orphan_old.png").apply {
            writeBytes(validPngBytes())
        }
        val staleTmp = File(stagingStore.signaturesDir(), "crashed.png.tmp").apply {
            writeBytes(validPngBytes())
        }

        repository.deleteSignature(saved.id)

        assertThat(repository.loadSignatureBytes(saved.assetKey)).isNull()
        assertThat(orphanPng.exists()).isFalse()
        assertThat(staleTmp.exists()).isFalse()
        assertThat(stagingStore.signaturesDir().listFiles().orEmpty()).isEmpty()

        repository.observeSignatures().test {
            assertThat(awaitItem()).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun saveSignature_rollsBackFileWhenDatabaseInsertFailsLeavingNoOrphan() = runBlocking {
        val failingDao = FailingInsertSignatureDao(database.signatureDao())
        val failingRepo = LocalSignatureRepository(
            database = database,
            signatureDao = failingDao,
            stagingStore = stagingStore,
            dispatchers = TestIoDispatchers(),
            clockEpochMs = { clock.getAndAdd(1_000L) },
        )

        val result = failingRepo.saveSignature(
            label = "Should Rollback",
            pngBytes = validPngBytes(),
            aspectRatio = 1.8f,
        )

        assertThat(result).isInstanceOf(QuireResult.Failure::class.java)
        assertThat(stagingStore.signaturesDir().listFiles().orEmpty()).isEmpty()
    }

    private class FailingInsertSignatureDao(
        private val delegate: SignatureDao,
    ) : SignatureDao {
        override fun observeSignatures(): Flow<List<SignatureEntity>> = delegate.observeSignatures()
        override suspend fun getById(id: Long): SignatureEntity? = delegate.getById(id)
        override suspend fun getAllAssetKeys(): List<String> = delegate.getAllAssetKeys()
        override suspend fun insert(entity: SignatureEntity): Long {
            throw SQLiteException("Simulated DB insert failure")
        }
        override suspend fun deleteById(id: Long) = delegate.deleteById(id)
    }
}
