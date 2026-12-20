package com.quire.pdf.core.testing

import android.net.Uri
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.common.UriAccess
import com.quire.pdf.core.database.BookmarkRepository
import com.quire.pdf.core.database.PreferencesRepository
import com.quire.pdf.core.database.RecentDocumentRepository
import com.quire.pdf.core.database.SignatureRepository
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.PdfBookmark
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.ReadingMode
import com.quire.pdf.core.model.RecentDocument
import com.quire.pdf.core.model.SavedSignature
import com.quire.pdf.core.model.ThemeMode
import com.quire.pdf.core.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.UUID

class FakeRecentDocumentRepository : RecentDocumentRepository {
    private val items = MutableStateFlow<List<RecentDocument>>(emptyList())

    fun seed(docs: List<RecentDocument>) {
        items.value = docs
    }

    override fun observeRecents(query: String, favoritesOnly: Boolean): Flow<List<RecentDocument>> =
        items.map { list ->
            list.filter { doc ->
                (!favoritesOnly || doc.isFavorite) &&
                    (query.isBlank() || doc.displayName.contains(query, ignoreCase = true))
            }.sortedByDescending { it.lastOpenedEpochMs }
        }

    override suspend fun getByUri(uriString: String): RecentDocument? =
        items.value.firstOrNull { it.uriString == uriString }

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
        items.update { current ->
            val existing = current.firstOrNull { it.uriString == uriString }
            val clampedPage = if (existing != null) {
                val max = (pageCount ?: existing.pageCount ?: 1) - 1
                existing.lastReadPageIndex.coerceIn(0, max.coerceAtLeast(0))
            } else {
                0
            }
            val updated = RecentDocument(
                uriString = uriString,
                displayName = displayName,
                mimeType = mimeType,
                fileSizeBytes = fileSizeBytes,
                pageCount = pageCount,
                lastReadPageIndex = clampedPage,
                lastOpenedEpochMs = System.currentTimeMillis(),
                isFavorite = existing?.isFavorite ?: false,
                accessState = accessState,
                thumbnailKey = thumbnailKey ?: existing?.thumbnailKey,
                sourceVersionHint = sourceVersionHint ?: existing?.sourceVersionHint,
            )
            current.filterNot { it.uriString == uriString } + updated
        }
    }

    override suspend fun updateLastReadPage(uriString: String, pageIndex: Int, pageCount: Int?) {
        items.update { current ->
            current.map {
                if (it.uriString == uriString) {
                    it.copy(lastReadPageIndex = pageIndex, pageCount = pageCount ?: it.pageCount)
                } else {
                    it
                }
            }
        }
    }

    override suspend fun setFavorite(uriString: String, isFavorite: Boolean) {
        items.update { current ->
            current.map { if (it.uriString == uriString) it.copy(isFavorite = isFavorite) else it }
        }
    }

    override suspend fun markAccessState(uriString: String, accessState: DocumentAccessState) {
        items.update { current ->
            current.map { if (it.uriString == uriString) it.copy(accessState = accessState) else it }
        }
    }

    override suspend fun remove(uriString: String) {
        items.update { current -> current.filterNot { it.uriString == uriString } }
    }
}

class FakeBookmarkRepository : BookmarkRepository {
    private val bookmarks = MutableStateFlow<List<PdfBookmark>>(emptyList())
    private var nextId = 1L

    override fun observeBookmarks(documentUri: String): Flow<List<PdfBookmark>> =
        bookmarks.map { list -> list.filter { it.documentUri == documentUri }.sortedBy { it.pageIndex } }

    override suspend fun toggleBookmark(documentUri: String, pageIndex: Int, defaultLabel: String): Boolean {
        val existing = bookmarks.value.firstOrNull { it.documentUri == documentUri && it.pageIndex == pageIndex }
        return if (existing != null) {
            bookmarks.update { it.filterNot { b -> b.id == existing.id } }
            false
        } else {
            bookmarks.update {
                it + PdfBookmark(nextId++, documentUri, pageIndex, defaultLabel, System.currentTimeMillis())
            }
            true
        }
    }

    override suspend fun deleteBookmark(id: Long) {
        bookmarks.update { it.filterNot { b -> b.id == id } }
    }

    override suspend fun remapBookmarksForDocument(documentUri: String, oldToNewPageMap: Map<Int, Int?>) {
        bookmarks.update { list ->
            list.mapNotNull { b ->
                if (b.documentUri != documentUri) {
                    b
                } else {
                    val mapped = oldToNewPageMap[b.pageIndex] ?: return@mapNotNull null
                    b.copy(pageIndex = mapped)
                }
            }
        }
    }
}

class FakeSignatureRepository : SignatureRepository {
    private val signatures = MutableStateFlow<List<SavedSignature>>(emptyList())
    private val blobs = mutableMapOf<String, ByteArray>()
    private var nextId = 1L

    override fun observeSignatures(): Flow<List<SavedSignature>> = signatures

    override suspend fun saveSignature(
        label: String,
        pngBytes: ByteArray,
        aspectRatio: Float,
    ): QuireResult<SavedSignature> {
        val key = "sig_${UUID.randomUUID()}.png"
        blobs[key] = pngBytes.copyOf()
        val saved = SavedSignature(nextId++, label, key, aspectRatio, System.currentTimeMillis())
        signatures.update { listOf(saved) + it }
        return QuireResult.Success(saved)
    }

    override suspend fun loadSignatureBytes(assetKey: String): ByteArray? = blobs[assetKey]?.copyOf()

    override suspend fun deleteSignature(id: Long) {
        val target = signatures.value.firstOrNull { it.id == id }
        if (target != null) {
            blobs.remove(target.assetKey)
            signatures.update { it.filterNot { s -> s.id == id } }
        }
    }
}

class FakePreferencesRepository(initial: UserPreferences = UserPreferences()) : PreferencesRepository {
    private val state = MutableStateFlow(initial)
    override val preferences: Flow<UserPreferences> = state

    override suspend fun updateThemeMode(mode: ThemeMode) { state.update { it.copy(themeMode = mode) } }
    override suspend fun updateDynamicColor(enabled: Boolean) { state.update { it.copy(useDynamicColor = enabled) } }
    override suspend fun updateDefaultReadingMode(mode: ReadingMode) { state.update { it.copy(defaultReadingMode = mode) } }
    override suspend fun updateKeepScreenOn(enabled: Boolean) { state.update { it.copy(keepScreenOnWhileReading = enabled) } }
    override suspend fun updateHideFromRecents(enabled: Boolean) { state.update { it.copy(hideFromRecentsScreenshot = enabled) } }
    override suspend fun updateAppLockEnabled(enabled: Boolean) { state.update { it.copy(appLockEnabled = enabled) } }
}

class FakeSafUriHelper : SafUriHelper {
    val accessByUri = mutableMapOf<String, UriAccess>()
    val displayNames = mutableMapOf<String, String>()
    val fileSizes = mutableMapOf<String, Long>()

    override fun inspectAndPersistIfGranted(uri: Uri, intentFlags: Int): UriAccess =
        accessByUri[uri.toString()] ?: UriAccess(
            canRead = true,
            canWrite = true,
            hasPersistedReadGrant = true,
            hasPersistedWriteGrant = true,
            isTemporaryGrant = false,
        )

    override fun inspectAccess(uri: Uri): UriAccess = inspectAndPersistIfGranted(uri, 0)

    override fun queryDisplayName(uri: Uri): String =
        displayNames[uri.toString()] ?: uri.lastPathSegment ?: "Document.pdf"

    override fun queryFileSizeBytes(uri: Uri): Long? = fileSizes[uri.toString()] ?: 1024L

    override fun queryVersionHint(uri: Uri): String? = "v1"
}

class FakeStagingAndPendingStore(private val rootDir: File) : StagingAndPendingStore {
    val pending = mutableMapOf<String, PendingPdfOutput>()
    var exportResultOverride: QuireResult<Long>? = null
    var disposableBytes: Long = 4096L

    override fun scratchDir(): File = File(rootDir, "scratch").apply { mkdirs() }
    override fun thumbnailsDir(): File = File(rootDir, "thumbnails").apply { mkdirs() }
    override fun signaturesDir(): File = File(rootDir, "signatures").apply { mkdirs() }
    override fun allocatePartFile(prefix: String): File = File(rootDir, "${prefix}_${UUID.randomUUID()}.part")

    override suspend fun promoteValidatedPart(
        partFile: File,
        suggestedFileName: String,
        pageCount: Int,
        operationLabel: String,
        warnings: List<String>,
    ): QuireResult<PendingPdfOutput> {
        val id = UUID.randomUUID().toString()
        val out = PendingPdfOutput(id, suggestedFileName, partFile.length(), pageCount, System.currentTimeMillis(), operationLabel, warnings)
        pending[id] = out
        return QuireResult.Success(out, warnings)
    }

    override suspend fun listPendingOutputs(): List<PendingPdfOutput> = pending.values.toList()

    override suspend fun openPendingFileForRead(pendingId: String): File? = null

    override suspend fun exportPendingToUri(
        pendingId: String,
        destinationUri: Uri,
        onProgress: (PdfOperationProgress) -> Unit,
    ): QuireResult<Long> {
        exportResultOverride?.let { return it }
        val removed = pending.remove(pendingId)
        return QuireResult.Success(removed?.byteSize ?: 1024L)
    }

    override suspend fun discardPending(pendingId: String) {
        pending.remove(pendingId)
    }

    override suspend fun cleanupStartupOrphans(): Int = 0
    override suspend fun calculateDisposableCacheBytes(): Long = disposableBytes
    override suspend fun clearDisposableCaches(): Long {
        val freed = disposableBytes
        disposableBytes = 0L
        return freed
    }
}
