package com.quire.pdf.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BookmarkRepositoryTest {

    private lateinit var database: QuireDatabase
    private lateinit var repository: RoomBookmarkRepository
    private val clock = AtomicLong(10_000L)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, QuireDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = RoomBookmarkRepository(
            database = database,
            dispatchers = TestIoDispatchers(),
            clockEpochMs = { clock.getAndAdd(500L) },
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun toggleBookmark_addsAndRemovesTransactionallyAndOrdersByPageAscending() = runBlocking {
        val docUri = "content://com.quire.test/doc/book.pdf"

        repository.observeBookmarks(docUri).test {
            assertThat(awaitItem()).isEmpty()

            val addedPage4 = repository.toggleBookmark(docUri, pageIndex = 4, defaultLabel = "Chapter 2")
            assertThat(addedPage4).isTrue()
            val afterFirst = awaitItem()
            assertThat(afterFirst.map { it.pageIndex to it.label }).containsExactly(4 to "Chapter 2")

            val addedPage1 = repository.toggleBookmark(docUri, pageIndex = 1, defaultLabel = "   ")
            assertThat(addedPage1).isTrue()
            val afterSecond = awaitItem()
            // Sorted ASC by pageIndex; blank label defaults to 1-based "Page 2"
            assertThat(afterSecond.map { it.pageIndex to it.label })
                .containsExactly(1 to "Page 2", 4 to "Chapter 2")
                .inOrder()

            val removedPage4 = repository.toggleBookmark(docUri, pageIndex = 4, defaultLabel = "Ignored")
            assertThat(removedPage4).isFalse()
            val afterToggleOff = awaitItem()
            assertThat(afterToggleOff.map { it.pageIndex }).containsExactly(1)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun uniqueCompositeIndex_preventsDuplicateDocumentPageBookmark() = runBlocking {
        val docUri = "content://com.quire.test/doc/unique.pdf"
        val dao = database.bookmarkDao()

        dao.insert(
            BookmarkEntity(
                documentUri = docUri,
                pageIndex = 2,
                label = "First",
                createdEpochMs = 1_000L,
            ),
        )

        var threwConstraint = false
        try {
            dao.insert(
                BookmarkEntity(
                    documentUri = docUri,
                    pageIndex = 2,
                    label = "Duplicate",
                    createdEpochMs = 2_000L,
                ),
            )
        } catch (_: SQLiteConstraintException) {
            threwConstraint = true
        }
        assertThat(threwConstraint).isTrue()
    }

    @Test
    fun deleteBookmark_removesOnlyTargetedId() = runBlocking {
        val docUri = "content://com.quire.test/doc/delete.pdf"
        repository.toggleBookmark(docUri, pageIndex = 0, defaultLabel = "A")
        repository.toggleBookmark(docUri, pageIndex = 1, defaultLabel = "B")

        repository.observeBookmarks(docUri).test {
            val initial = awaitItem()
            assertThat(initial).hasSize(2)

            repository.deleteBookmark(initial.first().id)
            val remaining = awaitItem()
            assertThat(remaining.map { it.pageIndex }).containsExactly(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun remapBookmarksForDocument_handlesSwapsAndDeletionsAtomicallyWithoutTouchingOtherDocs() = runBlocking {
        val docUri = "content://com.quire.test/doc/reorg.pdf"
        val otherUri = "content://com.quire.test/doc/other.pdf"

        repository.toggleBookmark(docUri, pageIndex = 0, defaultLabel = "Intro")
        repository.toggleBookmark(docUri, pageIndex = 1, defaultLabel = "Deleted Page")
        repository.toggleBookmark(docUri, pageIndex = 2, defaultLabel = "Conclusion")
        repository.toggleBookmark(docUri, pageIndex = 4, defaultLabel = "Appendix")
        repository.toggleBookmark(otherUri, pageIndex = 0, defaultLabel = "Other Intro")

        // Swap 0 <-> 2 (tests no unique constraint collision), delete 1, leave 4 unmentioned
        repository.remapBookmarksForDocument(
            documentUri = docUri,
            oldToNewPageMap = mapOf(
                0 to 2,
                1 to null,
                2 to 0,
            ),
        )

        repository.observeBookmarks(docUri).test {
            val remapped = awaitItem()
            assertThat(remapped.map { it.pageIndex to it.label })
                .containsExactly(
                    0 to "Conclusion",
                    2 to "Intro",
                    4 to "Appendix",
                )
                .inOrder()
            cancelAndIgnoreRemainingEvents()
        }

        // Other document untouched
        repository.observeBookmarks(otherUri).test {
            val other = awaitItem()
            assertThat(other.map { it.pageIndex to it.label }).containsExactly(0 to "Other Intro")
            cancelAndIgnoreRemainingEvents()
        }
    }
}
