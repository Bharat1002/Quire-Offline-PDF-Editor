package com.quire.pdf.core.model

enum class PdfPageSize(val widthPt: Float, val heightPt: Float) {
    A4(595f, 842f),
    LETTER(612f, 792f),
    FIT_TO_IMAGE(0f, 0f),
}

enum class PageMargin(val marginPt: Float) {
    NONE(0f),
    SMALL(18f),
    NORMAL(36f),
}

enum class RotationDegrees(val degrees: Int) {
    DEG_0(0),
    DEG_90(90),
    DEG_180(180),
    DEG_270(270);

    fun rotatedCw(): RotationDegrees = entries[(ordinal + 1) % entries.size]
    fun rotatedCcw(): RotationDegrees = entries[(ordinal + entries.size - 1) % entries.size]

    companion object {
        fun fromDegrees(deg: Int): RotationDegrees {
            val normalized = ((deg % 360) + 360) % 360
            return entries.firstOrNull { it.degrees == normalized } ?: DEG_0
        }
    }
}

data class ImageToPdfItem(
    val uriString: String,
    val rotation: RotationDegrees = RotationDegrees.DEG_0,
    val cropNormalized: NormalizedRect? = null,
)

data class ImagesToPdfRequest(
    val items: List<ImageToPdfItem>,
    val pageSize: PdfPageSize = PdfPageSize.A4,
    val margin: PageMargin = PageMargin.SMALL,
    val jpegQuality: Int = 82,
    val suggestedFileName: String = "Quire_Images.pdf",
)

data class TextToPdfRequest(
    val title: String,
    val bodyText: String,
    val pageSize: PdfPageSize = PdfPageSize.A4,
    val margin: PageMargin = PageMargin.NORMAL,
    val suggestedFileName: String = "Quire_Note.pdf",
)

data class PageTransformSpec(
    val sourcePageIndex: Int,
    val additionalRotation: RotationDegrees = RotationDegrees.DEG_0,
)

/** Visual annotation primitives stored in immutable normalized page coordinates [0f..1f]. */
sealed interface PdfAnnotationCommand {
    val id: String
    val pageIndex: Int

    data class InkStroke(
        override val id: String,
        override val pageIndex: Int,
        val points: List<NormalizedPoint>,
        val argbColor: Int,
        /** Stroke width as fraction of page width (e.g. 0.004f). */
        val strokeWidthFraction: Float,
        val isHighlighter: Boolean = false,
    ) : PdfAnnotationCommand

    data class TextBox(
        override val id: String,
        override val pageIndex: Int,
        val boundsNormalized: NormalizedRect,
        val text: String,
        val argbColor: Int,
        val fontSizePt: Float = 14f,
    ) : PdfAnnotationCommand

    data class SignatureStamp(
        override val id: String,
        override val pageIndex: Int,
        val signatureAssetKey: String,
        val boundsNormalized: NormalizedRect,
        val rotationDegrees: Float = 0f,
    ) : PdfAnnotationCommand
}

data class SignatureStampSpec(
    val signatureAssetKey: String,
    val pageIndex: Int,
    val boundsNormalized: NormalizedRect,
    val rotationDegrees: Float = 0f,
)

enum class CompressionPreset(val targetDpi: Int, val jpegQuality: Int) {
    HIGH_QUALITY(200, 85),
    BALANCED(150, 70),
    SMALLER_FILE(100, 50),
}

data class CompressionOutcome(
    val originalBytes: Long,
    val pendingOutput: PendingPdfOutput?,
    val wasReduced: Boolean,
) {
    val savedPercent: Int
        get() {
            val out = pendingOutput?.byteSize ?: return 0
            if (originalBytes <= 0L || out >= originalBytes) return 0
            return (((originalBytes - out) * 100L) / originalBytes).toInt().coerceIn(0, 99)
        }
}

data class EncryptionConfig(
    val userPassword: PdfPassword,
    val ownerPassword: PdfPassword,
    val allowPrinting: Boolean = true,
    val allowCopyingText: Boolean = true,
)

data class WatermarkConfig(
    val text: String,
    val opacity: Float = 0.25f,
    val angleDegrees: Float = 45f,
    val fontSizePt: Float = 48f,
    val argbColor: Int = 0xFF666666.toInt(),
    val pageIndices: Set<Int>? = null,
)
