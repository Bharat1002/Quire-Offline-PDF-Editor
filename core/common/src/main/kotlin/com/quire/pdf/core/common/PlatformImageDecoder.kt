package com.quire.pdf.core.common

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Strictly offline, Android 15+ native image decoder shared across creation, scanner, and PDF mutation.
 *
 * Uses [ImageDecoder] as primary decoder so modern Android camera and Photo Picker formats
 * (JPEG, PNG, WebP, HEIC/HEIF, AVIF, BMP, GIF, 10-bit UltraHDR, Display P3) decode in a single pass
 * with automatic EXIF orientation, software sRGB `ARGB_8888` output (safe for `Canvas` and PDFBox),
 * partial-image resilience, and memory-bounded target sizing.
 *
 * Falls back transparently to single-pass scratch spooling + [BitmapFactory] + [ExifInterface]
 * for one-shot non-seekable `content://` pipes or JVM Robolectric tests.
 */
object PlatformImageDecoder {

    private const val MAX_SPOOL_BYTES: Long = 100L * 1024L * 1024L
    private const val STREAM_BUFFER_BYTES: Int = 64 * 1024
    private const val DECODE_SPOOL_DIR: String = "scratch/img-decode"

    /**
     * Decodes [uri] (`content://` or `file://`) into an upright, software-backed `ARGB_8888` sRGB
     * [Bitmap] whose longest edge does not exceed [maxEdgePx] (when `maxEdgePx > 0`).
     *
     * Must be called on an I/O thread. Returns `null` only if the URI cannot be opened or decoded
     * by any platform codec.
     */
    fun decodeSoftwareBitmap(
        context: Context,
        uri: Uri,
        maxEdgePx: Int,
    ): Bitmap? {
        if (ContentResolver.SCHEME_FILE.equals(uri.scheme, ignoreCase = true)) {
            val path = uri.path ?: return null
            return decodeFileSoftwareBitmap(File(path), maxEdgePx)
        }

        // Primary: native Android 15 ImageDecoder directly from ContentResolver (seekable AFD,
        // supports HEIC/HEIF/AVIF/UltraHDR/JPEG/PNG/WebP and applies EXIF automatically).
        val direct = runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            decodeFromImageDecoderSource(source, maxEdgePx)
        }.getOrNull()
        if (direct != null) {
            return direct
        }

        // Fallback: spool one-shot / non-seekable content:// streams ONCE into a disposable
        // temp file, then decode with ImageDecoder -> BitmapFactory + ExifInterface.
        return decodeViaSinglePassSpool(context, uri, maxEdgePx)
    }

    /**
     * Decodes a local [file] into an upright, software-backed `ARGB_8888` sRGB [Bitmap]
     * bounded to [maxEdgePx].
     */
    fun decodeFileSoftwareBitmap(
        file: File,
        maxEdgePx: Int,
    ): Bitmap? {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null

        val decodedByPlatform = runCatching {
            val source = ImageDecoder.createSource(file)
            decodeFromImageDecoderSource(source, maxEdgePx)
        }.getOrNull()
        if (decodedByPlatform != null) {
            return decodedByPlatform
        }

        return decodeFileWithBitmapFactory(file, maxEdgePx)
    }

    private fun decodeFromImageDecoderSource(
        source: ImageDecoder.Source,
        maxEdgePx: Int,
    ): Bitmap? {
        val raw = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_DEFAULT
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            decoder.setOnPartialImageListener { true }

            val srcW = info.size.width
            val srcH = info.size.height
            val longest = max(srcW, srcH)
            if (maxEdgePx > 0 && longest > maxEdgePx && srcW > 0 && srcH > 0) {
                val scale = maxEdgePx.toFloat() / longest.toFloat()
                val targetW = (srcW * scale).roundToInt().coerceAtLeast(1)
                val targetH = (srcH * scale).roundToInt().coerceAtLeast(1)
                decoder.setTargetSize(targetW, targetH)
            }
        }
        return normalizeSoftwareArgb8888(raw, maxEdgePx)
    }

    private fun decodeViaSinglePassSpool(
        context: Context,
        uri: Uri,
        maxEdgePx: Int,
    ): Bitmap? {
        val spoolDir = File(context.cacheDir, DECODE_SPOOL_DIR).apply { mkdirs() }
        val tempFile = File(spoolDir, "img_${UUID.randomUUID()}.tmp")
        return try {
            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(STREAM_BUFFER_BYTES)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > MAX_SPOOL_BYTES) {
                            return null
                        }
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                    total
                }
            } ?: return null

            if (copied <= 0L) return null
            decodeFileSoftwareBitmap(tempFile, maxEdgePx)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    private fun decodeFileWithBitmapFactory(
        file: File,
        maxEdgePx: Int,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = if (maxEdgePx > 0) computeSampleSize(rawW, rawH, maxEdgePx) else 1
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null

        val oriented = applyExifOrientation(file, decoded)
        return normalizeSoftwareArgb8888(oriented, maxEdgePx)
    }

    private fun applyExifOrientation(file: File, source: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(file).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = buildExifMatrix(orientation) ?: return source
        return try {
            val transformed = Bitmap.createBitmap(
                source,
                0,
                0,
                source.width,
                source.height,
                matrix,
                true,
            )
            if (transformed !== source && !source.isRecycled) {
                source.recycle()
            }
            transformed
        } catch (_: Throwable) {
            source
        }
    }

    private fun normalizeSoftwareArgb8888(bitmap: Bitmap, maxEdgePx: Int): Bitmap? {
        if (bitmap.width <= 0 || bitmap.height <= 0) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return null
        }

        var current = bitmap
        if (current.config != Bitmap.Config.ARGB_8888) {
            val copied = current.copy(Bitmap.Config.ARGB_8888, false)
            if (copied != null) {
                if (!current.isRecycled) current.recycle()
                current = copied
            }
        }

        val longest = max(current.width, current.height)
        if (maxEdgePx > 0 && longest > maxEdgePx) {
            val scale = maxEdgePx.toFloat() / longest.toFloat()
            val targetW = (current.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (current.height * scale).roundToInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(current, targetW, targetH, true)
            if (scaled !== current && !current.isRecycled) {
                current.recycle()
            }
            current = scaled
        }

        return current
    }

    internal fun computeSampleSize(srcWidth: Int, srcHeight: Int, maxEdgePx: Int): Int {
        var sample = 1
        var longest = max(srcWidth, srcHeight)
        while (longest / 2 >= maxEdgePx.coerceAtLeast(1)) {
            sample *= 2
            longest /= 2
        }
        return sample.coerceAtLeast(1)
    }

    private fun buildExifMatrix(orientation: Int): Matrix? {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return null
        }
        return matrix
    }
}
