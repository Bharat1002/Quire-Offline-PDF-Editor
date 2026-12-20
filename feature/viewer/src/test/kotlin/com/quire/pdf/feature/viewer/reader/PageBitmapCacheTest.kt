package com.quire.pdf.feature.viewer.reader

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PageBitmapCacheTest {

    @Test
    fun rapidScrollAcross500Pages_holdsByteCapAndNeverRecyclesEvictedBitmaps() {
        val maxBytes = 256 * 1024 // 256 KiB
        val cache = PageBitmapCache(maxBytes = maxBytes)
        val allocatedBitmaps = mutableListOf<Bitmap>()

        // Each 64x64 ARGB_8888 bitmap is 16 KiB -> at most 16 entries fit in 256 KiB.
        for (pageIndex in 0 until 500) {
            val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            allocatedBitmaps += bitmap
            cache.put(PageCacheKey(pageIndex = pageIndex, targetWidthPx = 800, documentKey = "doc://1"), bitmap)

            assertThat(cache.sizeBytes).isAtMost(maxBytes)
            assertThat(cache.metrics.value.sizeBytes).isAtMost(maxBytes)
        }

        assertThat(cache.sizeBytes).isAtMost(maxBytes)
        assertThat(cache.entryCount).isAtMost(16)
        assertThat(cache.evictionCount).isGreaterThan(450)
        // Critical invariant: Compose ImageBitmap may still hold references; never recycle.
        assertThat(allocatedBitmaps.none { it.isRecycled }).isTrue()
    }

    @Test
    fun trimToFractionAndOnTrimMemory_reducesRetainedBytesWithoutRecycling() {
        val maxBytes = 160 * 1024 // 160 KiB -> fits 10 bitmaps of 16 KiB each
        val cache = PageBitmapCache(maxBytes = maxBytes)
        val bitmaps = (0 until 10).map { idx ->
            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also { bmp ->
                cache.put(PageCacheKey(pageIndex = idx, targetWidthPx = 640), bmp)
            }
        }

        assertThat(cache.sizeBytes).isEqualTo(160 * 1024)

        cache.trimToFraction(0.5f)
        assertThat(cache.sizeBytes).isAtMost(80 * 1024)
        assertThat(bitmaps.none { it.isRecycled }).isTrue()

        cache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertThat(cache.sizeBytes).isAtMost(80 * 1024)
        assertThat(bitmaps.none { it.isRecycled }).isTrue()

        cache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertThat(cache.sizeBytes).isEqualTo(0)
        assertThat(cache.entryCount).isEqualTo(0)
        assertThat(bitmaps.none { it.isRecycled }).isTrue()
    }

    @Test
    fun metricsStateFlow_emitsUpdatesOnPutHitMissAndEvictAll() = runTest {
        val cache = PageBitmapCache(maxBytes = 128 * 1024)
        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888) // 4 KiB
        val key = PageCacheKey(pageIndex = 0, targetWidthPx = 400)

        cache.metrics.test {
            val initial = awaitItem()
            assertThat(initial.sizeBytes).isEqualTo(0)
            assertThat(initial.entryCount).isEqualTo(0)

            cache.put(key, bmp)
            val afterPut = awaitItem()
            assertThat(afterPut.sizeBytes).isEqualTo(4_096)
            assertThat(afterPut.entryCount).isEqualTo(1)

            assertThat(cache.get(key)).isSameInstanceAs(bmp)
            val afterHit = awaitItem()
            assertThat(afterHit.hitCount).isEqualTo(1)

            assertThat(cache.get(PageCacheKey(pageIndex = 99, targetWidthPx = 400))).isNull()
            val afterMiss = awaitItem()
            assertThat(afterMiss.missCount).isEqualTo(1)

            cache.evictAll()
            val afterEvict = awaitItem()
            assertThat(afterEvict.sizeBytes).isEqualTo(0)
            assertThat(afterEvict.entryCount).isEqualTo(0)
            assertThat(bmp.isRecycled).isFalse()

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun putOversizedBitmap_isSkippedWithoutFlushingExistingCache() {
        val cache = PageBitmapCache(maxBytes = 8 * 1024) // 8 KiB
        val small = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888) // 4 KiB
        val huge = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888) // 16 KiB > maxBytes

        val smallKey = PageCacheKey(pageIndex = 0, targetWidthPx = 300)
        val hugeKey = PageCacheKey(pageIndex = 1, targetWidthPx = 1200)

        cache.put(smallKey, small)
        assertThat(cache.put(hugeKey, huge)).isNull()

        assertThat(cache.get(smallKey)).isSameInstanceAs(small)
        assertThat(cache.get(hugeKey)).isNull()
        assertThat(cache.sizeBytes).isEqualTo(4_096)
    }

    @Test
    fun getAnyForPage_returnsHighestResolutionBitmapForSameDocument() {
        val cache = PageBitmapCache(maxBytes = 256 * 1024)
        val lowRes = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val highRes = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val otherDoc = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)

        cache.put(PageCacheKey(pageIndex = 2, targetWidthPx = 400, documentKey = "docA"), lowRes)
        cache.put(PageCacheKey(pageIndex = 2, targetWidthPx = 900, documentKey = "docA"), highRes)
        cache.put(PageCacheKey(pageIndex = 2, targetWidthPx = 1600, documentKey = "docB"), otherDoc)

        assertThat(cache.getAnyForPage(pageIndex = 2, documentKey = "docA")).isSameInstanceAs(highRes)
        assertThat(cache.getAnyForPage(pageIndex = 2, documentKey = "docB")).isSameInstanceAs(otherDoc)
        assertThat(cache.getAnyForPage(pageIndex = 5, documentKey = "docA")).isNull()
    }

    @Test
    fun computeBudgetBytes_respectsMemoryClassMaxHeapAnd32MiBCeiling() {
        val mb = 1024L * 1024L

        // High-RAM device -> capped at 32 MiB ceiling
        val highRam = PageBitmapCache.computeBudgetBytes(memoryClassMb = 512, maxHeapBytes = 1024L * mb)
        assertThat(highRam).isEqualTo(PageBitmapCache.DEFAULT_MAX_BUDGET_BYTES)

        // Mid-RAM device -> memoryClass / 8 = 16 MiB
        val midRam = PageBitmapCache.computeBudgetBytes(memoryClassMb = 128, maxHeapBytes = 256L * mb)
        assertThat(midRam).isEqualTo((16 * mb).toInt())

        // Constrained heap -> min(memoryClass/8, maxHeap/8) = 8 MiB
        val constrained = PageBitmapCache.computeBudgetBytes(memoryClassMb = 256, maxHeapBytes = 64L * mb)
        assertThat(constrained).isEqualTo((8 * mb).toInt())

        // Very small heap -> safe lower floor without exceeding maxHeap / 4
        val tiny = PageBitmapCache.computeBudgetBytes(memoryClassMb = 16, maxHeapBytes = 12L * mb)
        assertThat(tiny).isEqualTo((3 * mb).toInt())
    }
}
