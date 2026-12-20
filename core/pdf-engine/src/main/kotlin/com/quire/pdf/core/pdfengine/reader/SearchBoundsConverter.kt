package com.quire.pdf.core.pdfengine.reader

import android.graphics.RectF
import com.quire.pdf.core.model.NormalizedRect

/**
 * Pure JVM rectangle holder in PDF page point space (top-left origin),
 * decoupled from Android framework [RectF] for fast JVM unit testing.
 */
data class RawRectF(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/**
 * Converts Android 15 `PdfRenderer.Page.searchText` bounds (top-left page point space)
 * into clamped `[0f..1f]` top-left [NormalizedRect] coordinates matching ARCHITECTURE.md §3.4.
 */
object SearchBoundsConverter {

    /**
     * Normalizes and clamps a single rectangle against [pageWidth] x [pageHeight].
     * Returns `null` if page dimensions are non-positive/non-finite or any coordinate is non-finite.
     */
    fun normalizeRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        pageWidth: Float,
        pageHeight: Float,
    ): NormalizedRect? {
        if (!pageWidth.isFinite() || !pageHeight.isFinite() || pageWidth <= 0f || pageHeight <= 0f) {
            return null
        }
        if (!left.isFinite() || !top.isFinite() || !right.isFinite() || !bottom.isFinite()) {
            return null
        }

        val minX = minOf(left, right)
        val maxX = maxOf(left, right)
        val minY = minOf(top, bottom)
        val maxY = maxOf(top, bottom)

        return NormalizedRect(
            left = minX / pageWidth,
            top = minY / pageHeight,
            right = maxX / pageWidth,
            bottom = maxY / pageHeight,
        ).clamped()
    }

    fun fromRawRects(
        rects: List<RawRectF>,
        pageWidth: Int,
        pageHeight: Int,
    ): List<NormalizedRect> {
        if (pageWidth <= 0 || pageHeight <= 0 || rects.isEmpty()) return emptyList()
        val widthF = pageWidth.toFloat()
        val heightF = pageHeight.toFloat()
        return rects.mapNotNull { rect ->
            normalizeRect(
                left = rect.left,
                top = rect.top,
                right = rect.right,
                bottom = rect.bottom,
                pageWidth = widthF,
                pageHeight = heightF,
            )
        }
    }

    fun fromRectFs(
        rects: List<RectF>,
        pageWidth: Int,
        pageHeight: Int,
    ): List<NormalizedRect> {
        if (pageWidth <= 0 || pageHeight <= 0 || rects.isEmpty()) return emptyList()
        val widthF = pageWidth.toFloat()
        val heightF = pageHeight.toFloat()
        return rects.mapNotNull { rect ->
            normalizeRect(
                left = rect.left,
                top = rect.top,
                right = rect.right,
                bottom = rect.bottom,
                pageWidth = widthF,
                pageHeight = heightF,
            )
        }
    }
}
