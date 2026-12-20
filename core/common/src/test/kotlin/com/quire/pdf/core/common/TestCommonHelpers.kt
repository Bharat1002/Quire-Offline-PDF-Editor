package com.quire.pdf.core.common

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineDispatcher
import java.io.File
import java.io.FileNotFoundException

internal class TestQuireDispatchers(
    dispatcher: CoroutineDispatcher,
) : QuireDispatchers {
    override val io: CoroutineDispatcher = dispatcher
    override val default: CoroutineDispatcher = dispatcher
    override val main: CoroutineDispatcher = dispatcher
}

internal fun sampleValidPdfBytes(extraPaddingBytes: Int = 0): ByteArray {
    val base = "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n%%EOF\n".toByteArray(Charsets.US_ASCII)
    if (extraPaddingBytes <= 0) return base
    val result = ByteArray(base.size + extraPaddingBytes)
    System.arraycopy(base, 0, result, 0, base.size)
    return result
}

/** Public Robolectric test ContentProvider simulating SAF document providers. */
class TestSafProvider : ContentProvider() {

    data class Entry(
        val displayName: String? = null,
        val size: Long? = null,
        val lastModified: Long? = null,
        val flags: Int? = null,
        val file: File? = null,
        val rejectLastModifiedProjection: Boolean = false,
        val throwOnOpen: (() -> Nothing)? = null,
        val deleted: Boolean = false,
    )

    val entries: MutableMap<Uri, Entry> = mutableMapOf()
    val deletedUris: MutableList<Uri> = mutableListOf()

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val entry = entries[uri] ?: return null
        if (entry.deleted) return null
        val columns = projection ?: arrayOf(
            OpenableColumns.DISPLAY_NAME,
            OpenableColumns.SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
        )
        if (entry.rejectLastModifiedProjection &&
            columns.contains(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        ) {
            throw IllegalArgumentException("Unsupported column COLUMN_LAST_MODIFIED")
        }
        val cursor = MatrixCursor(columns)
        val row = Array<Any?>(columns.size) { index ->
            when (columns[index]) {
                OpenableColumns.DISPLAY_NAME -> entry.displayName
                OpenableColumns.SIZE -> entry.size
                DocumentsContract.Document.COLUMN_LAST_MODIFIED -> entry.lastModified
                DocumentsContract.Document.COLUMN_FLAGS -> entry.flags
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val entry = entries[uri] ?: throw FileNotFoundException("Entry not found")
        if (entry.deleted) throw FileNotFoundException("Entry deleted")
        entry.throwOnOpen?.invoke()
        val backingFile = entry.file ?: throw FileNotFoundException("No backing file")
        val pfdMode = if (mode.contains("w")) {
            ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_CREATE or
                ParcelFileDescriptor.MODE_TRUNCATE
        } else {
            ParcelFileDescriptor.MODE_READ_ONLY
        }
        return ParcelFileDescriptor.open(backingFile, pfdMode)
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        deletedUris.add(uri)
        val entry = entries[uri] ?: return 0
        entries[uri] = entry.copy(deleted = true)
        return 1
    }

    override fun getType(uri: Uri): String = "application/pdf"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        const val AUTHORITY: String = "com.quire.pdf.test.saf"

        fun docUri(id: String): Uri = Uri.parse("content://$AUTHORITY/document/$id")
    }
}
