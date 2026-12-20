package com.quire.pdf.feature.viewer.annotation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Immutable freehand stroke captured on the visual signature drawing pad. */
data class SignatureDrawStroke(
    val points: List<Pair<Float, Float>>,
    val argbColor: Int,
    val strokeWidthPx: Float,
)

/** Tightly cropped transparent ARGB_8888 PNG output ready for local storage. */
data class EncodedSignature(
    val pngBytes: ByteArray,
    val widthPx: Int,
    val heightPx: Int,
    val aspectRatio: Float,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncodedSignature) return false
        return widthPx == other.widthPx &&
            heightPx == other.heightPx &&
            aspectRatio == other.aspectRatio &&
            pngBytes.contentEquals(other.pngBytes)
    }

    override fun hashCode(): Int {
        var result = pngBytes.contentHashCode()
        result = 31 * result + widthPx
        result = 31 * result + heightPx
        result = 31 * result + aspectRatio.hashCode()
        return result
    }

    // Never log signature bytes or pixel metadata.
    override fun toString(): String = "EncodedSignature(widthPx=$widthPx, heightPx=$heightPx)"
}

/**
 * Tightly crops drawn signature strokes to their ink bounding box and encodes
 * a transparent `ARGB_8888` PNG byte array. Never logs pixel or byte contents.
 */
object SignaturePngEncoder {

    private const val DEFAULT_PADDING_PX = 16f
    private const val DEFAULT_MAX_DIMENSION_PX = 1200
    private const val DEFAULT_MIN_DIMENSION_PX = 32

    fun encodeCroppedTransparentPng(
        strokes: List<SignatureDrawStroke>,
        paddingPx: Float = DEFAULT_PADDING_PX,
        maxDimensionPx: Int = DEFAULT_MAX_DIMENSION_PX,
        minDimensionPx: Int = DEFAULT_MIN_DIMENSION_PX,
    ): EncodedSignature? {
        val validStrokes = strokes.filter { it.points.isNotEmpty() && it.strokeWidthPx > 0f }
        if (validStrokes.isEmpty()) return null

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        for (stroke in validStrokes) {
            val halfStroke = stroke.strokeWidthPx / 2f
            for ((x, y) in stroke.points) {
                if (!x.isFinite() || !y.isFinite()) continue
                minX = min(minX, x - halfStroke)
                minY = min(minY, y - halfStroke)
                maxX = max(maxX, x + halfStroke)
                maxY = max(maxY, y + halfStroke)
            }
        }

        if (!minX.isFinite() || !minY.isFinite() || !maxX.isFinite() || !maxY.isFinite()) {
            return null
        }

        val pad = paddingPx.coerceAtLeast(0f)
        val cropLeft = floor((minX - pad).toDouble()).toFloat()
        val cropTop = floor((minY - pad).toDouble()).toFloat()
        val cropRight = ceil((maxX + pad).toDouble()).toFloat()
        val cropBottom = ceil((maxY + pad).toDouble()).toFloat()

        val rawWidth = (cropRight - cropLeft).coerceAtLeast(1f)
        val rawHeight = (cropBottom - cropTop).coerceAtLeast(1f)

        val safeMaxDim = maxDimensionPx.coerceAtLeast(minDimensionPx)
        val longestRaw = max(rawWidth, rawHeight)
        val scale = if (longestRaw > safeMaxDim) {
            safeMaxDim / longestRaw
        } else {
            1f
        }

        val outWidth = ceil((rawWidth * scale).toDouble()).toInt().coerceIn(minDimensionPx, safeMaxDim)
        val outHeight = ceil((rawHeight * scale).toDouble()).toInt().coerceIn(minDimensionPx, safeMaxDim)

        // Center content if minDimensionPx forced extra margin on one axis.
        val offsetX = (outWidth - rawWidth * scale) / 2f
        val offsetY = (outHeight - rawHeight * scale) / 2f

        val bitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(Color.TRANSPARENT)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }

            for (stroke in validStrokes) {
                paint.color = stroke.argbColor
                paint.strokeWidth = (stroke.strokeWidthPx * scale).coerceAtLeast(1.5f)
                val transformed = stroke.points.mapNotNull { (x, y) ->
                    if (!x.isFinite() || !y.isFinite()) {
                        null
                    } else {
                        ((x - cropLeft) * scale + offsetX) to ((y - cropTop) * scale + offsetY)
                    }
                }
                drawSmoothedStroke(canvas, paint, transformed)
            }

            val out = ByteArrayOutputStream()
            val compressed = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            if (!compressed) return null
            val bytes = out.toByteArray()
            if (bytes.isEmpty()) return null

            EncodedSignature(
                pngBytes = bytes,
                widthPx = outWidth,
                heightPx = outHeight,
                aspectRatio = outWidth.toFloat() / outHeight.toFloat(),
            )
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    private fun drawSmoothedStroke(
        canvas: Canvas,
        paint: Paint,
        points: List<Pair<Float, Float>>,
    ) {
        when (points.size) {
            0 -> return
            1 -> {
                val (x, y) = points[0]
                val dotPaint = Paint(paint).apply { style = Paint.Style.FILL }
                canvas.drawCircle(x, y, paint.strokeWidth / 2f, dotPaint)
            }
            2 -> {
                canvas.drawLine(
                    points[0].first,
                    points[0].second,
                    points[1].first,
                    points[1].second,
                    paint,
                )
            }
            else -> {
                val path = Path().apply {
                    moveTo(points[0].first, points[0].second)
                    for (i in 1 until points.size - 1) {
                        val ctrl = points[i]
                        val next = points[i + 1]
                        val midX = (ctrl.first + next.first) / 2f
                        val midY = (ctrl.second + next.second) / 2f
                        quadTo(ctrl.first, ctrl.second, midX, midY)
                    }
                    lineTo(points.last().first, points.last().second)
                }
                canvas.drawPath(path, paint)
            }
        }
    }
}
