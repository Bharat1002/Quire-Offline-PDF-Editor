package com.quire.pdf.core.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.ui.theme.QuireDarkColorScheme
import com.quire.pdf.core.ui.theme.QuireLightColorScheme
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import org.junit.Test

class ReadingModeMatrixTest {

    @Test
    fun darkSmartInvertMatrix_mapsWhitePaperToDarkCharcoalAndBlackInkToWarmLight() {
        val matrix = buildDarkSmartInvertMatrix()
        assertThat(matrix).hasLength(20)
        // Alpha row remains identity
        assertThat(matrix.slice(15..19)).containsExactly(0f, 0f, 0f, 1f, 0f).inOrder()

        val (whiteR, whiteG, whiteB) = applyColorMatrixToRgb(matrix, 255, 255, 255)
        // Target paper: #16161A -> (22, 22, 26)
        assertThat(whiteR).isIn(21..23)
        assertThat(whiteG).isIn(21..23)
        assertThat(whiteB).isIn(25..27)

        val (blackR, blackG, blackB) = applyColorMatrixToRgb(matrix, 0, 0, 0)
        // Target ink: #E6E2DA -> (230, 226, 218)
        assertThat(blackR).isIn(229..231)
        assertThat(blackG).isIn(225..227)
        assertThat(blackB).isIn(217..219)

        val whiteOutLuma = 0.2126 * whiteR + 0.7152 * whiteG + 0.0722 * whiteB
        val blackOutLuma = 0.2126 * blackR + 0.7152 * blackG + 0.0722 * blackB
        assertThat(blackOutLuma).isGreaterThan(whiteOutLuma + 180.0)
    }

    @Test
    fun darkSmartInvertMatrix_preservesHueDirectionForColoredText() {
        val matrix = buildDarkSmartInvertMatrix()

        val (redR, redG, redB) = applyColorMatrixToRgb(matrix, 180, 0, 0)
        assertThat(redR).isGreaterThan(redG)
        assertThat(redR).isGreaterThan(redB)

        val (greenR, greenG, greenB) = applyColorMatrixToRgb(matrix, 0, 160, 0)
        assertThat(greenG).isGreaterThan(greenR)
        assertThat(greenG).isGreaterThan(greenB)

        val (blueR, blueG, blueB) = applyColorMatrixToRgb(matrix, 0, 0, 180)
        assertThat(blueB).isGreaterThan(blueR)
        assertThat(blueB).isGreaterThan(blueG)
    }

    @Test
    fun sepiaMatrix_reducesBlueChannelAndKeepsBlackCrisp() {
        val matrix = buildSepiaMatrix()
        assertThat(matrix).hasLength(20)
        assertThat(matrix.slice(15..19)).containsExactly(0f, 0f, 0f, 1f, 0f).inOrder()

        val (whiteR, whiteG, whiteB) = applyColorMatrixToRgb(matrix, 255, 255, 255)
        assertThat(whiteR).isEqualTo(255)
        assertThat(whiteG).isEqualTo(237)
        assertThat(whiteB).isEqualTo(204)
        assertThat(whiteR).isGreaterThan(whiteG)
        assertThat(whiteG).isGreaterThan(whiteB)

        val (blackR, blackG, blackB) = applyColorMatrixToRgb(matrix, 0, 0, 0)
        assertThat(blackR).isEqualTo(0)
        assertThat(blackG).isEqualTo(0)
        assertThat(blackB).isEqualTo(0)
    }

    @Test
    fun brandColorSchemesAndMonoTypography_matchSpecificationTokens() {
        assertThat(QuireLightColorScheme.background).isEqualTo(Color(0xFFFAF8F5))
        assertThat(QuireLightColorScheme.surfaceContainer).isEqualTo(Color(0xFFF2EFE9))
        assertThat(QuireLightColorScheme.primary).isEqualTo(Color(0xFF1B2432))
        assertThat(QuireLightColorScheme.secondary).isEqualTo(Color(0xFF4A5568))
        assertThat(QuireLightColorScheme.tertiary).isEqualTo(Color(0xFFC84B31))

        assertThat(QuireDarkColorScheme.background).isEqualTo(Color(0xFF111318))
        assertThat(QuireDarkColorScheme.surfaceContainer).isEqualTo(Color(0xFF1A1D24))
        assertThat(QuireDarkColorScheme.primary).isEqualTo(Color(0xFFE6E1DA))
        assertThat(QuireDarkColorScheme.secondary).isEqualTo(Color(0xFFA8B1BF))
        assertThat(QuireDarkColorScheme.tertiary).isEqualTo(Color(0xFFE87A64))

        assertThat(QuireMonoTextStyle.fontFamily).isEqualTo(FontFamily.Monospace)
        assertThat(QuireMonoTextStyle.fontFeatureSettings).isEqualTo("tnum")
    }
}
