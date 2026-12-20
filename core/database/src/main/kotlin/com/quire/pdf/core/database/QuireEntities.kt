package com.quire.pdf.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.PdfBookmark
import com.quire.pdf.core.model.RecentDocument
import com.quire.pdf.core.model.SavedSignature

@Entity(
    tableName = "recent_documents",
    indices = [
        Index(value = ["lastOpenedEpochMs"], orders = [Index.Order.DESC]),
        Index(value = ["isFavorite"]),
    ],
)
data class RecentDocumentEntity(
    @PrimaryKey
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val fileSizeBytes: Long?,
    val pageCount: Int?,
    val lastReadPageIndex: Int,
    val lastOpenedEpochMs: Long,
    val isFavorite: Boolean,
    val accessState: String,
    val thumbnailKey: String?,
    val sourceVersionHint: String?,
)

@Entity(
    tableName = "bookmarks",
    indices = [
        Index(value = ["documentUri"]),
        Index(value = ["documentUri", "pageIndex"], unique = true),
    ],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val documentUri: String,
    val pageIndex: Int,
    val label: String,
    val createdEpochMs: Long,
)

@Entity(
    tableName = "saved_signatures",
)
data class SignatureEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val label: String,
    val assetKey: String,
    val aspectRatio: Float,
    val createdEpochMs: Long,
)

internal fun RecentDocumentEntity.toModel(): RecentDocument = RecentDocument(
    uriString = uriString,
    displayName = displayName,
    mimeType = mimeType,
    fileSizeBytes = fileSizeBytes,
    pageCount = pageCount,
    lastReadPageIndex = lastReadPageIndex,
    lastOpenedEpochMs = lastOpenedEpochMs,
    isFavorite = isFavorite,
    accessState = runCatching { DocumentAccessState.valueOf(accessState) }
        .getOrDefault(DocumentAccessState.UNKNOWN),
    thumbnailKey = thumbnailKey,
    sourceVersionHint = sourceVersionHint,
)

internal fun BookmarkEntity.toModel(): PdfBookmark = PdfBookmark(
    id = id,
    documentUri = documentUri,
    pageIndex = pageIndex,
    label = label,
    createdEpochMs = createdEpochMs,
)

internal fun SignatureEntity.toModel(): SavedSignature = SavedSignature(
    id = id,
    label = label,
    assetKey = assetKey,
    aspectRatio = aspectRatio,
    createdEpochMs = createdEpochMs,
)
