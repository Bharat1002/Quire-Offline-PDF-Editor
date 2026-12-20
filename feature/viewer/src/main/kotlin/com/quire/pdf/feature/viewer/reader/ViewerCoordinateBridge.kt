package com.quire.pdf.feature.viewer.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.NormalizedRect
import com.quire.pdf.core.model.PdfPageInfo
import com.quire.pdf.feature.viewer.ViewerCoordinateBridge
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Viewport zoom/pan transform state for mapping between screen/viewport coordinates and
 * page-relative normalized `[0f..1f]` coordinates.
 */
data class PageViewportTransform(
    val scale: Float = 1f,
    val panOffset: Offset = Offset.Zero,
    val pageOriginInViewport: Offset = Offset.Zero,
    /**
     * Pivot inside the unscaled page slot around which [scale] is applied.
     * When `null`, defaults to the page slot center (matching Compose `graphicsLayer`'s default pivot).
     */
    val pivotInPageSlot: Offset? = null,
) {
    init {
        require(scale > 0f && scale.isFinite()) { "Scale must be finite and > 0, got $scale" }
    }
}

/**
 * Zoom- and pan-aware implementation of [ViewerCoordinateBridge].
 *
 * - When [transform] is identity (`scale = 1f`, `panOffset = Offset.Zero`,
 *   `pageOriginInViewport = Offset.Zero`), coordinates match page-slot local coordinates
 *   identically to [com.quire.pdf.feature.viewer.DefaultViewerCoordinateBridge].
 * - When [transform] has zoom/pan applied, screen-space offsets are inverted accurately into
 *   page-relative `[0f..1f]` normalized coordinates and vice versa across portrait and landscape pages.
 */
class ViewportViewerCoordinateBridge(
    val transform: PageViewportTransform = PageViewportTransform(),
) : ViewerCoordinateBridge {

    override fun screenToNormalized(offset: Offset, pageSlotSizePx: IntSize): NormalizedPoint {
        if (pageSlotSizePx.width <= 0 || pageSlotSizePx.height <= 0) {
            return NormalizedPoint(0f, 0f)
        }
        val pivot = resolvePivot(pageSlotSizePx)
        val localX = pivot.x + (offset.x - transform.pageOriginInViewport.x - transform.panOffset.x - pivot.x) / transform.scale
        val localY = pivot.y + (offset.y - transform.pageOriginInViewport.y - transform.panOffset.y - pivot.y) / transform.scale
        return NormalizedPoint(
            x = (localX / pageSlotSizePx.width.toFloat()).coerceIn(0f, 1f),
            y = (localY / pageSlotSizePx.height.toFloat()).coerceIn(0f, 1f),
        )
    }

    override fun normalizedToScreen(point: NormalizedPoint, pageSlotSizePx: IntSize): Offset {
        if (pageSlotSizePx.width <= 0 || pageSlotSizePx.height <= 0) {
            return Offset.Zero
        }
        val clamped = point.clamped()
        val pivot = resolvePivot(pageSlotSizePx)
        val localX = clamped.x * pageSlotSizePx.width.toFloat()
        val localY = clamped.y * pageSlotSizePx.height.toFloat()
        return Offset(
            x = transform.pageOriginInViewport.x + pivot.x + (localX - pivot.x) * transform.scale + transform.panOffset.x,
            y = transform.pageOriginInViewport.y + pivot.y + (localY - pivot.y) * transform.scale + transform.panOffset.y,
        )
    }

    override fun normalizedRectToScreen(
        rect: NormalizedRect,
        pageSlotSizePx: IntSize,
    ): Pair<Offset, Offset> {
        val clamped = rect.clamped()
        val topLeft = normalizedToScreen(NormalizedPoint(clamped.left, clamped.top), pageSlotSizePx)
        val bottomRight = normalizedToScreen(NormalizedPoint(clamped.right, clamped.bottom), pageSlotSizePx)
        return topLeft to bottomRight
    }

    /**
     * Converts any two opposite screen-space corners into a clamped [NormalizedRect] with
     * `left <= right` and `top <= bottom`.
     */
    fun screenRectToNormalized(
        cornerA: Offset,
        cornerB: Offset,
        pageSlotSizePx: IntSize,
    ): NormalizedRect {
        val p1 = screenToNormalized(cornerA, pageSlotSizePx)
        val p2 = screenToNormalized(cornerB, pageSlotSizePx)
        return NormalizedRect(
            left = min(p1.x, p2.x),
            top = min(p1.y, p2.y),
            right = max(p1.x, p2.x),
            bottom = max(p1.y, p2.y),
        ).clamped()
    }

    private fun resolvePivot(pageSlotSizePx: IntSize): Offset =
        transform.pivotInPageSlot ?: Offset(
            x = pageSlotSizePx.width / 2f,
            y = pageSlotSizePx.height / 2f,
        )

    companion object {
        const val DEFAULT_A4_ASPECT_RATIO: Float = 595f / 842f
        private const val MIN_ASPECT_RATIO: Float = 0.2f
        private const val MAX_ASPECT_RATIO: Float = 5.0f

        /**
         * Returns the displayed `width / height` aspect ratio of [pageInfo], accounting for
         * any remaining 90/270 degree rotation.
         */
        fun effectiveAspectRatio(pageInfo: PdfPageInfo?): Float {
            if (pageInfo == null) return DEFAULT_A4_ASPECT_RATIO
            val normalizedRotation = ((pageInfo.rotationDegrees % 180) + 180) % 180
            val swapAxes = normalizedRotation == 90
            val w = if (swapAxes) pageInfo.heightPt else pageInfo.widthPt
            val h = if (swapAxes) pageInfo.widthPt else pageInfo.heightPt
            if (w <= 0f || h <= 0f || !w.isFinite() || !h.isFinite()) {
                return DEFAULT_A4_ASPECT_RATIO
            }
            return (w / h).coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
        }

        /**
         * Computes the fit-width pixel [IntSize] for a page slot inside a container of [containerWidthPx].
         */
        fun fitPageSlotSize(containerWidthPx: Int, pageInfo: PdfPageInfo?): IntSize {
            if (containerWidthPx <= 0) return IntSize.Zero
            val aspectRatio = effectiveAspectRatio(pageInfo)
            val heightPx = (containerWidthPx.toFloat() / aspectRatio).roundToInt().coerceAtLeast(1)
            return IntSize(width = containerWidthPx, height = heightPx)
        }
    }
}
