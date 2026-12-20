package com.quire.pdf.feature.viewer.annotation

import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.NormalizedRect
import com.quire.pdf.core.model.PdfAnnotationCommand
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Pure geometry and hit-testing utilities operating strictly in normalized [0f..1f]
 * top-left page coordinates so interactions stay consistent across zoom levels and
 * page rotations.
 */
object AnnotationHitTester {

    /**
     * Returns the ID of the top-most Quire-created [PdfAnnotationCommand] on the page
     * intersecting [tapNormalized], or `null` if nothing was hit.
     */
    fun findHitCommandId(
        pageCommands: List<PdfAnnotationCommand>,
        tapNormalized: NormalizedPoint,
        hitRadiusNormalized: Float = 0.032f,
    ): String? {
        val tap = tapNormalized.clamped()
        val radius = hitRadiusNormalized.coerceAtLeast(0.005f)

        for (command in pageCommands.asReversed()) {
            val hit = when (command) {
                is PdfAnnotationCommand.InkStroke -> isPointNearStroke(command, tap, radius)
                is PdfAnnotationCommand.TextBox -> isPointInExpandedRect(command.boundsNormalized, tap, padding = 0.014f)
                is PdfAnnotationCommand.SignatureStamp -> isPointInRotatedRect(
                    rect = command.boundsNormalized,
                    rotationDegrees = command.rotationDegrees,
                    point = tap,
                    padding = 0.014f,
                )
            }
            if (hit) return command.id
        }
        return null
    }

    private fun isPointNearStroke(
        stroke: PdfAnnotationCommand.InkStroke,
        point: NormalizedPoint,
        baseRadius: Float,
    ): Boolean {
        val pts = stroke.points
        if (pts.isEmpty()) return false
        val effectiveRadius = max(baseRadius, stroke.strokeWidthFraction * 0.75f)
        if (pts.size == 1) {
            return hypot(point.x - pts[0].x, point.y - pts[0].y) <= effectiveRadius
        }
        for (i in 0 until pts.size - 1) {
            val dist = pointToSegmentDistance(
                px = point.x,
                py = point.y,
                ax = pts[i].x,
                ay = pts[i].y,
                bx = pts[i + 1].x,
                by = pts[i + 1].y,
            )
            if (dist <= effectiveRadius) return true
        }
        return false
    }

    private fun isPointInExpandedRect(
        rect: NormalizedRect,
        point: NormalizedPoint,
        padding: Float,
    ): Boolean {
        val clamped = rect.clamped()
        return point.x >= (clamped.left - padding) &&
            point.x <= (clamped.right + padding) &&
            point.y >= (clamped.top - padding) &&
            point.y <= (clamped.bottom + padding)
    }

    private fun isPointInRotatedRect(
        rect: NormalizedRect,
        rotationDegrees: Float,
        point: NormalizedPoint,
        padding: Float,
    ): Boolean {
        val clamped = rect.clamped()
        if (rotationDegrees == 0f) {
            return isPointInExpandedRect(clamped, point, padding)
        }
        val cx = (clamped.left + clamped.right) / 2f
        val cy = (clamped.top + clamped.bottom) / 2f
        val rad = (-rotationDegrees.toDouble()) * (PI / 180.0)
        val dx = (point.x - cx).toDouble()
        val dy = (point.y - cy).toDouble()
        val rx = (dx * cos(rad) - dy * sin(rad) + cx).toFloat()
        val ry = (dx * sin(rad) + dy * cos(rad) + cy).toFloat()
        return isPointInExpandedRect(clamped, NormalizedPoint(rx, ry), padding)
    }

    internal fun pointToSegmentDistance(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
    ): Float {
        val vx = bx - ax
        val vy = by - ay
        val wx = px - ax
        val wy = py - ay
        val lenSq = vx * vx + vy * vy
        if (lenSq <= 1e-10f) {
            return hypot(px - ax, py - ay)
        }
        val t = ((wx * vx + wy * vy) / lenSq).coerceIn(0f, 1f)
        val projX = ax + t * vx
        val projY = ay + t * vy
        return hypot(px - projX, py - projY)
    }
}

/**
 * Pure normalized-space layout math for interactive text boxes and visual signature stamps.
 */
object AnnotationPlacementMath {

    const val MIN_STAMP_WIDTH: Float = 0.08f
    const val MIN_STAMP_HEIGHT: Float = 0.04f
    const val MAX_STAMP_WIDTH: Float = 0.90f
    const val MAX_STAMP_HEIGHT: Float = 0.65f

    /**
     * Computes a centered default [NormalizedRect] for a visual signature stamp
     * respecting its [signatureAspectRatio] (`width / height`) on a page with
     * [pageAspectRatio] (`width / height`).
     */
    fun defaultSignatureBounds(
        signatureAspectRatio: Float,
        pageAspectRatio: Float = 595f / 842f,
        center: NormalizedPoint = NormalizedPoint(0.5f, 0.5f),
        targetWidthFraction: Float = 0.34f,
    ): NormalizedRect {
        val safeSigAspect = if (signatureAspectRatio.isFinite() && signatureAspectRatio > 0f) {
            signatureAspectRatio.coerceIn(0.25f, 8f)
        } else {
            2.5f
        }
        val safePageAspect = if (pageAspectRatio.isFinite() && pageAspectRatio > 0f) {
            pageAspectRatio.coerceIn(0.25f, 4f)
        } else {
            595f / 842f
        }

        var w = targetWidthFraction.coerceIn(MIN_STAMP_WIDTH, MAX_STAMP_WIDTH)
        // Normalized height = (w * pageWidth / sigAspect) / pageHeight = w * pageAspect / sigAspect
        var h = (w * safePageAspect) / safeSigAspect
        if (h > MAX_STAMP_HEIGHT) {
            h = MAX_STAMP_HEIGHT
            w = ((h * safeSigAspect) / safePageAspect).coerceIn(MIN_STAMP_WIDTH, MAX_STAMP_WIDTH)
        } else if (h < MIN_STAMP_HEIGHT) {
            h = MIN_STAMP_HEIGHT
        }

        val cx = center.x.coerceIn(w / 2f, 1f - w / 2f)
        val cy = center.y.coerceIn(h / 2f, 1f - h / 2f)
        return NormalizedRect(
            left = cx - w / 2f,
            top = cy - h / 2f,
            right = cx + w / 2f,
            bottom = cy + h / 2f,
        ).clamped()
    }

    /** Translates [bounds] by normalized delta (`dx`, `dy`), keeping its width and height inside `[0f..1f]`. */
    fun translateClamped(
        bounds: NormalizedRect,
        dx: Float,
        dy: Float,
    ): NormalizedRect {
        val c = bounds.clamped()
        val w = c.width
        val h = c.height
        val newLeft = (c.left + dx).coerceIn(0f, (1f - w).coerceAtLeast(0f))
        val newTop = (c.top + dy).coerceIn(0f, (1f - h).coerceAtLeast(0f))
        return NormalizedRect(
            left = newLeft,
            top = newTop,
            right = (newLeft + w).coerceAtMost(1f),
            bottom = (newTop + h).coerceAtMost(1f),
        )
    }

    /**
     * Resizes [bounds] from the bottom-right handle while keeping the top-left corner anchored
     * and preserving [signatureAspectRatio] when possible.
     */
    fun resizeFromBottomRight(
        bounds: NormalizedRect,
        dx: Float,
        dy: Float,
        signatureAspectRatio: Float,
        pageAspectRatio: Float = 595f / 842f,
    ): NormalizedRect {
        val c = bounds.clamped()
        val safeSigAspect = if (signatureAspectRatio.isFinite() && signatureAspectRatio > 0f) {
            signatureAspectRatio.coerceIn(0.25f, 8f)
        } else {
            2.5f
        }
        val safePageAspect = if (pageAspectRatio.isFinite() && pageAspectRatio > 0f) {
            pageAspectRatio.coerceIn(0.25f, 4f)
        } else {
            595f / 842f
        }

        val maxW = (1f - c.left).coerceAtLeast(MIN_STAMP_WIDTH)
        val maxH = (1f - c.top).coerceAtLeast(MIN_STAMP_HEIGHT)

        val candidateW = if (kotlin.math.abs(dx) >= kotlin.math.abs(dy)) {
            c.width + dx
        } else {
            ((c.height + dy) * safeSigAspect) / safePageAspect
        }

        var w = candidateW.coerceIn(MIN_STAMP_WIDTH, minOf(MAX_STAMP_WIDTH, maxW))
        var h = (w * safePageAspect) / safeSigAspect
        if (h > minOf(MAX_STAMP_HEIGHT, maxH)) {
            h = minOf(MAX_STAMP_HEIGHT, maxH)
            w = ((h * safeSigAspect) / safePageAspect).coerceIn(MIN_STAMP_WIDTH, minOf(MAX_STAMP_WIDTH, maxW))
        } else if (h < MIN_STAMP_HEIGHT) {
            h = MIN_STAMP_HEIGHT
        }

        return NormalizedRect(
            left = c.left,
            top = c.top,
            right = (c.left + w).coerceAtMost(1f),
            bottom = (c.top + h).coerceAtMost(1f),
        ).clamped()
    }

    /** Normalizes any rotation angle into `(-180f, 180f]`. */
    fun normalizeAngleDegrees(degrees: Float): Float {
        if (!degrees.isFinite()) return 0f
        var angle = degrees % 360f
        if (angle > 180f) angle -= 360f
        if (angle <= -180f) angle += 360f
        return angle
    }

    /** Builds default normalized bounds for a text box anchored at [anchorNormalized]. */
    fun defaultTextBoxBounds(
        anchorNormalized: NormalizedPoint,
        text: String,
        fontSizePt: Float,
    ): NormalizedRect {
        val anchor = anchorNormalized.clamped()
        val width = 0.44f
        val lineCount = text.lines().sumOf { line ->
            max(1, (line.length / 28) + 1)
        }.coerceIn(1, 12)
        val lineHeightNorm = (fontSizePt * 1.35f / 842f).coerceIn(0.018f, 0.06f)
        val height = (lineCount * lineHeightNorm + 0.02f).coerceIn(0.05f, 0.55f)

        val left = anchor.x.coerceIn(0.02f, (1f - width - 0.02f).coerceAtLeast(0.02f))
        val top = anchor.y.coerceIn(0.02f, (1f - height - 0.02f).coerceAtLeast(0.02f))
        return NormalizedRect(
            left = left,
            top = top,
            right = (left + width).coerceAtMost(0.98f),
            bottom = (top + height).coerceAtMost(0.98f),
        ).clamped()
    }
}

/**
 * Lightweight distance-based decimation for freehand strokes so rapid touch sampling
 * produces smooth, compact normalized point lists.
 */
object StrokePathSmoother {
    fun decimate(
        points: List<NormalizedPoint>,
        minDistanceNormalized: Float = 0.002f,
    ): List<NormalizedPoint> {
        if (points.size <= 2) return points.map { it.clamped() }
        val minDist = minDistanceNormalized.coerceAtLeast(0f)
        val result = ArrayList<NormalizedPoint>(points.size)
        val first = points.first().clamped()
        result.add(first)
        var prev = first

        for (i in 1 until points.size - 1) {
            val current = points[i].clamped()
            if (hypot(current.x - prev.x, current.y - prev.y) >= minDist) {
                result.add(current)
                prev = current
            }
        }
        val last = points.last().clamped()
        if (result.last() != last) {
            result.add(last)
        }
        return result
    }
}
