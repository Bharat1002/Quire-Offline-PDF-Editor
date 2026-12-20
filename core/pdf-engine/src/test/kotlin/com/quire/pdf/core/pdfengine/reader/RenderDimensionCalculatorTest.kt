package com.quire.pdf.core.pdfengine.reader

import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.pdfengine.RenderTarget
import org.junit.Test

class RenderDimensionCalculatorTest {

    @Test
    fun compute_portraitA4_preservesAspectRatio() {
        val dims = RenderDimensionCalculator.compute(
            pageWidthPt = 595,
            pageHeightPt = 842,
            target = RenderTarget(targetWidthPx = 1000),
        )

        assertThat(dims).isNotNull()
        assertThat(dims!!.widthPx).isEqualTo(1000)
        assertThat(dims.heightPx).isEqualTo(1415)
        assertThat(dims.pixelCount).isAtMost(RenderTarget(1000).maxPixels.toLong())
    }

    @Test
    fun compute_landscapeA4_preservesAspectRatio() {
        val dims = RenderDimensionCalculator.compute(
            pageWidthPt = 842,
            pageHeightPt = 595,
            target = RenderTarget(targetWidthPx = 1000),
        )

        assertThat(dims).isNotNull()
        assertThat(dims!!.widthPx).isEqualTo(1000)
        assertThat(dims.heightPx).isEqualTo(707)
    }

    @Test
    fun compute_exceedingMaxPixels_scalesDownWithinBudgetAndKeepsRatio() {
        val maxPixels = 1_000_000
        val dims = RenderDimensionCalculator.compute(
            pageWidthPt = 595,
            pageHeightPt = 842,
            target = RenderTarget(targetWidthPx = 4000, maxPixels = maxPixels),
        )

        assertThat(dims).isNotNull()
        assertThat(dims!!.pixelCount).isAtMost(maxPixels.toLong())
        assertThat(dims.widthPx).isGreaterThan(0)
        assertThat(dims.heightPx).isGreaterThan(0)
        val expectedRatio = 842.0 / 595.0
        val actualRatio = dims.heightPx.toDouble() / dims.widthPx.toDouble()
        assertThat(actualRatio).isWithin(0.01).of(expectedRatio)
    }

    @Test
    fun compute_extremeZoomIntMaxValue_doesNotOverflowOrExceedMaxPixels() {
        val defaultMaxPixels = 4_096 * 4_096
        val dims = RenderDimensionCalculator.compute(
            pageWidthPt = 612,
            pageHeightPt = 792,
            target = RenderTarget(targetWidthPx = Int.MAX_VALUE, maxPixels = defaultMaxPixels),
        )

        assertThat(dims).isNotNull()
        assertThat(dims!!.widthPx).isGreaterThan(0)
        assertThat(dims.heightPx).isGreaterThan(0)
        assertThat(dims.pixelCount).isAtMost(defaultMaxPixels.toLong())
    }

    @Test
    fun compute_extremeWideAndTallBanners_neverZeroAndNeverExceedMaxPixels() {
        val wide = RenderDimensionCalculator.compute(
            pageWidthPt = 100_000,
            pageHeightPt = 1,
            target = RenderTarget(targetWidthPx = 500, maxPixels = 100),
        )
        assertThat(wide).isNotNull()
        assertThat(wide!!.widthPx).isAtLeast(1)
        assertThat(wide.heightPx).isAtLeast(1)
        assertThat(wide.pixelCount).isAtMost(100L)

        val tall = RenderDimensionCalculator.compute(
            pageWidthPt = 1,
            pageHeightPt = 100_000,
            target = RenderTarget(targetWidthPx = 500, maxPixels = 10_000),
        )
        assertThat(tall).isNotNull()
        assertThat(tall!!.widthPx).isAtLeast(1)
        assertThat(tall.heightPx).isAtLeast(1)
        assertThat(tall.pixelCount).isAtMost(10_000L)
    }

    @Test
    fun compute_singlePixelCap_returnsOneByOne() {
        val dims = RenderDimensionCalculator.compute(
            pageWidthPt = 600,
            pageHeightPt = 800,
            target = RenderTarget(targetWidthPx = 500, maxPixels = 1),
        )

        assertThat(dims).isEqualTo(RenderDimensions(widthPx = 1, heightPx = 1))
    }

    @Test
    fun compute_invalidPageOrTargetDimensions_returnsNull() {
        assertThat(RenderDimensionCalculator.compute(0, 800, RenderTarget(500))).isNull()
        assertThat(RenderDimensionCalculator.compute(600, 0, RenderTarget(500))).isNull()
        assertThat(RenderDimensionCalculator.compute(-10, 800, RenderTarget(500))).isNull()
        assertThat(RenderDimensionCalculator.compute(600, Int.MIN_VALUE, RenderTarget(500))).isNull()
        assertThat(RenderDimensionCalculator.compute(600, 800, RenderTarget(0))).isNull()
        assertThat(RenderDimensionCalculator.compute(600, 800, RenderTarget(-100))).isNull()
        assertThat(RenderDimensionCalculator.compute(600, 800, RenderTarget(500, maxPixels = 0))).isNull()
        assertThat(RenderDimensionCalculator.compute(600, 800, RenderTarget(500, maxPixels = -5))).isNull()
    }
}
