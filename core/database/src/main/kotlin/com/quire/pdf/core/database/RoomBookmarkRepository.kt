package com.quire.pdf.core.database

import androidx.room.withTransaction
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.model.PdfBookmark
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class RoomBookmarkRepository(
    private val database: QuireDatabase,
    private val dispatchers: QuireDispatchers,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) : BookmarkRepository {

    private val bookmarkDao: BookmarkDao = database.bookmarkDao()

    override fun observeBookmarks(documentUri: String): Flow<List<PdfBookmark>> =
        bookmarkDao.observeBookmarks(documentUri)
            .map { entities -> entities.map { it.toModel() } }
            .flowOn(dispatchers.io)

    override suspend fun toggleBookmark(
        documentUri: String,
        pageIndex: Int,
        defaultLabel: String,
    ): Boolean = withContext(dispatchers.io) {
        require(pageIndex >= 0) { "pageIndex must be non-negative" }
        database.withTransaction {
            val existing = bookmarkDao.getByDocumentAndPage(documentUri, pageIndex)
            if (existing != null) {
                bookmarkDao.deleteById(existing.id)
                false
            } else {
                val safeLabel = defaultLabel.trim().ifEmpty { "Page ${pageIndex + 1}" }
                bookmarkDao.insert(
                    BookmarkEntity(
                        documentUri = documentUri,
                        pageIndex = pageIndex,
                        label = safeLabel,
                        createdEpochMs = clockEpochMs(),
                    ),
                )
                true
            }
        }
    }

    override suspend fun deleteBookmark(id: Long) {
        withContext(dispatchers.io) {
            bookmarkDao.deleteById(id)
        }
    }

    override suspend fun remapBookmarksForDocument(
        documentUri: String,
        oldToNewPageMap: Map<Int, Int?>,
    ) {
        if (oldToNewPageMap.isEmpty()) return

        withContext(dispatchers.io) {
            database.withTransaction {
                val existing = bookmarkDao.getBookmarksForDocument(documentUri)
                if (existing.isEmpty()) return@withTransaction

                val remappedByNewPage = LinkedHashMap<Int, BookmarkEntity>(existing.size)

                // First pass: apply explicit page remappings (null or negative means page deleted).
                for (bookmark in existing) {
                    if (oldToNewPageMap.containsKey(bookmark.pageIndex)) {
                        val mappedPage = oldToNewPageMap[bookmark.pageIndex]
                        if (mappedPage != null && mappedPage >= 0) {
                            remappedByNewPage.putIfAbsent(
                                mappedPage,
                                bookmark.copy(pageIndex = mappedPage),
                            )
                        }
                    }
                }

                // Second pass: preserve bookmarks on unmentioned pages unless displaced by a remap.
                for (bookmark in existing) {
                    if (!oldToNewPageMap.containsKey(bookmark.pageIndex)) {
                        remappedByNewPage.putIfAbsent(bookmark.pageIndex, bookmark)
                    }
                }

                bookmarkDao.deleteByDocumentUri(documentUri)
                if (remappedByNewPage.isNotEmpty()) {
                    bookmarkDao.insertAll(remappedByNewPage.values.sortedBy { it.pageIndex })
                }
            }
        }
    }
}
