package com.quire.pdf.core.database

import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.PdfBookmark
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.ReadingMode
import com.quire.pdf.core.model.RecentDocument
import com.quire.pdf.core.model.SavedSignature
import com.quire.pdf.core.model.ThemeMode
import com.quire.pdf.core.model.UserPreferences
import kotlinx.coroutines.flow.Flow

interface RecentDocumentRepository {
    fun observeRecents(query: String = "", favoritesOnly: Boolean = false): Flow<List<RecentDocument>>
    suspend fun getByUri(uriString: String): RecentDocument?
    suspend fun upsertOpenedDocument(
        uriString: String,
        displayName: String,
        mimeType: String = "application/pdf",
        fileSizeBytes: Long?,
        pageCount: Int?,
        accessState: DocumentAccessState,
        thumbnailKey: String? = null,
        sourceVersionHint: String? = null,
    )
    suspend fun updateLastReadPage(uriString: String, pageIndex: Int, pageCount: Int?)
    suspend fun setFavorite(uriString: String, isFavorite: Boolean)
    suspend fun markAccessState(uriString: String, accessState: DocumentAccessState)
    suspend fun remove(uriString: String)
}

interface BookmarkRepository {
    fun observeBookmarks(documentUri: String): Flow<List<PdfBookmark>>
    suspend fun toggleBookmark(documentUri: String, pageIndex: Int, defaultLabel: String): Boolean
    suspend fun deleteBookmark(id: Long)
    suspend fun remapBookmarksForDocument(documentUri: String, oldToNewPageMap: Map<Int, Int?>)
}

interface SignatureRepository {
    fun observeSignatures(): Flow<List<SavedSignature>>
    suspend fun saveSignature(label: String, pngBytes: ByteArray, aspectRatio: Float): QuireResult<SavedSignature>
    suspend fun loadSignatureBytes(assetKey: String): ByteArray?
    suspend fun deleteSignature(id: Long)
}

interface PreferencesRepository {
    val preferences: Flow<UserPreferences>
    suspend fun updateThemeMode(mode: ThemeMode)
    suspend fun updateDynamicColor(enabled: Boolean)
    suspend fun updateDefaultReadingMode(mode: ReadingMode)
    suspend fun updateKeepScreenOn(enabled: Boolean)
    suspend fun updateHideFromRecents(enabled: Boolean)
    suspend fun updateAppLockEnabled(enabled: Boolean)
}
