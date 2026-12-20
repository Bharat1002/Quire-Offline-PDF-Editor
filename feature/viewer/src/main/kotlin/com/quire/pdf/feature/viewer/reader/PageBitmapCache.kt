package com.quire.pdf.feature.viewer.reader

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cache key identifying a rendered PDF page at a specific target width.
 */
data class PageCacheKey(
    val pageIndex: Int,
    val targetWidthPx: Int,
    val documentKey: String = "",
)

/**
 * Immutable snapshot of [PageBitmapCache] memory usage and hit/miss statistics.
 */
data class PageCacheMetrics(
    val sizeBytes: Int,
    val maxBytes: Int,
    val entryCount: Int,
    val hitCount: Int,
    val missCount: Int,
    val evictionCount: Int,
) {
    val utilizationFraction: Float
        get() = if (maxBytes <= 0) 0f else (sizeBytes.toFloat() / maxBytes.toFloat()).coerceIn(0f, 1f)
}

/**
 * Byte-capped in-memory LRU cache for rendered PDF page bitmaps.
 *
 * **Ownership Safety Rule:** This cache NEVER calls [Bitmap.recycle] on evicted or removed entries.
 * Compose's `ImageBitmap` may still reference a bitmap during an in-flight draw frame; allowing
 * ART's garbage collector to reclaim unreferenced bitmaps prevents recycled-bitmap draw crashes.
 */
class PageBitmapCache(
    val maxBytes: Int,
) {
    init {
        require(maxBytes > 0) { "PageBitmapCache maxBytes must be > 0, got $maxBytes" }
    }

    private val lock = Any()
    private val evictions = AtomicInteger(0)

    private val lru: LruCache<PageCacheKey, Bitmap> = object : LruCache<PageCacheKey, Bitmap>(maxBytes) {
        override fun sizeOf(key: PageCacheKey, value: Bitmap): Int = bitmapByteSize(value)

        override fun entryRemoved(
            evicted: Boolean,
            key: PageCacheKey,
            oldValue: Bitmap,
            newValue: Bitmap?,
        ) {
            if (evicted) {
                evictions.incrementAndGet()
            }
            // Deliberately do NOT call oldValue.recycle(): Compose ImageBitmap may still hold
            // a reference during composition/draw passes.
        }
    }

    private val _metrics = MutableStateFlow(captureMetrics())
    val metrics: StateFlow<PageCacheMetrics> = _metrics.asStateFlow()

    val sizeBytes: Int
        get() = synchronized(lock) { lru.size() }

    val entryCount: Int
        get() = synchronized(lock) { lru.snapshot().size }

    val hitCount: Int
        get() = synchronized(lock) { lru.hitCount() }

    val missCount: Int
        get() = synchronized(lock) { lru.missCount() }

    val evictionCount: Int
        get() = evictions.get()

    fun get(key: PageCacheKey): Bitmap? {
        val result = synchronized(lock) { lru.get(key) }
        publishMetrics()
        return result
    }

    /**
     * Inserts [bitmap] under [key] unless the single bitmap exceeds [maxBytes].
     * Oversized bitmaps are skipped rather than flushing all existing cached entries.
     */
    fun put(key: PageCacheKey, bitmap: Bitmap): Bitmap? {
        val bytes = bitmapByteSize(bitmap)
        if (bytes > maxBytes) {
            return null
        }
        val previous = synchronized(lock) { lru.put(key, bitmap) }
        publishMetrics()
        return previous
    }

    /**
     * Returns the highest-resolution cached bitmap for [pageIndex] (matching [documentKey]),
     * useful as an immediate visual placeholder while a higher-zoom render completes.
     */
    fun getAnyForPage(pageIndex: Int, documentKey: String = ""): Bitmap? {
        val snapshot = synchronized(lock) { lru.snapshot() }
        var bestKey: PageCacheKey? = null
        var bestBitmap: Bitmap? = null
        for ((key, bitmap) in snapshot) {
            if (key.pageIndex == pageIndex && key.documentKey == documentKey) {
                if (bestKey == null || key.targetWidthPx > bestKey.targetWidthPx) {
                    bestKey = key
                    bestBitmap = bitmap
                }
            }
        }
        return bestBitmap
    }

    fun remove(key: PageCacheKey): Bitmap? {
        val removed = synchronized(lock) { lru.remove(key) }
        publishMetrics()
        return removed
    }

    fun evictAll() {
        synchronized(lock) { lru.evictAll() }
        publishMetrics()
    }

    /**
     * Trims cached entries so retained bytes do not exceed `maxBytes * fraction`.
     */
    fun trimToFraction(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val targetBytes = (maxBytes.toDouble() * clamped.toDouble()).toInt().coerceAtLeast(0)
        synchronized(lock) {
            if (targetBytes == 0) {
                lru.evictAll()
            } else {
                lru.trimToSize(targetBytes)
            }
        }
        publishMetrics()
    }

    /**
     * Responds to Android [ComponentCallbacks2.onTrimMemory] signals without recycling bitmaps.
     */
    fun onTrimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> evictAll()
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> trimToFraction(0.5f)
            level >= RUNNING_LOW_THRESHOLD -> trimToFraction(0.5f)
        }
    }

    fun snapshotMetrics(): PageCacheMetrics = synchronized(lock) { captureMetrics() }

    private fun publishMetrics() {
        _metrics.value = synchronized(lock) { captureMetrics() }
    }

    private fun captureMetrics(): PageCacheMetrics = PageCacheMetrics(
        sizeBytes = lru.size(),
        maxBytes = maxBytes,
        entryCount = lru.snapshot().size,
        hitCount = lru.hitCount(),
        missCount = lru.missCount(),
        evictionCount = evictions.get(),
    )

    companion object {
        const val DEFAULT_MAX_BUDGET_BYTES: Int = 32 * 1024 * 1024
        const val MIN_BUDGET_BYTES: Int = 4 * 1024 * 1024
        private const val BYTES_PER_MIB: Long = 1024L * 1024L
        private const val RUNNING_LOW_THRESHOLD: Int = 10

        /**
         * Computes a conservative byte budget from [memoryClassMb] and [maxHeapBytes]:
         * capped at `min(32 MiB, maxHeap / 8, memoryClass / 8)` with a safe lower bound.
         */
        fun computeBudgetBytes(
            memoryClassMb: Int,
            maxHeapBytes: Long = Runtime.getRuntime().maxMemory(),
        ): Int {
            val safeHeap = maxHeapBytes.coerceAtLeast(BYTES_PER_MIB)
            val memoryClassBytes = memoryClassMb.coerceAtLeast(16).toLong() * BYTES_PER_MIB
            val candidate = minOf(
                DEFAULT_MAX_BUDGET_BYTES.toLong(),
                safeHeap / 8L,
                memoryClassBytes / 8L,
            )
            val safeFloor = minOf(MIN_BUDGET_BYTES.toLong(), safeHeap / 4L).coerceAtLeast(BYTES_PER_MIB)
            return candidate.coerceAtLeast(safeFloor).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }

        fun fromContext(context: Context): PageBitmapCache {
            val activityManager = context.getSystemService(ActivityManager::class.java)
            val memoryClassMb = activityManager?.memoryClass ?: 128
            return PageBitmapCache(maxBytes = computeBudgetBytes(memoryClassMb))
        }

        fun bitmapByteSize(bitmap: Bitmap): Int {
            val allocation = bitmap.allocationByteCount
            if (allocation > 0) return allocation
            val count = bitmap.byteCount
            return if (count > 0) count else 1
        }
    }
}
