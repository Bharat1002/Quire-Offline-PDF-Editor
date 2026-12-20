package com.quire.pdf.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RecentDocumentDao {
    @Query(
        """
        SELECT * FROM recent_documents
        WHERE (:favoritesOnly = 0 OR isFavorite = 1)
          AND (:escapedPattern = '' OR LOWER(displayName) LIKE :escapedPattern ESCAPE '\')
        ORDER BY lastOpenedEpochMs DESC, displayName ASC
        """,
    )
    fun observeRecents(
        escapedPattern: String,
        favoritesOnly: Boolean,
    ): Flow<List<RecentDocumentEntity>>

    @Query("SELECT * FROM recent_documents WHERE uriString = :uriString LIMIT 1")
    suspend fun getByUri(uriString: String): RecentDocumentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RecentDocumentEntity)

    @Query(
        """
        UPDATE recent_documents
        SET lastReadPageIndex = :pageIndex,
            pageCount = COALESCE(:pageCount, pageCount)
        WHERE uriString = :uriString
        """,
    )
    suspend fun updateLastReadPage(
        uriString: String,
        pageIndex: Int,
        pageCount: Int?,
    )

    @Query("UPDATE recent_documents SET isFavorite = :isFavorite WHERE uriString = :uriString")
    suspend fun setFavorite(uriString: String, isFavorite: Boolean)

    @Query("UPDATE recent_documents SET accessState = :accessState WHERE uriString = :uriString")
    suspend fun markAccessState(uriString: String, accessState: String)

    @Query("DELETE FROM recent_documents WHERE uriString = :uriString")
    suspend fun deleteByUri(uriString: String)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE documentUri = :documentUri ORDER BY pageIndex ASC")
    fun observeBookmarks(documentUri: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE documentUri = :documentUri ORDER BY pageIndex ASC")
    suspend fun getBookmarksForDocument(documentUri: String): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE documentUri = :documentUri AND pageIndex = :pageIndex LIMIT 1")
    suspend fun getByDocumentAndPage(documentUri: String, pageIndex: Int): BookmarkEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: BookmarkEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<BookmarkEntity>)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM bookmarks WHERE documentUri = :documentUri")
    suspend fun deleteByDocumentUri(documentUri: String)
}

@Dao
interface SignatureDao {
    @Query("SELECT * FROM saved_signatures ORDER BY createdEpochMs DESC, id DESC")
    fun observeSignatures(): Flow<List<SignatureEntity>>

    @Query("SELECT * FROM saved_signatures WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SignatureEntity?

    @Query("SELECT assetKey FROM saved_signatures")
    suspend fun getAllAssetKeys(): List<String>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: SignatureEntity): Long

    @Query("DELETE FROM saved_signatures WHERE id = :id")
    suspend fun deleteById(id: Long)
}
