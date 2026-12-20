package com.quire.pdf.core.model

/** Opaque handle to a validated output waiting in durable pending storage (no raw paths). */
data class PendingPdfOutput(
    val id: String,
    val suggestedFileName: String,
    val byteSize: Long,
    val pageCount: Int,
    val createdEpochMs: Long,
    val operationLabel: String,
    val warnings: List<String> = emptyList(),
)

enum class DocumentAccessState {
    PERSISTENT_READ_WRITE,
    PERSISTENT_READ_ONLY,
    TEMPORARY,
    UNAVAILABLE,
    UNKNOWN,
}

data class RecentDocument(
    val uriString: String,
    val displayName: String,
    val mimeType: String = "application/pdf",
    val fileSizeBytes: Long?,
    val pageCount: Int?,
    /** 0-based internally; convert to 1-based strictly at UI boundary. */
    val lastReadPageIndex: Int,
    val lastOpenedEpochMs: Long,
    val isFavorite: Boolean,
    val accessState: DocumentAccessState,
    val thumbnailKey: String? = null,
    val sourceVersionHint: String? = null,
)

data class PdfBookmark(
    val id: Long = 0,
    val documentUri: String,
    val pageIndex: Int,
    val label: String,
    val createdEpochMs: Long,
)

data class SavedSignature(
    val id: Long = 0,
    val label: String,
    /** Relative key inside filesDir/signatures/, never an absolute path. */
    val assetKey: String,
    val aspectRatio: Float,
    val createdEpochMs: Long,
)

enum class PdfFormSupport {
    NONE,
    ACROFORM_SUPPORTED,
    XFA_READ_ONLY,
    UNSUPPORTED,
}

data class PdfDocumentInfo(
    val pageCount: Int,
    val isPasswordProtected: Boolean,
    val supportsTextSearch: Boolean,
    val supportsTextSelection: Boolean,
    val formSupport: PdfFormSupport,
    val title: String? = null,
    val author: String? = null,
    val subject: String? = null,
    val keywords: String? = null,
    val creator: String? = null,
    val producer: String? = null,
)

data class PdfPageInfo(
    val pageIndex: Int,
    val widthPt: Float,
    val heightPt: Float,
    val rotationDegrees: Int,
)

data class PdfOutlineItem(
    val title: String,
    val pageIndex: Int,
    val children: List<PdfOutlineItem> = emptyList(),
)

data class NormalizedPoint(
    val x: Float,
    val y: Float,
) {
    fun clamped(): NormalizedPoint = NormalizedPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
}

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    fun clamped(): NormalizedRect {
        val l = left.coerceIn(0f, 1f)
        val t = top.coerceIn(0f, 1f)
        val r = right.coerceIn(l, 1f)
        val b = bottom.coerceIn(t, 1f)
        return NormalizedRect(l, t, r, b)
    }
}

data class PdfSearchMatch(
    val pageIndex: Int,
    val matchIndexOnPage: Int,
    val boundsNormalized: List<NormalizedRect>,
)

enum class ReadingMode { STANDARD, DARK_SMART_INVERT, SEPIA }
enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val useDynamicColor: Boolean = true,
    val defaultReadingMode: ReadingMode = ReadingMode.STANDARD,
    val keepScreenOnWhileReading: Boolean = false,
    val hideFromRecentsScreenshot: Boolean = false,
    val appLockEnabled: Boolean = false,
)
