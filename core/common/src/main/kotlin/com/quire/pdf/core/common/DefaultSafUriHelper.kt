package com.quire.pdf.core.common

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

internal data class PersistedGrant(
    val uri: Uri,
    val isRead: Boolean,
    val isWrite: Boolean,
)

/**
 * Storage Access Framework (SAF) URI access inspector and metadata helper.
 *
 * Never infers writability from MIME type or filename extension, never opens write streams
 * to probe access, and never logs full SAF content URIs.
 */
class DefaultSafUriHelper internal constructor(
    private val context: Context,
    private val persistPermissionAction: (Uri, Int) -> Unit,
    private val persistedGrantsProvider: () -> List<PersistedGrant>,
    private val liveWritePermissionChecker: (Uri) -> Boolean,
) : SafUriHelper {

    constructor(context: Context) : this(
        context = context,
        persistPermissionAction = { uri, flags ->
            context.contentResolver.takePersistableUriPermission(uri, flags)
        },
        persistedGrantsProvider = {
            context.contentResolver.persistedUriPermissions.map { permission ->
                PersistedGrant(
                    uri = permission.uri,
                    isRead = permission.isReadPermission,
                    isWrite = permission.isWritePermission,
                )
            }
        },
        liveWritePermissionChecker = { uri ->
            context.checkCallingOrSelfUriPermission(
                uri,
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            ) == PackageManager.PERMISSION_GRANTED
        },
    )

    override fun inspectAndPersistIfGranted(uri: Uri, intentFlags: Int): UriAccess {
        val hasPersistableFlag = (intentFlags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0
        val requestedGrantModes = intentFlags and (
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )

        if (hasPersistableFlag && requestedGrantModes != 0) {
            try {
                persistPermissionAction(uri, requestedGrantModes)
            } catch (_: SecurityException) {
                val requestedRead = (requestedGrantModes and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0
                val requestedWrite = (requestedGrantModes and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0
                if (requestedRead && requestedWrite) {
                    // Some SAF providers deny persistent write while allowing persistent read.
                    try {
                        persistPermissionAction(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: SecurityException) {
                        // Fall back gracefully to temporary access.
                    } catch (_: IllegalArgumentException) {
                        // Unsupported URI scheme; fall back gracefully.
                    }
                }
            } catch (_: IllegalArgumentException) {
                // Non-content URI or unsupported provider; fall back gracefully.
            }
        }

        return inspectAccessInternal(uri = uri, transientIntentFlags = intentFlags)
    }

    override fun inspectAccess(uri: Uri): UriAccess =
        inspectAccessInternal(uri = uri, transientIntentFlags = 0)

    private fun inspectAccessInternal(uri: Uri, transientIntentFlags: Int): UriAccess {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val file = uri.path?.let(::File)
            val readable = file != null && file.exists() && file.isFile && file.canRead()
            val writable = readable && file != null && file.canWrite()
            return UriAccess(
                canRead = readable,
                canWrite = writable,
                hasPersistedReadGrant = false,
                hasPersistedWriteGrant = false,
                isTemporaryGrant = readable,
            )
        }

        val persisted = try {
            persistedGrantsProvider().firstOrNull { it.uri == uri }
        } catch (_: SecurityException) {
            null
        }

        val hasPersistedRead = persisted?.isRead == true
        val hasPersistedWrite = persisted?.isWrite == true
        val canRead = probeReadable(uri)

        if (!canRead) {
            return UriAccess(
                canRead = false,
                canWrite = false,
                hasPersistedReadGrant = hasPersistedRead,
                hasPersistedWriteGrant = hasPersistedWrite,
                isTemporaryGrant = false,
            )
        }

        val hasTransientWriteFlag =
            (transientIntentFlags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0
        val hasWriteGrant = hasPersistedWrite || hasTransientWriteFlag || try {
            liveWritePermissionChecker(uri)
        } catch (_: SecurityException) {
            false
        }

        val documentFlags = queryDocumentFlags(uri)
        val canWrite = if (!hasWriteGrant) {
            false
        } else if (documentFlags != null) {
            (documentFlags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0
        } else {
            true
        }

        return UriAccess(
            canRead = true,
            canWrite = canWrite,
            hasPersistedReadGrant = hasPersistedRead,
            hasPersistedWriteGrant = hasPersistedWrite,
            isTemporaryGrant = !hasPersistedRead,
        )
    }

    override fun queryDisplayName(uri: Uri): String {
        val queried = try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                    cursor.getString(index)
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }

        sanitizeDisplayName(queried)?.let { return it }

        val segment = uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
        return sanitizeDisplayName(segment) ?: DEFAULT_DISPLAY_NAME
    }

    override fun queryFileSizeBytes(uri: Uri): Long? {
        val queriedSize = try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                    cursor.getLong(index).takeIf { it >= 0L }
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
        if (queriedSize != null) return queriedSize

        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length.takeIf { it >= 0L }
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun queryVersionHint(uri: Uri): String? {
        var lastModified: Long? = null
        var size: Long? = null
        var combinedSucceeded = false

        try {
            context.contentResolver.query(
                uri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                    OpenableColumns.SIZE,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                combinedSucceeded = true
                if (cursor.moveToFirst()) {
                    val lmIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    if (lmIdx >= 0 && !cursor.isNull(lmIdx)) {
                        lastModified = cursor.getLong(lmIdx).takeIf { it >= 0L }
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx).takeIf { it >= 0L }
                    }
                }
            }
        } catch (_: Exception) {
            // Some providers reject projections containing COLUMN_LAST_MODIFIED.
        }

        if (!combinedSucceeded && lastModified == null) {
            lastModified = queryLastModifiedOnly(uri)
        }
        if (size == null) {
            size = queryFileSizeBytes(uri)
        }

        return when {
            lastModified != null && size != null -> "lm:$lastModified|sz:$size"
            lastModified != null -> "lm:$lastModified"
            size != null -> "sz:$size"
            else -> null
        }
    }

    private fun queryLastModifiedOnly(uri: Uri): Long? = try {
        context.contentResolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
            null,
            null,
            null,
        )?.use { cursor ->
            val idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) {
                cursor.getLong(idx).takeIf { it >= 0L }
            } else {
                null
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun queryDocumentFlags(uri: Uri): Int? = try {
        context.contentResolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
            null,
            null,
            null,
        )?.use { cursor ->
            val idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
            if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) {
                cursor.getInt(idx)
            } else {
                null
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun probeReadable(uri: Uri): Boolean {
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use {
                return true
            }
        } catch (_: SecurityException) {
            return false
        } catch (_: FileNotFoundException) {
            return false
        } catch (_: IllegalArgumentException) {
            return false
        } catch (_: UnsupportedOperationException) {
            // Fall through to openInputStream for stream-only providers.
        } catch (_: IOException) {
            return false
        }

        return try {
            context.contentResolver.openInputStream(uri)?.use { true } ?: false
        } catch (_: SecurityException) {
            false
        } catch (_: FileNotFoundException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        } catch (_: IOException) {
            false
        }
    }

    private fun sanitizeDisplayName(raw: String?): String? {
        val cleaned = raw
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
        return cleaned?.takeIf { it.isNotEmpty() }
    }

    companion object {
        private const val DEFAULT_DISPLAY_NAME = "Document.pdf"
    }
}
