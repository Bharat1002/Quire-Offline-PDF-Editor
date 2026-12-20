package com.quire.pdf.core.pdfengine.reader

import com.quire.pdf.core.pdfengine.RenderTarget
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Validated, bounded output bitmap dimensions in pixels.
 */
data class RenderDimensions(
    val widthPx: Int,
    val heightPx: Int,
) {
    val pixelCount: Long
        get() = widthPx.toLong() * heightPx.toLong()
}

/**
 * Pure, overflow-safe calculator mapping PDF page point dimensions and a [RenderTarget]
 * into bounded bitmap pixel dimensions honoring aspect ratio and [RenderTarget.maxPixels].
 */
object RenderDimensionCalculator {

    /**
     * Computes safe bitmap dimensions for a page of [pageWidthPt] x [pageHeightPt] points
     * requested at [target].
     *
     * Returns `null` when either page dimensions or [RenderTarget] constraints are non-positive.
     * For all valid inputs, guarantees:
     * - `widthPx >= 1` and `heightPx >= 1`
     * - `widthPx.toLong() * heightPx.toLong() <= target.maxPixels.toLong()`
     * - Zero 32-bit integer overflow even for extreme zoom values (e.g., `Int.MAX_VALUE`).
     */
    fun compute(
        pageWidthPt: Int,
        pageHeightPt: Int,
        target: RenderTarget,
    ): RenderDimensions? {
        if (pageWidthPt <= 0 || pageHeightPt <= 0) return null
        if (target.targetWidthPx <= 0 || target.maxPixels <= 0) return null

        val maxPixelsLong = target.maxPixels.toLong()
        val maxPixelsDouble = maxPixelsLong.toDouble()
        val aspectRatio = pageHeightPt.toDouble() / pageWidthPt.toDouble()

        val desiredWidth = target.targetWidthPx.toDouble()
        val desiredHeight = (desiredWidth * aspectRatio).coerceAtLeast(1.0)
        val desiredPixels = desiredWidth * desiredHeight

        var widthPx: Int
        var heightPx: Int

        if (desiredPixels <= maxPixelsDouble) {
            widthPx = desiredWidth.coerceIn(1.0, maxPixelsDouble).roundToInt().coerceAtLeast(1)
            heightPx = desiredHeight.coerceIn(1.0, maxPixelsDouble).roundToInt().coerceAtLeast(1)
        } else {
            val scale = sqrt(maxPixelsDouble / desiredPixels)
            val scaledWidth = desiredWidth * scale
            val scaledHeight = desiredHeight * scale
            widthPx = floor(scaledWidth).coerceIn(1.0, maxPixelsDouble).toInt().coerceAtLeast(1)
            heightPx = floor(scaledHeight).coerceIn(1.0, maxPixelsDouble).toInt().coerceAtLeast(1)
        }

        // Strict post-rounding invariant guard so extreme aspect ratios never exceed maxPixels.
        if (widthPx.toLong() * heightPx.toLong() > maxPixelsLong) {
            if (widthPx >= heightPx) {
                widthPx = (maxPixelsLong / heightPx.toLong()).toInt().coerceAtLeast(1)
            } else {
                heightPx = (maxPixelsLong / widthPx.toLong()).toInt().coerceAtLeast(1)
            }
        }

        return RenderDimensions(widthPx = widthPx, heightPx = heightPx)
    }
}
