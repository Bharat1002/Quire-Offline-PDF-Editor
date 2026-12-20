package com.quire.pdf.core.pdfengine.mutation

import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.NormalizedRect
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Test

class PageCoordinateMapperTest {

    // Non-zero CropBox origin: llx=50, lly=100, width=400, height=600 -> urx=450, ury=700
    private val shiftedCropBox = PDRectangle(50f, 100f, 400f, 600f)

    @Test
    fun mapPoint_rotation0_withNonZeroCropBox() {
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(0f, 0f), shiftedCropBox, 0),
            expectedX = 50f,
            expectedY = 700f,
        )
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(1f, 0f), shiftedCropBox, 0),
            expectedX = 450f,
            expectedY = 700f,
        )
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(0f, 1f), shiftedCropBox, 0),
            expectedX = 50f,
            expectedY = 100f,
        )
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(1f, 1f), shiftedCropBox, 0),
            expectedX = 450f,
            expectedY = 100f,
        )
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(0.25f, 0.2f), shiftedCropBox, 0),
            expectedX = 150f,
            expectedY = 580f,
        )
    }

    @Test
    fun mapPoint_rotation90_withNonZeroCropBox() {
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(0f, 0f), shiftedCropBox, 90),
            expectedX = 50f,
            expectedY = 100f,
        )
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(1f, 0f), shiftedCropBox, 90),
            expectedX = 50f,
            expectedY = 700f,
        )
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(0f, 1f), shiftedCropBox, 90),
            expectedX = 450f,
            expectedY = 100f,
        )
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(1f, 1f), shiftedCropBox, 90),
            expectedX = 450f,
            expectedY = 700f,
        )
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(0.25f, 0.2f), shiftedCropBox, 90),
            expectedX = 130f,
            expectedY = 250f,
        )
    }

    @Test
    fun mapPoint_rotation180_withNonZeroCropBox() {
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(0f, 0f), shiftedCropBox, 180),
            expectedX = 450f,
            expectedY = 100f,
        )
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(1f, 0f), shiftedCropBox, 180),
            expectedX = 50f,
            expectedY = 100f,
        )
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(0f, 1f), shiftedCropBox, 180),
            expectedX = 450f,
            expectedY = 700f,
        )
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(1f, 1f), shiftedCropBox, 180),
            expectedX = 50f,
            expectedY = 700f,
        )
        assertPoint(
            PageCoordinateMapper.mapPoint(NormalizedPoint(0.25f, 0.2f), shiftedCropBox, 180),
            expectedX = 350f,
            expectedY = 220f,
        )
    }

    @Test
    fun mapPoint_rotation270AndNegative90_withNonZeroCropBox() {
        for (rot in listOf(270, -90)) {
            assertPoint(
                PageCoordinateMapper.mapPoint(NormalizedPoint(0f, 0f), shiftedCropBox, rot),
                expectedX = 450f,
                expectedY = 700f,
            )
            assertPoint(
                PageCoordinateMapper.mapPoint(NormalizedPoint(1f, 0f), shiftedCropBox, rot),
                expectedX = 450f,
                expectedY = 100f,
            )
            assertPoint(
                PageCoordinateMapper.mapPoint(NormalizedPoint(0f, 1f), shiftedCropBox, rot),
                expectedX = 50f,
                expectedY = 700f,
            )
            assertPoint(
                PageCoordinateMapper.mapPoint(NormalizedPoint(1f, 1f), shiftedCropBox, rot),
                expectedX = 50f,
                expectedY = 100f,
            )
            assertPoint(
                PageCoordinateMapper.mapPoint(NormalizedPoint(0.25f, 0.2f), shiftedCropBox, rot),
                expectedX = 370f,
                expectedY = 550f,
            )
        }
    }

    @Test
    fun mapRect_allFourRotations_withNonZeroCropBox() {
        val rect = NormalizedRect(left = 0.1f, top = 0.2f, right = 0.5f, bottom = 0.4f)

        val r0 = PageCoordinateMapper.mapRect(rect, shiftedCropBox, 0)
        assertThat(r0.lowerLeftX).isWithin(0.01f).of(90f)
        assertThat(r0.lowerLeftY).isWithin(0.01f).of(460f)
        assertThat(r0.width).isWithin(0.01f).of(160f)
        assertThat(r0.height).isWithin(0.01f).of(120f)

        val r90 = PageCoordinateMapper.mapRect(rect, shiftedCropBox, 90)
        assertThat(r90.lowerLeftX).isWithin(0.01f).of(130f)
        assertThat(r90.lowerLeftY).isWithin(0.01f).of(160f)
        assertThat(r90.width).isWithin(0.01f).of(80f)
        assertThat(r90.height).isWithin(0.01f).of(240f)

        val r180 = PageCoordinateMapper.mapRect(rect, shiftedCropBox, 180)
        assertThat(r180.lowerLeftX).isWithin(0.01f).of(250f)
        assertThat(r180.lowerLeftY).isWithin(0.01f).of(220f)
        assertThat(r180.width).isWithin(0.01f).of(160f)
        assertThat(r180.height).isWithin(0.01f).of(120f)

        val r270 = PageCoordinateMapper.mapRect(rect, shiftedCropBox, 270)
        assertThat(r270.lowerLeftX).isWithin(0.01f).of(290f)
        assertThat(r270.lowerLeftY).isWithin(0.01f).of(400f)
        assertThat(r270.width).isWithin(0.01f).of(80f)
        assertThat(r270.height).isWithin(0.01f).of(240f)
    }

    @Test
    fun visualToPdfMatrix_matchesMapPointAcrossAllRotationsAndNonZeroCropBox() {
        val samplePoints = listOf(
            NormalizedPoint(0f, 0f),
            NormalizedPoint(1f, 0f),
            NormalizedPoint(0f, 1f),
            NormalizedPoint(1f, 1f),
            NormalizedPoint(0.25f, 0.2f),
            NormalizedPoint(0.73f, 0.61f),
        )

        for (rotation in listOf(0, 90, 180, 270)) {
            val visualW = PageCoordinateMapper.visualWidth(shiftedCropBox, rotation)
            val visualH = PageCoordinateMapper.visualHeight(shiftedCropBox, rotation)
            val matrix = PageCoordinateMapper.visualToPdfMatrix(shiftedCropBox, rotation)

            for (pt in samplePoints) {
                val vx = pt.x * visualW
                val vy = (1f - pt.y) * visualH
                // Evaluate PDF Matrix transform without touching android.graphics.PointF:
                val mx = matrix.scaleX * vx + matrix.shearX * vy + matrix.translateX
                val my = matrix.shearY * vx + matrix.scaleY * vy + matrix.translateY
                val expected = PageCoordinateMapper.mapPoint(pt, shiftedCropBox, rotation)

                assertThat(mx).isWithin(0.01f).of(expected.x)
                assertThat(my).isWithin(0.01f).of(expected.y)
            }
        }
    }

    @Test
    fun mapPoint_clampsOutOfBoundsNormalizedInputs() {
        val clamped = PageCoordinateMapper.mapPoint(NormalizedPoint(-0.5f, 1.8f), shiftedCropBox, 0)
        assertPoint(clamped, expectedX = 50f, expectedY = 100f)
    }

    private fun assertPoint(actual: PdfPoint, expectedX: Float, expectedY: Float) {
        assertThat(actual.x).isWithin(0.01f).of(expectedX)
        assertThat(actual.y).isWithin(0.01f).of(expectedY)
    }
}
