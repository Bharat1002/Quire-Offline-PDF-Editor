package com.quire.pdf.core.database

import androidx.room.withTransaction
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.RecentDocument
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.Locale

class RoomRecentDocumentRepository(
    private val database: QuireDatabase,
    private val stagingStore: StagingAndPendingStore,
    private val dispatchers: QuireDispatchers,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) : RecentDocumentRepository {

    private val recentDao: RecentDocumentDao = database.recentDocumentDao()
    private val bookmarkDao: BookmarkDao = database.bookmarkDao()

    override fun observeRecents(
        query: String,
        favoritesOnly: Boolean,
    ): Flow<List<RecentDocument>> {
        val escapedPattern = buildLikePattern(query)
        return recentDao.observeRecents(
            escapedPattern = escapedPattern,
            favoritesOnly = favoritesOnly,
        )
            .map { entities -> entities.map { it.toModel() } }
            .flowOn(dispatchers.io)
    }

    override suspend fun getByUri(uriString: String): RecentDocument? =
        withContext(dispatchers.io) {
            recentDao.getByUri(uriString)?.toModel()
        }

    override suspend fun upsertOpenedDocument(
        uriString: String,
        displayName: String,
        mimeType: String,
        fileSizeBytes: Long?,
        pageCount: Int?,
        accessState: DocumentAccessState,
        thumbnailKey: String?,
        sourceVersionHint: String?,
    ) {
        withContext(dispatchers.io) {
            database.withTransaction {
                val existing = recentDao.getByUri(uriString)
                val resolvedPageCount = pageCount ?: existing?.pageCount
                val preservedPageIndex = (existing?.lastReadPageIndex ?: 0).coerceAtLeast(0)
                val clampedPageIndex = clampPageIndex(
                    pageIndex = preservedPageIndex,
                    pageCount = resolvedPageCount,
                )

                val entity = RecentDocumentEntity(
                    uriString = uriString,
                    displayName = displayName,
                    mimeType = mimeType,
                    fileSizeBytes = fileSizeBytes ?: existing?.fileSizeBytes,
                    pageCount = resolvedPageCount,
                    lastReadPageIndex = clampedPageIndex,
                    lastOpenedEpochMs = clockEpochMs(),
                    isFavorite = existing?.isFavorite ?: false,
                    accessState = accessState.name,
                    thumbnailKey = thumbnailKey ?: existing?.thumbnailKey,
                    sourceVersionHint = sourceVersionHint ?: existing?.sourceVersionHint,
                )
                recentDao.upsert(entity)
            }
        }
    }

    override suspend fun updateLastReadPage(
        uriString: String,
        pageIndex: Int,
        pageCount: Int?,
    ) {
        withContext(dispatchers.io) {
            database.withTransaction {
                val existing = recentDao.getByUri(uriString) ?: return@withTransaction
                val resolvedPageCount = pageCount ?: existing.pageCount
                val safePageIndex = clampPageIndex(
                    pageIndex = pageIndex,
                    pageCount = resolvedPageCount,
                )
                recentDao.updateLastReadPage(
                    uriString = uriString,
                    pageIndex = safePageIndex,
                    pageCount = resolvedPageCount,
                )
            }
        }
    }

    override suspend fun setFavorite(uriString: String, isFavorite: Boolean) {
        withContext(dispatchers.io) {
            recentDao.setFavorite(uriString = uriString, isFavorite = isFavorite)
        }
    }

    override suspend fun markAccessState(uriString: String, accessState: DocumentAccessState) {
        withContext(dispatchers.io) {
            recentDao.markAccessState(uriString = uriString, accessState = accessState.name)
        }
    }

    override suspend fun remove(uriString: String) {
        val thumbnailKeyToDelete = withContext(dispatchers.io) {
            database.withTransaction {
                val existing = recentDao.getByUri(uriString)
                bookmarkDao.deleteByDocumentUri(uriString)
                recentDao.deleteByUri(uriString)
                existing?.thumbnailKey
            }
        }

        if (!thumbnailKeyToDelete.isNullOrBlank()) {
            withContext(dispatchers.io) {
                deleteDisposableThumbnailBestEffort(thumbnailKeyToDelete)
            }
        }
    }

    private fun deleteDisposableThumbnailBestEffort(thumbnailKey: String) {
        val target = SafeAssetPath.resolveChildFile(
            baseDir = stagingStore.thumbnailsDir(),
            assetKey = thumbnailKey,
        ) ?: return
        if (target.isFile) {
            runCatching { target.delete() }
        }
    }

    private companion object {
        fun clampPageIndex(pageIndex: Int, pageCount: Int?): Int {
            val nonNegative = pageIndex.coerceAtLeast(0)
            return when {
                pageCount == null -> nonNegative
                pageCount <= 0 -> 0
                else -> nonNegative.coerceAtMost(pageCount - 1)
            }
        }

        fun buildLikePattern(query: String): String {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return ""
            val escaped = buildString(trimmed.length) {
                for (ch in trimmed.lowercase(Locale.ROOT)) {
                    when (ch) {
                        '\\', '%', '_' -> {
                            append('\\')
                            append(ch)
                        }
                        else -> append(ch)
                    }
                }
            }
            return "%$escaped%"
        }
    }
}
