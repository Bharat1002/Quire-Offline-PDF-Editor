package com.quire.pdf.feature.tools.creation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.LruCache
import com.quire.pdf.core.common.QuireDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * Result of decoding a local image URI into a downsampled thumbnail bitmap.
 */
internal sealed interface ThumbnailDecodeResult {
    data class Ready(val bitmap: Bitmap) : ThumbnailDecodeResult
    data object UnsupportedOrCorrupt : ThumbnailDecodeResult
}

/**
 * Offline, zero-network thumbnail decoder backed by platform [BitmapFactory] (`inSampleSize`)
 * and a byte-capped [LruCache].
 *
 * Ownership safety: evicted bitmaps are intentionally NOT recycled so any Compose `ImageBitmap`
 * still referencing a bitmap on the UI thread remains valid until GC reclaims it.
 */
internal class LocalImageThumbnailLoader(
    private val appContext: Context,
    private val dispatchers: QuireDispatchers,
    maxCacheBytes: Int = DEFAULT_THUMBNAIL_CACHE_BYTES,
) {
    private val cache = object : LruCache<String, Bitmap>(maxCacheBytes.coerceAtLeast(1_024 * 1_024)) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }

    suspend fun loadThumbnail(
        uriString: String,
        targetSizePx: Int = DEFAULT_THUMBNAIL_SIZE_PX,
    ): ThumbnailDecodeResult {
        val cacheKey = "$uriString@$targetSizePx"
        cache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) {
                return ThumbnailDecodeResult.Ready(cached)
            }
        }

        return withContext(dispatchers.io) {
            try {
                val uri = Uri.parse(uriString)
                val decoded = decodeDownsampledBitmap(uri, targetSizePx)
                    ?: return@withContext ThumbnailDecodeResult.UnsupportedOrCorrupt
                val oriented = applyExifOrientation(uri, decoded)
                cache.put(cacheKey, oriented)
                ThumbnailDecodeResult.Ready(oriented)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                ThumbnailDecodeResult.UnsupportedOrCorrupt
            }
        }
    }

    fun clearCache() {
        cache.evictAll()
    }

    private fun decodeDownsampledBitmap(uri: Uri, targetSizePx: Int): Bitmap? {
        val resolver = appContext.contentResolver
        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOptions)
        } ?: return null

        val srcWidth = boundsOptions.outWidth
        val srcHeight = boundsOptions.outHeight
        if (srcWidth <= 0 || srcHeight <= 0) {
            return null
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(srcWidth, srcHeight, targetSizePx, targetSizePx)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        }
    }

    private fun applyExifOrientation(uri: Uri, source: Bitmap): Bitmap {
        val orientation = try {
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }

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
            else -> return source
        }

        return try {
            val transformed = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            if (transformed !== source) {
                source.recycle()
            }
            transformed
        } catch (_: Throwable) {
            source
        }
    }

    companion object {
        const val DEFAULT_THUMBNAIL_SIZE_PX: Int = 360
        const val DEFAULT_THUMBNAIL_CACHE_BYTES: Int = 16 * 1_024 * 1_024

        internal fun calculateInSampleSize(
            srcWidth: Int,
            srcHeight: Int,
            reqWidth: Int,
            reqHeight: Int,
        ): Int {
            var inSampleSize = 1
            val safeReqW = reqWidth.coerceAtLeast(1)
            val safeReqH = reqHeight.coerceAtLeast(1)
            if (srcHeight > safeReqH || srcWidth > safeReqW) {
                val halfHeight = srcHeight / 2
                val halfWidth = srcWidth / 2
                while (
                    (halfHeight / inSampleSize) >= safeReqH &&
                    (halfWidth / inSampleSize) >= safeReqW
                ) {
                    inSampleSize *= 2
                }
                // Guard extreme aspect ratios against huge allocations
                val maxDim = max(srcWidth, srcHeight)
                while (maxDim / inSampleSize > max(safeReqW, safeReqH) * 4) {
                    inSampleSize *= 2
                }
            }
            return inSampleSize.coerceAtLeast(1)
        }
    }
}
