package com.quire.pdf.core.pdfengine.mutation

import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.NormalizedRect
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.util.Matrix
import kotlin.math.max
import kotlin.math.min

/** Point in unrotated PDF user space (1/72 inch, bottom-left origin). */
data class PdfPoint(
    val x: Float,
    val y: Float,
)

/**
 * Converts UI top-left normalized coordinates `[0f..1f]` into PDF bottom-left
 * user-space coordinates while accounting for non-zero `CropBox` origins and
 * page clockwise `/Rotate` values (`0`, `90`, `180`, `270`).
 */
object PageCoordinateMapper {

    fun normalizeRotation(rotationDegrees: Int): Int {
        val mod = ((rotationDegrees % 360) + 360) % 360
        return when (mod) {
            90, 180, 270 -> mod
            else -> 0
        }
    }

    fun effectiveCropBox(page: PDPage): PDRectangle =
        page.cropBox ?: page.mediaBox ?: PDRectangle.A4

    fun visualWidth(cropBox: PDRectangle, rotationDegrees: Int): Float =
        when (normalizeRotation(rotationDegrees)) {
            90, 270 -> cropBox.height
            else -> cropBox.width
        }

    fun visualHeight(cropBox: PDRectangle, rotationDegrees: Int): Float =
        when (normalizeRotation(rotationDegrees)) {
            90, 270 -> cropBox.width
            else -> cropBox.height
        }

    fun visualWidth(page: PDPage): Float =
        visualWidth(effectiveCropBox(page), page.rotation)

    fun visualHeight(page: PDPage): Float =
        visualHeight(effectiveCropBox(page), page.rotation)

    /**
     * Maps a normalized top-left UI point (`x` left->right, `y` top->bottom)
     * into unrotated PDF user-space coordinates.
     */
    fun mapPoint(
        point: NormalizedPoint,
        cropBox: PDRectangle,
        rotationDegrees: Int,
    ): PdfPoint {
        val clamped = point.clamped()
        val nx = clamped.x
        val ny = clamped.y
        val llx = cropBox.lowerLeftX
        val lly = cropBox.lowerLeftY
        val w = cropBox.width
        val h = cropBox.height

        return when (normalizeRotation(rotationDegrees)) {
            90 -> PdfPoint(
                x = llx + ny * w,
                y = lly + nx * h,
            )
            180 -> PdfPoint(
                x = llx + (1f - nx) * w,
                y = lly + ny * h,
            )
            270 -> PdfPoint(
                x = llx + (1f - ny) * w,
                y = lly + (1f - nx) * h,
            )
            else -> PdfPoint(
                x = llx + nx * w,
                y = lly + (1f - ny) * h,
            )
        }
    }

    fun mapPoint(point: NormalizedPoint, page: PDPage): PdfPoint =
        mapPoint(point, effectiveCropBox(page), page.rotation)

    /**
     * Maps a normalized top-left UI rectangle into its axis-aligned bounding
     * rectangle in unrotated PDF user space.
     */
    fun mapRect(
        rect: NormalizedRect,
        cropBox: PDRectangle,
        rotationDegrees: Int,
    ): PDRectangle {
        val clamped = rect.clamped()
        val p1 = mapPoint(NormalizedPoint(clamped.left, clamped.top), cropBox, rotationDegrees)
        val p2 = mapPoint(NormalizedPoint(clamped.right, clamped.bottom), cropBox, rotationDegrees)
        val minX = min(p1.x, p2.x)
        val maxX = max(p1.x, p2.x)
        val minY = min(p1.y, p2.y)
        val maxY = max(p1.y, p2.y)
        return PDRectangle(minX, minY, maxX - minX, maxY - minY)
    }

    fun mapRect(rect: NormalizedRect, page: PDPage): PDRectangle =
        mapRect(rect, effectiveCropBox(page), page.rotation)

    /**
     * Returns an affine [Matrix] mapping upright visual bottom-left coordinates
     * `(0..visualWidth, 0..visualHeight)` into unrotated PDF user space.
     *
     * Concatenating this matrix onto a `PDPageContentStream` lets text, stamps,
     * and watermarks render upright regardless of the page's `/Rotate` or `CropBox`.
     */
    fun visualToPdfMatrix(cropBox: PDRectangle, rotationDegrees: Int): Matrix {
        val llx = cropBox.lowerLeftX
        val lly = cropBox.lowerLeftY
        val w = cropBox.width
        val h = cropBox.height

        return when (normalizeRotation(rotationDegrees)) {
            90 -> Matrix(0f, 1f, -1f, 0f, llx + w, lly)
            180 -> Matrix(-1f, 0f, 0f, -1f, llx + w, lly + h)
            270 -> Matrix(0f, -1f, 1f, 0f, llx, lly + h)
            else -> Matrix(1f, 0f, 0f, 1f, llx, lly)
        }
    }

    fun visualToPdfMatrix(page: PDPage): Matrix =
        visualToPdfMatrix(effectiveCropBox(page), page.rotation)
}
