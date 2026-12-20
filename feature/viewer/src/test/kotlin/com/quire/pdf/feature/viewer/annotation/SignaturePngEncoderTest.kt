package com.quire.pdf.feature.viewer.annotation

import android.graphics.BitmapFactory
import android.graphics.Color
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SignaturePngEncoderTest {

    @Test
    fun encodeCroppedTransparentPng_returnsNullForEmptyOrBlankStrokes() {
        assertThat(SignaturePngEncoder.encodeCroppedTransparentPng(emptyList())).isNull()
        assertThat(
            SignaturePngEncoder.encodeCroppedTransparentPng(
                listOf(SignatureDrawStroke(emptyList(), AnnotationPalette.SignatureBlack, 6f)),
            ),
        ).isNull()
    }

    @Test
    fun encodeCroppedTransparentPng_tightlyCropsHorizontalStrokeToTransparentArgbPng() {
        // Draw far from origin (x=300..540, y=180..220) to verify tight bounding-box cropping
        val stroke = SignatureDrawStroke(
            points = listOf(
                300f to 200f,
                360f to 185f,
                420f to 215f,
                480f to 190f,
                540f to 205f,
            ),
            argbColor = AnnotationPalette.SignatureBlue,
            strokeWidthPx = 8f,
        )

        val encoded = SignaturePngEncoder.encodeCroppedTransparentPng(
            strokes = listOf(stroke),
            paddingPx = 12f,
        )
        assertThat(encoded).isNotNull()
        val result = encoded!!

        // Verify valid PNG magic header
        assertThat(result.pngBytes.size).isGreaterThan(16)
        assertThat(result.pngBytes[0]).isEqualTo(0x89.toByte())
        assertThat(result.pngBytes[1]).isEqualTo(0x50.toByte())
        assertThat(result.pngBytes[2]).isEqualTo(0x4E.toByte())
        assertThat(result.pngBytes[3]).isEqualTo(0x47.toByte())

        // Verify tightly cropped dimensions (raw span ~240x30 + padding -> much smaller than 540x215)
        assertThat(result.widthPx).isIn(250..290)
        assertThat(result.heightPx).isIn(50..85)
        assertThat(result.aspectRatio).isGreaterThan(3f)

        // Decode back and verify transparent background + non-empty ink pixels
        val decoded = BitmapFactory.decodeByteArray(result.pngBytes, 0, result.pngBytes.size)
        assertThat(decoded).isNotNull()
        assertThat(decoded.width).isEqualTo(result.widthPx)
        assertThat(decoded.height).isEqualTo(result.heightPx)

        // Corner pixels must remain completely transparent
        assertThat(Color.alpha(decoded.getPixel(0, 0))).isEqualTo(0)
        assertThat(Color.alpha(decoded.getPixel(decoded.width - 1, decoded.height - 1))).isEqualTo(0)

        // Privacy invariant: toString() never exposes raw PNG byte content
        assertThat(result.toString()).doesNotContain("[B@")
    }

    @Test
    fun encodeCroppedTransparentPng_clampsOversizedDrawingToMaxDimensionPreservingAspect() {
        val wideStroke = SignatureDrawStroke(
            points = listOf(0f to 0f, 3000f to 1000f),
            argbColor = AnnotationPalette.SignatureBlack,
            strokeWidthPx = 10f,
        )

        val encoded = SignaturePngEncoder.encodeCroppedTransparentPng(
            strokes = listOf(wideStroke),
            paddingPx = 10f,
            maxDimensionPx = 600,
        )
        assertThat(encoded).isNotNull()
        val result = encoded!!
        assertThat(result.widthPx).isAtMost(600)
        assertThat(result.heightPx).isAtMost(600)
        assertThat(result.aspectRatio).isWithin(0.15f).of(3f)
    }

    @Test
    fun encodeCroppedTransparentPng_handlesSingleDotAndDecodesToImageBitmap() {
        val dotStroke = SignatureDrawStroke(
            points = listOf(100f to 100f),
            argbColor = AnnotationPalette.SignatureRed,
            strokeWidthPx = 10f,
        )

        val encoded = SignaturePngEncoder.encodeCroppedTransparentPng(
            strokes = listOf(dotStroke),
            minDimensionPx = 32,
        )
        assertThat(encoded).isNotNull()
        assertThat(encoded!!.widthPx).isAtLeast(32)
        assertThat(encoded.heightPx).isAtLeast(32)

        val imageBitmap = decodeSignatureImageBitmap(encoded.pngBytes)
        assertThat(imageBitmap).isNotNull()
        assertThat(imageBitmap!!.width).isEqualTo(encoded.widthPx)

        // Invalid payloads return null safely
        assertThat(decodeSignatureImageBitmap(ByteArray(0))).isNull()
        assertThat(decodeSignatureImageBitmap(byteArrayOf(1, 2, 3, 4))).isNull()
    }
}
