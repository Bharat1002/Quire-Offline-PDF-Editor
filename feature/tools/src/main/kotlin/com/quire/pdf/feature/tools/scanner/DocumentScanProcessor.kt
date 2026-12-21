package com.quire.pdf.feature.tools.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.RotationDegrees
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

enum class ScanFilter(val label: String) {
    ORIGINAL("Original"),
    MAGIC_COLOR("Magic Color"),
    GRAYSCALE("Grayscale"),
    BW_CRISP("B&W Crisp"),
}

/** Normalized [0f..1f] 4-corner document boundary in clockwise order: TL, TR, BR, BL. */
data class QuadCorners(
    val topLeft: NormalizedPoint = NormalizedPoint(0.08f, 0.08f),
    val topRight: NormalizedPoint = NormalizedPoint(0.92f, 0.08f),
    val bottomRight: NormalizedPoint = NormalizedPoint(0.92f, 0.92f),
    val bottomLeft: NormalizedPoint = NormalizedPoint(0.08f, 0.92f),
) {
    fun clamped(): QuadCorners = QuadCorners(
        topLeft = topLeft.clamped(),
        topRight = topRight.clamped(),
        bottomRight = bottomRight.clamped(),
        bottomLeft = bottomLeft.clamped(),
    )

    companion object {
        val FullFrame = QuadCorners(
            topLeft = NormalizedPoint(0f, 0f),
            topRight = NormalizedPoint(1f, 0f),
            bottomRight = NormalizedPoint(1f, 1f),
            bottomLeft = NormalizedPoint(0f, 1f),
        )
    }
}

interface DocumentScanImageProcessor {
    suspend fun processScanToFile(
        sourceUri: Uri,
        corners: QuadCorners,
        filter: ScanFilter,
        rotation: RotationDegrees,
    ): File?

    fun deleteScratchFiles(files: Collection<File>)
}

/**
 * Zero-OpenCV offline perspective warp & local document filter processor.
 *
 * Uses Android's native `Matrix.setPolyToPoly` projective transform + `ColorMatrix`
 * document enhancement filters with bounded memory decoding (<= 2480 px long edge).
 */
class PlatformDocumentScanProcessor(
    private val appContext: Context,
    private val stagingStore: StagingAndPendingStore,
    private val dispatchers: QuireDispatchers,
) : DocumentScanImageProcessor {

    private fun scansScratchDir(): File = File(stagingStore.scratchDir(), "scans").apply { mkdirs() }

    override suspend fun processScanToFile(
        sourceUri: Uri,
        corners: QuadCorners,
        filter: ScanFilter,
        rotation: RotationDegrees,
    ): File? = withContext(dispatchers.default) {
        currentCoroutineContext().ensureActive()
        val decoded = withContext(dispatchers.io) {
            decodeBoundedExifBitmap(sourceUri, MAX_SCAN_EDGE_PX)
        } ?: return@withContext null

        var warped: Bitmap? = null
        var rotated: Bitmap? = null
        try {
            currentCoroutineContext().ensureActive()
            warped = warpAndFilterBitmap(decoded, corners.clamped(), filter)
            currentCoroutineContext().ensureActive()
            rotated = if (rotation == RotationDegrees.DEG_0) {
                warped
            } else {
                rotateBitmap(warped, rotation.degrees.toFloat())
            }

            withContext(dispatchers.io) {
                currentCoroutineContext().ensureActive()
                val outFile = File(scansScratchDir(), "scan_${UUID.randomUUID()}.jpg")
                FileOutputStream(outFile).use { fos ->
                    val ok = rotated.compress(Bitmap.CompressFormat.JPEG, OUTPUT_JPEG_QUALITY, fos)
                    fos.flush()
                    if (!ok) {
                        runCatching { outFile.delete() }
                        return@withContext null
                    }
                }
                outFile
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        } finally {
            if (rotated != null && rotated !== warped && !rotated.isRecycled) rotated.recycle()
            if (warped != null && warped !== decoded && !warped.isRecycled) warped.recycle()
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    override fun deleteScratchFiles(files: Collection<File>) {
        files.forEach { file ->
            runCatching { if (file.exists()) file.delete() }
        }
    }

    private fun decodeBoundedExifBitmap(uri: Uri, maxEdgePx: Int): Bitmap? {
        val resolver = appContext.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxEdgePx)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val exifRotation = readExifRotationDegrees(uri)
        if (exifRotation == 0f) return raw
        val oriented = rotateBitmap(raw, exifRotation)
        if (oriented !== raw && !raw.isRecycled) raw.recycle()
        return oriented
    }

    private fun readExifRotationDegrees(uri: Uri): Float = try {
        appContext.contentResolver.openInputStream(uri)?.use { stream ->
            when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
    } catch (_: Throwable) {
        0f
    }

    companion object {
        const val MAX_SCAN_EDGE_PX: Int = 2_480
        const val OUTPUT_JPEG_QUALITY: Int = 88

        internal fun computeSampleSize(srcWidth: Int, srcHeight: Int, maxEdgePx: Int): Int {
            var sample = 1
            var longest = max(srcWidth, srcHeight)
            while (longest / 2 >= maxEdgePx) {
                sample *= 2
                longest /= 2
            }
            return sample.coerceAtLeast(1)
        }

        internal fun computeWarpedDimensions(
            srcWidth: Int,
            srcHeight: Int,
            corners: QuadCorners,
            maxEdgePx: Int = MAX_SCAN_EDGE_PX,
        ): Pair<Int, Int> {
            val c = corners.clamped()
            val w = srcWidth.coerceAtLeast(1).toFloat()
            val h = srcHeight.coerceAtLeast(1).toFloat()

            val topW = hypot((c.topRight.x - c.topLeft.x) * w, (c.topRight.y - c.topLeft.y) * h)
            val botW = hypot((c.bottomRight.x - c.bottomLeft.x) * w, (c.bottomRight.y - c.bottomLeft.y) * h)
            val leftH = hypot((c.bottomLeft.x - c.topLeft.x) * w, (c.bottomLeft.y - c.topLeft.y) * h)
            val rightH = hypot((c.bottomRight.x - c.topRight.x) * w, (c.bottomRight.y - c.topRight.y) * h)

            var outW = max(topW, botW).coerceAtLeast(64f)
            var outH = max(leftH, rightH).coerceAtLeast(64f)
            val longest = max(outW, outH)
            if (longest > maxEdgePx) {
                val scale = maxEdgePx / longest
                outW *= scale
                outH *= scale
            }
            return outW.roundToInt().coerceAtLeast(1) to outH.roundToInt().coerceAtLeast(1)
        }

        internal fun buildFilterColorMatrix(filter: ScanFilter): ColorMatrix? = when (filter) {
            ScanFilter.ORIGINAL -> null
            ScanFilter.MAGIC_COLOR -> {
                // Boosts contrast and gently lifts white paper background while keeping ink vivid
                val contrast = 1.32f
                val translate = (-0.5f * contrast + 0.5f) * 255f + 10f
                val sat = ColorMatrix().apply { setSaturation(1.18f) }
                val con = ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                )
                ColorMatrix().apply { setConcat(con, sat) }
            }
            ScanFilter.GRAYSCALE -> ColorMatrix().apply {
                setSaturation(0f)
                val contrast = 1.25f
                val translate = (-0.5f * contrast + 0.5f) * 255f + 6f
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            contrast, 0f, 0f, 0f, translate,
                            0f, contrast, 0f, 0f, translate,
                            0f, 0f, contrast, 0f, translate,
                            0f, 0f, 0f, 1f, 0f,
                        ),
                    ),
                )
            }
            ScanFilter.BW_CRISP -> {
                // High-contrast crisp black-and-white document transform
                val gray = ColorMatrix().apply { setSaturation(0f) }
                val contrast = 2.6f
                val translate = (-0.52f * contrast + 0.5f) * 255f
                val thresholdBoost = ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                )
                ColorMatrix().apply { setConcat(thresholdBoost, gray) }
            }
        }

        internal fun warpAndFilterBitmap(
            source: Bitmap,
            corners: QuadCorners,
            filter: ScanFilter,
            maxEdgePx: Int = MAX_SCAN_EDGE_PX,
        ): Bitmap {
            val c = corners.clamped()
            val (outW, outH) = computeWarpedDimensions(source.width, source.height, c, maxEdgePx)
            val srcPts = floatArrayOf(
                c.topLeft.x * source.width, c.topLeft.y * source.height,
                c.topRight.x * source.width, c.topRight.y * source.height,
                c.bottomRight.x * source.width, c.bottomRight.y * source.height,
                c.bottomLeft.x * source.width, c.bottomLeft.y * source.height,
            )
            val dstPts = floatArrayOf(
                0f, 0f,
                outW.toFloat(), 0f,
                outW.toFloat(), outH.toFloat(),
                0f, outH.toFloat(),
            )
            val matrix = Matrix().apply {
                setPolyToPoly(srcPts, 0, dstPts, 0, 4)
            }

            val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                buildFilterColorMatrix(filter)?.let { cm ->
                    colorFilter = ColorMatrixColorFilter(cm)
                }
            }
            canvas.drawBitmap(source, matrix, paint)
            return output
        }

        private fun rotateBitmap(source: Bitmap, degrees: Float): Bitmap {
            val matrix = Matrix().apply { postRotate(degrees) }
            return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        }
    }
}
