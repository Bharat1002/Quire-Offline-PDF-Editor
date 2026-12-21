package com.quire.pdf.feature.tools.scanner

import android.graphics.Bitmap
import android.graphics.Color
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.NormalizedPoint
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DocumentScanProcessorTest {

    @Test
    fun quadCorners_clampsOutOfRangePoints() {
        val clamped = QuadCorners(
            topLeft = NormalizedPoint(-0.2f, -0.5f),
            topRight = NormalizedPoint(1.5f, 0.1f),
            bottomRight = NormalizedPoint(1.2f, 1.8f),
            bottomLeft = NormalizedPoint(-0.1f, 0.9f),
        ).clamped()

        assertThat(clamped.topLeft).isEqualTo(NormalizedPoint(0f, 0f))
        assertThat(clamped.topRight).isEqualTo(NormalizedPoint(1f, 0.1f))
        assertThat(clamped.bottomRight).isEqualTo(NormalizedPoint(1f, 1f))
        assertThat(clamped.bottomLeft).isEqualTo(NormalizedPoint(0f, 0.9f))
    }

    @Test
    fun computeWarpedDimensions_preservesAspectAndCapsLongEdge() {
        val (w, h) = PlatformDocumentScanProcessor.computeWarpedDimensions(
            srcWidth = 4000,
            srcHeight = 6000,
            corners = QuadCorners.FullFrame,
            maxEdgePx = 2480,
        )
        assertThat(h).isEqualTo(2480)
        assertThat(w).isIn(1650..1656)
    }

    @Test
    fun buildFilterColorMatrix_returnsExpectedMatricesForAllFilters() {
        assertThat(PlatformDocumentScanProcessor.buildFilterColorMatrix(ScanFilter.ORIGINAL)).isNull()
        assertThat(PlatformDocumentScanProcessor.buildFilterColorMatrix(ScanFilter.MAGIC_COLOR)).isNotNull()
        assertThat(PlatformDocumentScanProcessor.buildFilterColorMatrix(ScanFilter.GRAYSCALE)).isNotNull()
        assertThat(PlatformDocumentScanProcessor.buildFilterColorMatrix(ScanFilter.BW_CRISP)).isNotNull()
    }

    @Test
    fun warpAndFilterBitmap_producesBoundedOutputBitmap() {
        val source = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.LTGRAY)
        }
        val warped = PlatformDocumentScanProcessor.warpAndFilterBitmap(
            source = source,
            corners = QuadCorners(),
            filter = ScanFilter.BW_CRISP,
            maxEdgePx = 1000,
        )
        assertThat(warped.width).isIn(330..340)
        assertThat(warped.height).isIn(500..510)
        source.recycle()
        warped.recycle()
    }

    @Test
    fun warpAndFilterBitmap_handlesDegenerateCornersGracefully() {
        val source = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        // Self-intersecting / collinear quad where Matrix.setPolyToPoly returns false
        val degenerate = QuadCorners(
            topLeft = NormalizedPoint(0.5f, 0.5f),
            topRight = NormalizedPoint(0.5f, 0.5f),
            bottomRight = NormalizedPoint(0.5f, 0.5f),
            bottomLeft = NormalizedPoint(0.5f, 0.5f),
        )
        val warped = PlatformDocumentScanProcessor.warpAndFilterBitmap(
            source = source,
            corners = degenerate,
            filter = ScanFilter.MAGIC_COLOR,
            maxEdgePx = 1000,
        )
        assertThat(warped.width).isAtLeast(64)
        assertThat(warped.height).isAtLeast(64)
        source.recycle()
        warped.recycle()
    }
}
