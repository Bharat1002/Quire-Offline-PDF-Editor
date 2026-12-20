package com.quire.pdf.feature.home

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.quire.pdf.core.common.QuireDispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Process-scoped byte-capped in-memory cache for locally persisted cover thumbnails.
 *
 * Strictly loads pre-rendered files from [thumbnailsDir] on `dispatchers.io`—never opens or
 * parses PDFs on Home startup, and never calls `Bitmap.recycle()` while Compose may still draw
 * an `ImageBitmap` reference.
 */
internal object LocalCoverThumbnailCache {
    private const val MAX_CACHE_BYTES: Int = 4 * 1024 * 1024 // 4 MiB
    private const val MAX_TARGET_PX: Int = 240

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            value.allocationByteCount.coerceAtLeast(1)
    }

    fun get(key: String): Bitmap? = cache.get(key)

    fun evictAll() {
        cache.evictAll()
    }

    suspend fun loadOrNull(
        thumbnailKey: String,
        thumbnailsDir: File,
        dispatchers: QuireDispatchers,
    ): Bitmap? {
        cache.get(thumbnailKey)?.let { return it }
        return withContext(dispatchers.io) {
            val file = resolveSafeThumbnailFile(thumbnailsDir, thumbnailKey) ?: return@withContext null
            if (!file.exists() || !file.isFile) return@withContext null
            decodeSampledBitmap(file, MAX_TARGET_PX)?.also { decoded ->
                cache.put(thumbnailKey, decoded)
            }
        }
    }

    private fun resolveSafeThumbnailFile(dir: File, key: String): File? {
        if (key.isBlank() || key.contains('/') || key.contains('\\') || key.contains("..")) {
            return null
        }
        val candidate = File(dir, key)
        return try {
            val dirPath = dir.canonicalPath
            val filePath = candidate.canonicalPath
            if (filePath.startsWith(dirPath + File.separator)) candidate else null
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeSampledBitmap(file: File, maxDimPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while ((bounds.outWidth / sampleSize) > maxDimPx * 2 ||
                (bounds.outHeight / sampleSize) > maxDimPx * 2
            ) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
        } catch (_: Exception) {
            null
        }
    }
}

@Composable
internal fun LocalCoverThumbnail(
    thumbnailKey: String,
    thumbnailsDir: File,
    dispatchers: QuireDispatchers,
    contentDescription: String?,
    fallback: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bitmap by produceState<Bitmap?>(
        initialValue = LocalCoverThumbnailCache.get(thumbnailKey),
        key1 = thumbnailKey,
        key2 = thumbnailsDir,
    ) {
        if (value == null) {
            value = LocalCoverThumbnailCache.loadOrNull(
                thumbnailKey = thumbnailKey,
                thumbnailsDir = thumbnailsDir,
                dispatchers = dispatchers,
            )
        }
    }

    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier.fillMaxSize(),
        )
    } else {
        fallback()
    }
}
