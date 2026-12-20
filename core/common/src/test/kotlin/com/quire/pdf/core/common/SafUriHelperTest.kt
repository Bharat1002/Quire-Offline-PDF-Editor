package com.quire.pdf.core.common

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SafUriHelperTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var provider: TestSafProvider
    private lateinit var backingPdf: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        provider = Robolectric.buildContentProvider(TestSafProvider::class.java)
            .create(TestSafProvider.AUTHORITY)
            .get()
        backingPdf = tempFolder.newFile("sample.pdf").apply {
            writeBytes(sampleValidPdfBytes())
        }
    }

    @Test
    fun inspectAndPersistIfGranted_persistentReadWrite_persistsAndReportsWritable() {
        val uri = TestSafProvider.docUri("rw-doc")
        provider.entries[uri] = TestSafProvider.Entry(
            displayName = "Contract.pdf",
            size = backingPdf.length(),
            flags = DocumentsContract.Document.FLAG_SUPPORTS_WRITE,
            file = backingPdf,
        )

        val persisted = mutableListOf<PersistedGrant>()
        val helper = DefaultSafUriHelper(
            context = context,
            persistPermissionAction = { target, flags ->
                persisted.add(
                    PersistedGrant(
                        uri = target,
                        isRead = (flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0,
                        isWrite = (flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0,
                    ),
                )
            },
            persistedGrantsProvider = { persisted.toList() },
            liveWritePermissionChecker = { false },
        )

        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION

        val access = helper.inspectAndPersistIfGranted(uri, flags)

        assertThat(access.canRead).isTrue()
        assertThat(access.canWrite).isTrue()
        assertThat(access.hasPersistedReadGrant).isTrue()
        assertThat(access.hasPersistedWriteGrant).isTrue()
        assertThat(access.isTemporaryGrant).isFalse()
        assertThat(persisted).hasSize(1)
    }

    @Test
    fun inspectAndPersistIfGranted_readOnlyProviderFlag_neverInfersWritableFromPdfMime() {
        val uri = TestSafProvider.docUri("ro-flag-doc")
        provider.entries[uri] = TestSafProvider.Entry(
            displayName = "ReadOnly.pdf",
            size = backingPdf.length(),
            flags = 0, // Provider explicitly omits FLAG_SUPPORTS_WRITE
            file = backingPdf,
        )

        val persisted = mutableListOf<PersistedGrant>()
        val helper = DefaultSafUriHelper(
            context = context,
            persistPermissionAction = { target, flags ->
                persisted.add(
                    PersistedGrant(
                        uri = target,
                        isRead = (flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0,
                        isWrite = (flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0,
                    ),
                )
            },
            persistedGrantsProvider = { persisted.toList() },
            liveWritePermissionChecker = { true },
        )

        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION

        val access = helper.inspectAndPersistIfGranted(uri, flags)

        assertThat(access.canRead).isTrue()
        assertThat(access.canWrite).isFalse()
        assertThat(access.hasPersistedReadGrant).isTrue()
        assertThat(access.isTemporaryGrant).isFalse()
    }

    @Test
    fun inspectAndPersistIfGranted_missingPersistableFlag_doesNotCallTakePersistable() {
        val uri = TestSafProvider.docUri("temp-share")
        provider.entries[uri] = TestSafProvider.Entry(
            displayName = "Shared.pdf",
            size = backingPdf.length(),
            file = backingPdf,
        )

        var persistCalled = false
        val helper = DefaultSafUriHelper(
            context = context,
            persistPermissionAction = { _, _ -> persistCalled = true },
            persistedGrantsProvider = { emptyList() },
            liveWritePermissionChecker = { false },
        )

        val access = helper.inspectAndPersistIfGranted(
            uri = uri,
            intentFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )

        assertThat(persistCalled).isFalse()
        assertThat(access.canRead).isTrue()
        assertThat(access.canWrite).isFalse()
        assertThat(access.hasPersistedReadGrant).isFalse()
        assertThat(access.hasPersistedWriteGrant).isFalse()
        assertThat(access.isTemporaryGrant).isTrue()
    }

    @Test
    fun inspectAndPersistIfGranted_securityExceptionDuringPersist_recoversGracefully() {
        val uri = TestSafProvider.docUri("sec-ex")
        provider.entries[uri] = TestSafProvider.Entry(
            displayName = "Vault.pdf",
            size = backingPdf.length(),
            file = backingPdf,
        )

        val attemptedFlags = mutableListOf<Int>()
        val helper = DefaultSafUriHelper(
            context = context,
            persistPermissionAction = { _, flags ->
                attemptedFlags.add(flags)
                throw SecurityException("Provider forbids persistable grant")
            },
            persistedGrantsProvider = { emptyList() },
            liveWritePermissionChecker = { false },
        )

        val access = helper.inspectAndPersistIfGranted(
            uri = uri,
            intentFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
        )

        // Tried RW first, fell back to read-only attempt, then gracefully returned temporary access.
        assertThat(attemptedFlags).containsExactly(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        ).inOrder()
        assertThat(access.canRead).isTrue()
        assertThat(access.hasPersistedReadGrant).isFalse()
        assertThat(access.isTemporaryGrant).isTrue()
    }

    @Test
    fun inspectAccess_revokedProviderAccess_reportsUnavailable() {
        val uri = TestSafProvider.docUri("revoked")
        provider.entries[uri] = TestSafProvider.Entry(
            displayName = "Revoked.pdf",
            size = backingPdf.length(),
            file = backingPdf,
            throwOnOpen = { throw SecurityException("Permission revoked") },
        )

        val helper = DefaultSafUriHelper(
            context = context,
            persistPermissionAction = { _, _ -> },
            persistedGrantsProvider = { emptyList() },
            liveWritePermissionChecker = { false },
        )

        val access = helper.inspectAccess(uri)

        assertThat(access.canRead).isFalse()
        assertThat(access.canWrite).isFalse()
        assertThat(access.hasPersistedReadGrant).isFalse()
        assertThat(access.hasPersistedWriteGrant).isFalse()
        assertThat(access.isTemporaryGrant).isFalse()
    }

    @Test
    fun metadataQueries_returnDisplayNameSizeAndVersionHintSafely() {
        val uri = TestSafProvider.docUri("meta-doc")
        provider.entries[uri] = TestSafProvider.Entry(
            displayName = "Invoice_2026.pdf",
            size = 4096L,
            lastModified = 1_750_000_000_000L,
            file = backingPdf,
        )

        val helper = DefaultSafUriHelper(context)

        assertThat(helper.queryDisplayName(uri)).isEqualTo("Invoice_2026.pdf")
        assertThat(helper.queryFileSizeBytes(uri)).isEqualTo(4096L)
        assertThat(helper.queryVersionHint(uri)).isEqualTo("lm:1750000000000|sz:4096")
    }

    @Test
    fun queryVersionHint_fallsBackToSizeWhenLastModifiedColumnRejected() {
        val uri = TestSafProvider.docUri("size-only")
        provider.entries[uri] = TestSafProvider.Entry(
            displayName = "Scan.pdf",
            size = 1234L,
            rejectLastModifiedProjection = true,
            file = backingPdf,
        )

        val helper = DefaultSafUriHelper(context)

        assertThat(helper.queryVersionHint(uri)).isEqualTo("sz:1234")
    }

    @Test
    fun queryDisplayName_fallsBackToLastPathSegmentOrDefaultWhenMissing() {
        val missingUri = Uri.parse("content://${TestSafProvider.AUTHORITY}/missing/TaxReturn.pdf")
        val emptyUri = Uri.parse("content://${TestSafProvider.AUTHORITY}/")
        val helper = DefaultSafUriHelper(context)

        assertThat(helper.queryDisplayName(missingUri)).isEqualTo("TaxReturn.pdf")
        assertThat(helper.queryDisplayName(emptyUri)).isEqualTo("Document.pdf")
    }
}
