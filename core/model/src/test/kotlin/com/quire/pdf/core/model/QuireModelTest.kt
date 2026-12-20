package com.quire.pdf.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class QuireModelTest {

    @Test
    fun progressFraction_handlesNullAndBounds() {
        assertThat(PdfOperationProgress(PdfOperationStage.PARSING).fraction).isNull()
        assertThat(PdfOperationProgress(PdfOperationStage.PARSING, 0, 0).fraction).isNull()
        assertThat(PdfOperationProgress(PdfOperationStage.PROCESSING_PAGES, 5, 10).fraction).isWithin(0.001f).of(0.5f)
        assertThat(PdfOperationProgress(PdfOperationStage.PROCESSING_PAGES, 15, 10).fraction).isWithin(0.001f).of(1.0f)
    }

    @Test
    fun passwordWrapper_redactsToStringAndClearsMemory() {
        val secret = PdfPassword.from("SuperSecret123!")
        assertThat(secret.toString()).doesNotContain("SuperSecret")
        assertThat(secret.asStringUnsafe()).isEqualTo("SuperSecret123!")
        secret.clear()
        assertThat(secret.asStringUnsafe()).isEqualTo("\u0000".repeat("SuperSecret123!".length))
    }

    @Test
    fun normalizedRect_clampsProperly() {
        val clamped = NormalizedRect(-0.5f, 0.2f, 1.5f, 0.1f).clamped()
        assertThat(clamped.left).isEqualTo(0f)
        assertThat(clamped.top).isEqualTo(0.2f)
        assertThat(clamped.right).isEqualTo(1f)
        assertThat(clamped.bottom).isEqualTo(0.2f)
    }

    @Test
    fun rotationDegrees_cyclesCwAndCcw() {
        assertThat(RotationDegrees.DEG_0.rotatedCw()).isEqualTo(RotationDegrees.DEG_90)
        assertThat(RotationDegrees.DEG_270.rotatedCw()).isEqualTo(RotationDegrees.DEG_0)
        assertThat(RotationDegrees.DEG_0.rotatedCcw()).isEqualTo(RotationDegrees.DEG_270)
        assertThat(RotationDegrees.fromDegrees(-90)).isEqualTo(RotationDegrees.DEG_270)
    }

    @Test
    fun compressionOutcome_computesSavedPercentSafely() {
        val pending = PendingPdfOutput("id1", "out.pdf", 250L, 2, 0L, "Compress")
        val reduced = CompressionOutcome(originalBytes = 1000L, pendingOutput = pending, wasReduced = true)
        assertThat(reduced.savedPercent).isEqualTo(75)

        val notReduced = CompressionOutcome(originalBytes = 100L, pendingOutput = pending, wasReduced = false)
        assertThat(notReduced.savedPercent).isEqualTo(0)
    }
}
