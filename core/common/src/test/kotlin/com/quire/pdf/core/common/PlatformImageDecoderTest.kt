package com.quire.pdf.core.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlatformImageDecoderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun decodeSoftwareBitmap_decodesFileUriJpegAndPngAsArgb8888() {
        val jpegFile = writeSyntheticImage("sample.jpg", 320, 240, Bitmap.CompressFormat.JPEG)
        val pngFile = writeSyntheticImage("sample.png", 200, 150, Bitmap.CompressFormat.PNG)

        val decodedJpeg = PlatformImageDecoder.decodeSoftwareBitmap(
            context = context,
            uri = Uri.fromFile(jpegFile),
            maxEdgePx = 1024,
        )
        assertThat(decodedJpeg).isNotNull()
        assertThat(decodedJpeg!!.config).isEqualTo(Bitmap.Config.ARGB_8888)
        assertThat(decodedJpeg.width).isGreaterThan(0)
        assertThat(decodedJpeg.height).isGreaterThan(0)
        decodedJpeg.recycle()

        val decodedPng = PlatformImageDecoder.decodeSoftwareBitmap(
            context = context,
            uri = Uri.fromFile(pngFile),
            maxEdgePx = 1024,
        )
        assertThat(decodedPng).isNotNull()
        assertThat(decodedPng!!.config).isEqualTo(Bitmap.Config.ARGB_8888)
        assertThat(decodedPng.width).isGreaterThan(0)
        assertThat(decodedPng.height).isGreaterThan(0)
        decodedPng.recycle()
    }

    @Test
    fun decodeFileSoftwareBitmap_returnsNullForMissingOrEmptyFiles() {
        val missing = File(tempFolder.root, "does-not-exist.jpg")
        assertThat(PlatformImageDecoder.decodeFileSoftwareBitmap(missing, 1024)).isNull()

        val empty = tempFolder.newFile("empty.jpg")
        assertThat(PlatformImageDecoder.decodeFileSoftwareBitmap(empty, 1024)).isNull()
    }

    @Test
    fun computeSampleSize_boundsLargeDimensionsByPowerOfTwo() {
        assertThat(PlatformImageDecoder.computeSampleSize(800, 600, 2480)).isEqualTo(1)
        assertThat(PlatformImageDecoder.computeSampleSize(6000, 4000, 2480)).isEqualTo(2)
        assertThat(PlatformImageDecoder.computeSampleSize(12000, 9000, 2480)).isEqualTo(4)
    }

    private fun writeSyntheticImage(
        name: String,
        width: Int,
        height: Int,
        format: Bitmap.CompressFormat,
    ): File {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(40, 120, 200))
        val file = tempFolder.newFile(name)
        FileOutputStream(file).use { out ->
            bmp.compress(format, 90, out)
        }
        bmp.recycle()
        return file
    }
}
