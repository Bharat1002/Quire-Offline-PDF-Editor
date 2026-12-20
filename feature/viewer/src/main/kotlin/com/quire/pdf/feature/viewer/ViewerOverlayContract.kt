package com.quire.pdf.feature.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.NormalizedRect

/**
 * Frozen bridge between `:feature:viewer/reader` (Agent 08) and `:feature:viewer/annotation` (Agent 09).
 * Neither agent modifies this file; both program against it so the Coordinator wires them seamlessly.
 */
interface ViewerCoordinateBridge {
    /** Convert screen-local [offset] within a page slot of [pageSlotSizePx] into normalized [0f..1f] coordinates. */
    fun screenToNormalized(offset: Offset, pageSlotSizePx: IntSize): NormalizedPoint

    /** Convert normalized [point] back into screen-local pixel coordinates within [pageSlotSizePx]. */
    fun normalizedToScreen(point: NormalizedPoint, pageSlotSizePx: IntSize): Offset

    /** Convert normalized [rect] into screen-local pixel bounds (left, top, right, bottom). */
    fun normalizedRectToScreen(rect: NormalizedRect, pageSlotSizePx: IntSize): Pair<Offset, Offset>
}

object DefaultViewerCoordinateBridge : ViewerCoordinateBridge {
    override fun screenToNormalized(offset: Offset, pageSlotSizePx: IntSize): NormalizedPoint {
        if (pageSlotSizePx.width <= 0 || pageSlotSizePx.height <= 0) return NormalizedPoint(0f, 0f)
        return NormalizedPoint(
            x = (offset.x / pageSlotSizePx.width.toFloat()).coerceIn(0f, 1f),
            y = (offset.y / pageSlotSizePx.height.toFloat()).coerceIn(0f, 1f),
        )
    }

    override fun normalizedToScreen(point: NormalizedPoint, pageSlotSizePx: IntSize): Offset =
        Offset(
            x = point.x.coerceIn(0f, 1f) * pageSlotSizePx.width.toFloat(),
            y = point.y.coerceIn(0f, 1f) * pageSlotSizePx.height.toFloat(),
        )

    override fun normalizedRectToScreen(
        rect: NormalizedRect,
        pageSlotSizePx: IntSize,
    ): Pair<Offset, Offset> {
        val c = rect.clamped()
        return Offset(c.left * pageSlotSizePx.width, c.top * pageSlotSizePx.height) to
            Offset(c.right * pageSlotSizePx.width, c.bottom * pageSlotSizePx.height)
    }
}
