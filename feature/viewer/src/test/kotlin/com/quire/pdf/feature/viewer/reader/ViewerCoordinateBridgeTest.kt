package com.quire.pdf.feature.viewer.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.NormalizedRect
import com.quire.pdf.core.model.PdfPageInfo
import com.quire.pdf.feature.viewer.DefaultViewerCoordinateBridge
import org.junit.Test

class ViewerCoordinateBridgeTest {

    @Test
    fun defaultBridge_roundTripsPointsAndRectsAcrossPortraitAndLandscape() {
        val slots = listOf(
            IntSize(1080, 1528), // Portrait A4
            IntSize(1528, 1080), // Landscape A4
        )
        val samplePoints = listOf(
            NormalizedPoint(0f, 0f),
            NormalizedPoint(0.25f, 0.75f),
            NormalizedPoint(0.5f, 0.5f),
            NormalizedPoint(0.875f, 0.125f),
            NormalizedPoint(1f, 1f),
        )

        for (slot in slots) {
            for (point in samplePoints) {
                val screen = DefaultViewerCoordinateBridge.normalizedToScreen(point, slot)
                val back = DefaultViewerCoordinateBridge.screenToNormalized(screen, slot)
                assertThat(back.x).isWithin(1e-4f).of(point.x)
                assertThat(back.y).isWithin(1e-4f).of(point.y)
            }

            val rect = NormalizedRect(0.15f, 0.2f, 0.75f, 0.65f)
            val (topLeft, bottomRight) = DefaultViewerCoordinateBridge.normalizedRectToScreen(rect, slot)
            assertThat(topLeft.x).isWithin(1e-2f).of(rect.left * slot.width)
            assertThat(topLeft.y).isWithin(1e-2f).of(rect.top * slot.height)
            assertThat(bottomRight.x).isWithin(1e-2f).of(rect.right * slot.width)
            assertThat(bottomRight.y).isWithin(1e-2f).of(rect.bottom * slot.height)
        }
    }

    @Test
    fun viewportBridge_roundTripsAcross1x2x4xZoomAndPanOffsets_portraitAndLandscape() {
        val slots = listOf(
            IntSize(1000, 1414), // Portrait
            IntSize(1414, 1000), // Landscape
        )
        val zooms = listOf(1f, 2f, 4f)
        val pans = listOf(
            Offset.Zero,
            Offset(180f, -240f),
            Offset(-320f, 150f),
        )
        val origins = listOf(
            Offset.Zero,
            Offset(36f, 128f),
        )
        val points = listOf(
            NormalizedPoint(0.05f, 0.08f),
            NormalizedPoint(0.5f, 0.5f),
            NormalizedPoint(0.82f, 0.91f),
        )
        val sampleRect = NormalizedRect(0.2f, 0.3f, 0.65f, 0.85f)

        for (slot in slots) {
            for (scale in zooms) {
                for (pan in pans) {
                    for (origin in origins) {
                        val bridge = ViewportViewerCoordinateBridge(
                            PageViewportTransform(
                                scale = scale,
                                panOffset = pan,
                                pageOriginInViewport = origin,
                            ),
                        )

                        for (pt in points) {
                            val screen = bridge.normalizedToScreen(pt, slot)
                            val roundTripped = bridge.screenToNormalized(screen, slot)
                            assertThat(roundTripped.x).isWithin(1e-4f).of(pt.x)
                            assertThat(roundTripped.y).isWithin(1e-4f).of(pt.y)
                        }

                        val (tl, br) = bridge.normalizedRectToScreen(sampleRect, slot)
                        val rectBack = bridge.screenRectToNormalized(tl, br, slot)
                        assertThat(rectBack.left).isWithin(1e-4f).of(sampleRect.left)
                        assertThat(rectBack.top).isWithin(1e-4f).of(sampleRect.top)
                        assertThat(rectBack.right).isWithin(1e-4f).of(sampleRect.right)
                        assertThat(rectBack.bottom).isWithin(1e-4f).of(sampleRect.bottom)
                    }
                }
            }
        }
    }

    @Test
    fun identityViewportBridge_matchesDefaultBridgeExactly() {
        val slot = IntSize(1080, 1528)
        val bridge = ViewportViewerCoordinateBridge(PageViewportTransform())
        val pt = NormalizedPoint(0.37f, 0.64f)

        val defaultScreen = DefaultViewerCoordinateBridge.normalizedToScreen(pt, slot)
        val viewportScreen = bridge.normalizedToScreen(pt, slot)
        assertThat(viewportScreen.x).isWithin(1e-4f).of(defaultScreen.x)
        assertThat(viewportScreen.y).isWithin(1e-4f).of(defaultScreen.y)
    }

    @Test
    fun outOfBoundsReversedCornersAndZeroSize_clampSafely() {
        val bridge = ViewportViewerCoordinateBridge(
            PageViewportTransform(scale = 2f, panOffset = Offset(50f, -50f)),
        )
        val slot = IntSize(800, 1000)

        val lowClamp = bridge.screenToNormalized(Offset(-5_000f, -5_000f), slot)
        assertThat(lowClamp).isEqualTo(NormalizedPoint(0f, 0f))

        val highClamp = bridge.screenToNormalized(Offset(50_000f, 50_000f), slot)
        assertThat(highClamp).isEqualTo(NormalizedPoint(1f, 1f))

        // Reversed corners normalize cleanly to left <= right and top <= bottom
        val topLeftScreen = bridge.normalizedToScreen(NormalizedPoint(0.2f, 0.25f), slot)
        val bottomRightScreen = bridge.normalizedToScreen(NormalizedPoint(0.8f, 0.75f), slot)
        val normalized = bridge.screenRectToNormalized(bottomRightScreen, topLeftScreen, slot)
        assertThat(normalized.left).isWithin(1e-4f).of(0.2f)
        assertThat(normalized.top).isWithin(1e-4f).of(0.25f)
        assertThat(normalized.right).isWithin(1e-4f).of(0.8f)
        assertThat(normalized.bottom).isWithin(1e-4f).of(0.75f)

        // Zero slot size returns zero without NaN
        assertThat(bridge.screenToNormalized(Offset(100f, 200f), IntSize.Zero))
            .isEqualTo(NormalizedPoint(0f, 0f))
        assertThat(bridge.normalizedToScreen(NormalizedPoint(0.5f, 0.5f), IntSize.Zero))
            .isEqualTo(Offset.Zero)
    }

    @Test
    fun effectiveAspectRatioAndFitPageSlotSize_handleRotationsAndFallbacks() {
        val portrait = PdfPageInfo(pageIndex = 0, widthPt = 595f, heightPt = 842f, rotationDegrees = 0)
        val rotated90 = portrait.copy(rotationDegrees = 90)
        val rotated180 = portrait.copy(rotationDegrees = 180)
        val rotated270 = portrait.copy(rotationDegrees = 270)
        val invalid = PdfPageInfo(pageIndex = 0, widthPt = 0f, heightPt = -10f, rotationDegrees = 0)

        assertThat(ViewportViewerCoordinateBridge.effectiveAspectRatio(portrait))
            .isWithin(1e-4f).of(595f / 842f)
        assertThat(ViewportViewerCoordinateBridge.effectiveAspectRatio(rotated90))
            .isWithin(1e-4f).of(842f / 595f)
        assertThat(ViewportViewerCoordinateBridge.effectiveAspectRatio(rotated180))
            .isWithin(1e-4f).of(595f / 842f)
        assertThat(ViewportViewerCoordinateBridge.effectiveAspectRatio(rotated270))
            .isWithin(1e-4f).of(842f / 595f)
        assertThat(ViewportViewerCoordinateBridge.effectiveAspectRatio(invalid))
            .isWithin(1e-4f).of(ViewportViewerCoordinateBridge.DEFAULT_A4_ASPECT_RATIO)
        assertThat(ViewportViewerCoordinateBridge.effectiveAspectRatio(null))
            .isWithin(1e-4f).of(ViewportViewerCoordinateBridge.DEFAULT_A4_ASPECT_RATIO)

        val fittedPortrait = ViewportViewerCoordinateBridge.fitPageSlotSize(1000, portrait)
        assertThat(fittedPortrait).isEqualTo(IntSize(1000, 1415))

        val fittedLandscape = ViewportViewerCoordinateBridge.fitPageSlotSize(1000, rotated90)
        assertThat(fittedLandscape).isEqualTo(IntSize(1000, 707))
    }

    @Test
    fun quantizedZoomBucket_bucketsScalePredictably() {
        assertThat(quantizedZoomBucket(1.0f)).isEqualTo(1.0f)
        assertThat(quantizedZoomBucket(1.2f)).isEqualTo(1.0f)
        assertThat(quantizedZoomBucket(1.5f)).isEqualTo(1.5f)
        assertThat(quantizedZoomBucket(2.25f)).isEqualTo(2.0f)
        assertThat(quantizedZoomBucket(3.0f)).isEqualTo(3.0f)
        assertThat(quantizedZoomBucket(4.0f)).isEqualTo(4.0f)
    }
}
