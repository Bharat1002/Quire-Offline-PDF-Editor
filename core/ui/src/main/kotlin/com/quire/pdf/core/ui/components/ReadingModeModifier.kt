package com.quire.pdf.core.ui.components

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect as AndroidRenderEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import com.quire.pdf.core.model.ReadingMode
import kotlin.math.roundToInt

// Rec.709 perceptual luminance weights for hue-preserving luminance inversion.
private const val LUMA_R = 0.2126f
private const val LUMA_G = 0.7152f
private const val LUMA_B = 0.0722f

// Dark smart-invert target endpoints: pure white paper -> #16161A, pure black ink -> #E6E2DA.
private const val DARK_PAPER_R = 22f
private const val DARK_PAPER_G = 22f
private const val DARK_PAPER_B = 26f
private const val DARK_INK_R = 230f
private const val DARK_INK_G = 226f
private const val DARK_INK_B = 218f

private val darkSmartInvertRenderEffect: ComposeRenderEffect by lazy {
    AndroidRenderEffect.createColorFilterEffect(
        ColorMatrixColorFilter(ColorMatrix(buildDarkSmartInvertMatrix())),
    ).asComposeRenderEffect()
}

private val sepiaRenderEffect: ComposeRenderEffect by lazy {
    AndroidRenderEffect.createColorFilterEffect(
        ColorMatrixColorFilter(ColorMatrix(buildSepiaMatrix())),
    ).asComposeRenderEffect()
}

/**
 * Builds a 4x5 row-major Android ColorMatrix for GPU dark smart-invert reading mode.
 *
 * Composes luminance-only inversion (RGB invert + 180-degree hue reflection around the Rec.709
 * luma axis so colored links/highlights keep their hue family) with soft tone-mapping:
 * - Pure white `(255, 255, 255)` -> low-glare dark charcoal `#16161A` `(22, 22, 26)`
 * - Pure black `(0, 0, 0)` -> warm parchment ink `#E6E2DA` `(230, 226, 218)`
 * - Alpha channel is preserved untouched.
 */
fun buildDarkSmartInvertMatrix(): FloatArray {
    val scaleR = (DARK_INK_R - DARK_PAPER_R) / 255f
    val scaleG = (DARK_INK_G - DARK_PAPER_G) / 255f
    val scaleB = (DARK_INK_B - DARK_PAPER_B) / 255f

    return floatArrayOf(
        scaleR * (1f - 2f * LUMA_R), scaleR * (-2f * LUMA_G), scaleR * (-2f * LUMA_B), 0f, DARK_INK_R,
        scaleG * (-2f * LUMA_R), scaleG * (1f - 2f * LUMA_G), scaleG * (-2f * LUMA_B), 0f, DARK_INK_G,
        scaleB * (-2f * LUMA_R), scaleB * (-2f * LUMA_G), scaleB * (1f - 2f * LUMA_B), 0f, DARK_INK_B,
        0f, 0f, 0f, 1f, 0f,
    )
}

/**
 * Builds a 4x5 row-major Android ColorMatrix for warm parchment sepia reading mode
 * (`R = 1.00, G = 0.93, B = 0.80`), reducing harsh blue light while keeping ink crisp.
 */
fun buildSepiaMatrix(): FloatArray = floatArrayOf(
    1.00f, 0f, 0f, 0f, 0f,
    0f, 0.93f, 0f, 0f, 0f,
    0f, 0f, 0.80f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)

/**
 * Pure JVM helper mirroring Android `ColorMatrixColorFilter` RGB evaluation on a 20-element
 * row-major matrix, clamped to `[0..255]` per channel.
 */
fun applyColorMatrixToRgb(
    matrix: FloatArray,
    r: Int,
    g: Int,
    b: Int,
    a: Int = 255,
): Triple<Int, Int, Int> {
    require(matrix.size == 20) { "ColorMatrix must have exactly 20 elements, got ${matrix.size}" }
    val rf = r.toFloat()
    val gf = g.toFloat()
    val bf = b.toFloat()
    val af = a.toFloat()

    val outR = (matrix[0] * rf + matrix[1] * gf + matrix[2] * bf + matrix[3] * af + matrix[4])
        .roundToInt()
        .coerceIn(0, 255)
    val outG = (matrix[5] * rf + matrix[6] * gf + matrix[7] * bf + matrix[8] * af + matrix[9])
        .roundToInt()
        .coerceIn(0, 255)
    val outB = (matrix[10] * rf + matrix[11] * gf + matrix[12] * bf + matrix[13] * af + matrix[14])
        .roundToInt()
        .coerceIn(0, 255)

    return Triple(outR, outG, outB)
}

/**
 * Applies Quire's GPU [ReadingMode] color transform using Android's native `RenderEffect`.
 *
 * **IMPORTANT:** Apply this modifier strictly to the **PDF page surface node**, never to
 * the enclosing `Scaffold`, toolbars, dialogs, or controls.
 */
fun Modifier.applyPageReadingMode(mode: ReadingMode): Modifier {
    val effect = when (mode) {
        ReadingMode.STANDARD -> return this
        ReadingMode.DARK_SMART_INVERT -> darkSmartInvertRenderEffect
        ReadingMode.SEPIA -> sepiaRenderEffect
    }
    return this.graphicsLayer {
        renderEffect = effect
    }
}
