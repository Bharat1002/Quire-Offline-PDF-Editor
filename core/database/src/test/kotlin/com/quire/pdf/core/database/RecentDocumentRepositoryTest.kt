package com.quire.pdf.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.DocumentAccessState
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
class RecentDocumentRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: QuireDatabase
    private lateinit var stagingStore: FakeStagingAndPendingStore
    private lateinit var recentRepository: RoomRecentDocumentRepository
    private lateinit var bookmarkRepository: RoomBookmarkRepository
    private val clock = AtomicLong(1_000L)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, QuireDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        stagingStore = FakeStagingAndPendingStore(tempFolder.newFolder("staging"))
        val dispatchers = TestIoDispatchers()
        recentRepository = RoomRecentDocumentRepository(
            database = database,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
            clockEpochMs = { clock.getAndAdd(1_000L) },
        )
        bookmarkRepository = RoomBookmarkRepository(
            database = database,
            dispatchers = dispatchers,
            clockEpochMs = { clock.getAndAdd(1_000L) },
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun upsertOpenedDocument_preservesFavoriteAndLastReadPageWhenPageCountUnchangedOrLarger() = runBlocking {
        val uri = "content://com.quire.test/doc/annual.pdf"

        recentRepository.upsertOpenedDocument(
            uriString = uri,
            displayName = "Annual Report.pdf",
            fileSizeBytes = 2048L,
            pageCount = 10,
            accessState = DocumentAccessState.PERSISTENT_READ_WRITE,
            thumbnailKey = "thumb_1.jpg",
            sourceVersionHint = "v1",
        )
        recentRepository.setFavorite(uri, true)
        recentRepository.updateLastReadPage(uri, pageIndex = 6, pageCount = 10)

        // Reopen with larger page count and updated display name
        recentRepository.upsertOpenedDocument(
            uriString = uri,
            displayName = "Annual Report Rev2.pdf",
            fileSizeBytes = 4096L,
            pageCount = 14,
            accessState = DocumentAccessState.PERSISTENT_READ_ONLY,
        )

        val updated = recentRepository.getByUri(uri)
        assertThat(updated).isNotNull()
        assertThat(updated!!.displayName).isEqualTo("Annual Report Rev2.pdf")
        assertThat(updated.isFavorite).isTrue()
        assertThat(updated.lastReadPageIndex).isEqualTo(6)
        assertThat(updated.pageCount).isEqualTo(14)
        assertThat(updated.thumbnailKey).isEqualTo("thumb_1.jpg")
        assertThat(updated.sourceVersionHint).isEqualTo("v1")
        assertThat(updated.accessState).isEqualTo(DocumentAccessState.PERSISTENT_READ_ONLY)
    }

    @Test
    fun upsertOpenedDocument_clampsLastReadPageOnlyWhenPageCountShrinks() = runBlocking {
        val uri = "content://com.quire.test/doc/shrink.pdf"

        recentRepository.upsertOpenedDocument(
            uriString = uri,
            displayName = "Draft.pdf",
            fileSizeBytes = 1024L,
            pageCount = 12,
            accessState = DocumentAccessState.PERSISTENT_READ_WRITE,
        )
        recentRepository.updateLastReadPage(uri, pageIndex = 9, pageCount = 12)

        // Document shrank to 4 pages -> lastReadPageIndex must clamp to 3 (0-based)
        recentRepository.upsertOpenedDocument(
            uriString = uri,
            displayName = "Draft.pdf",
            fileSizeBytes = 512L,
            pageCount = 4,
            accessState = DocumentAccessState.PERSISTENT_READ_WRITE,
        )

        val updated = recentRepository.getByUri(uri)
        assertThat(updated).isNotNull()
        assertThat(updated!!.lastReadPageIndex).isEqualTo(3)
        assertThat(updated.pageCount).isEqualTo(4)
    }

    @Test
    fun updateLastReadPage_clampsNegativeAndOutOfBoundsIndices() = runBlocking {
        val uri = "content://com.quire.test/doc/bounds.pdf"
        recentRepository.upsertOpenedDocument(
            uriString = uri,
            displayName = "Bounds.pdf",
            fileSizeBytes = 500L,
            pageCount = 5,
            accessState = DocumentAccessState.PERSISTENT_READ_ONLY,
        )

        recentRepository.updateLastReadPage(uri, pageIndex = 99, pageCount = null)
        assertThat(recentRepository.getByUri(uri)!!.lastReadPageIndex).isEqualTo(4)

        recentRepository.updateLastReadPage(uri, pageIndex = -3, pageCount = null)
        assertThat(recentRepository.getByUri(uri)!!.lastReadPageIndex).isEqualTo(0)
    }

    @Test
    fun observeRecents_sortsDescendingAndFiltersByQueryAndFavorites() = runBlocking {
        val uriA = "content://com.quire.test/doc/a"
        val uriB = "content://com.quire.test/doc/b"
        val uriC = "content://com.quire.test/doc/c"

        recentRepository.upsertOpenedDocument(
            uriString = uriA,
            displayName = "Invoice_2026_100%.pdf",
            fileSizeBytes = 100L,
            pageCount = 2,
            accessState = DocumentAccessState.PERSISTENT_READ_ONLY,
        )
        recentRepository.upsertOpenedDocument(
            uriString = uriB,
            displayName = "Notes.pdf",
            fileSizeBytes = 200L,
            pageCount = 3,
            accessState = DocumentAccessState.PERSISTENT_READ_ONLY,
        )
        recentRepository.upsertOpenedDocument(
            uriString = uriC,
            displayName = "INVOICE Summary.pdf",
            fileSizeBytes = 300L,
            pageCount = 4,
            accessState = DocumentAccessState.PERSISTENT_READ_ONLY,
        )
        recentRepository.setFavorite(uriA, true)

        // All recents ordered by lastOpenedEpochMs DESC
        recentRepository.observeRecents().test {
            val all = awaitItem()
            assertThat(all.map { it.uriString }).containsExactly(uriC, uriB, uriA).inOrder()
            cancelAndIgnoreRemainingEvents()
        }

        // Case-insensitive search
        recentRepository.observeRecents(query = "invoice").test {
            val matched = awaitItem()
            assertThat(matched.map { it.uriString }).containsExactly(uriC, uriA).inOrder()
            cancelAndIgnoreRemainingEvents()
        }

        // SQL LIKE wildcards (% and _) are escaped literally
        recentRepository.observeRecents(query = "100%").test {
            val matched = awaitItem()
            assertThat(matched.map { it.uriString }).containsExactly(uriA)
            cancelAndIgnoreRemainingEvents()
        }

        // Favorites-only filter reacts to favorite toggle
        recentRepository.observeRecents(favoritesOnly = true).test {
            val initialFavs = awaitItem()
            assertThat(initialFavs.map { it.uriString }).containsExactly(uriA)

            recentRepository.setFavorite(uriC, true)
            val updatedFavs = awaitItem()
            assertThat(updatedFavs.map { it.uriString }).containsExactly(uriC, uriA).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun markAccessState_updatesStateWithoutErasingHistory() = runBlocking {
        val uri = "content://com.quire.test/doc/revoked"
        recentRepository.upsertOpenedDocument(
            uriString = uri,
            displayName = "Contract.pdf",
            fileSizeBytes = 777L,
            pageCount = 8,
            accessState = DocumentAccessState.PERSISTENT_READ_WRITE,
        )
        recentRepository.setFavorite(uri, true)
        recentRepository.updateLastReadPage(uri, pageIndex = 5, pageCount = 8)

        recentRepository.markAccessState(uri, DocumentAccessState.UNAVAILABLE)

        val record = recentRepository.getByUri(uri)
        assertThat(record).isNotNull()
        assertThat(record!!.accessState).isEqualTo(DocumentAccessState.UNAVAILABLE)
        assertThat(record.isFavorite).isTrue()
        assertThat(record.lastReadPageIndex).isEqualTo(5)
    }

    @Test
    fun remove_deletesRecentBookmarksAndDisposableThumbnailWithoutTouchingExternalPdf() = runBlocking {
        val externalPdf = tempFolder.newFile("external_user_document.pdf").apply {
            writeText("%PDF-1.7 fake external content")
        }
        val uri = externalPdf.toURI().toString()
        val thumbFile = File(stagingStore.thumbnailsDir(), "cover_123.png").apply {
            writeBytes(validPngBytes())
        }
        val otherUri = "content://com.quire.test/doc/other"

        recentRepository.upsertOpenedDocument(
            uriString = uri,
            displayName = "External.pdf",
            fileSizeBytes = externalPdf.length(),
            pageCount = 3,
            accessState = DocumentAccessState.PERSISTENT_READ_ONLY,
            thumbnailKey = thumbFile.name,
        )
        bookmarkRepository.toggleBookmark(uri, pageIndex = 0, defaultLabel = "Cover")
        bookmarkRepository.toggleBookmark(uri, pageIndex = 2, defaultLabel = "End")
        bookmarkRepository.toggleBookmark(otherUri, pageIndex = 0, defaultLabel = "Other Doc")

        recentRepository.remove(uri)

        assertThat(recentRepository.getByUri(uri)).isNull()
        assertThat(thumbFile.exists()).isFalse()
        // External PDF MUST remain untouched!
        assertThat(externalPdf.exists()).isTrue()
        assertThat(externalPdf.readText()).isEqualTo("%PDF-1.7 fake external content")

        bookmarkRepository.observeBookmarks(uri).test {
            assertThat(awaitItem()).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
        bookmarkRepository.observeBookmarks(otherUri).test {
            assertThat(awaitItem()).hasSize(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun remove_ignoresPathTraversalThumbnailKey() = runBlocking {
        val protectedFile = tempFolder.newFile("protected.txt").apply {
            writeText("do not delete")
        }
        val uri = "content://com.quire.test/doc/traversal"
        recentRepository.upsertOpenedDocument(
            uriString = uri,
            displayName = "Traversal.pdf",
            fileSizeBytes = 100L,
            pageCount = 1,
            accessState = DocumentAccessState.TEMPORARY,
            thumbnailKey = "../../${protectedFile.name}",
        )

        recentRepository.remove(uri)

        assertThat(recentRepository.getByUri(uri)).isNull()
        assertThat(protectedFile.exists()).isTrue()
    }
}
