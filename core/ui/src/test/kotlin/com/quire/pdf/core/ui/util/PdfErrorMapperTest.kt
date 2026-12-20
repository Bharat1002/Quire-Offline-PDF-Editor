package com.quire.pdf.core.ui.util

import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.ui.components.toBadgeLabel
import org.junit.Test

class PdfErrorMapperTest {

    @Test
    fun toUserMessage_coversEverySealedPdfErrorVariantWithNonBlankCopy() {
        val allVariants: List<PdfError> = listOf(
            PdfError.FileNotFound("Quarterly_Report.pdf"),
            PdfError.FileNotFound(null),
            PdfError.PermissionRevoked,
            PdfError.ReadOnlySource,
            PdfError.DestinationUnavailable,
            PdfError.DestinationWriteFailed,
            PdfError.PasswordRequired("Tax_2026.pdf"),
            PdfError.PasswordRequired(null),
            PdfError.InvalidPassword,
            PdfError.UnsupportedEncryption,
            PdfError.CorruptedDocument("Missing xref table"),
            PdfError.CorruptedDocument(""),
            PdfError.UnsupportedFeature(feature = "XFA forms", detail = "read-only preview only"),
            PdfError.UnsupportedFeature(feature = "3D annotations", detail = null),
            PdfError.InvalidPageRange(expression = "1-99", pageCount = 12),
            PdfError.InvalidPageRange(expression = "2", pageCount = 1),
            PdfError.InsufficientStorage(requiredBytes = 20_000_000L, availableBytes = 4_000_000L),
            PdfError.InsufficientStorage(requiredBytes = 10_485_760L, availableBytes = null),
            PdfError.InsufficientStorage(requiredBytes = null, availableBytes = null),
            PdfError.OutputValidationFailed("Empty page tree"),
            PdfError.OutputValidationFailed(""),
            PdfError.Cancelled,
            PdfError.Unknown(safeMessage = "Unexpected renderer state", causeType = "IllegalStateException"),
            PdfError.Unknown(safeMessage = "", causeType = null),
        )

        allVariants.forEach { error ->
            val message = error.toUserMessage()
            assertThat(message).isNotEmpty()
            assertThat(message.trim()).isEqualTo(message)
        }
    }

    @Test
    fun toUserMessage_includesSpecificContextForKeyErrors() {
        assertThat(PdfError.FileNotFound("Invoice.pdf").toUserMessage())
            .contains("Invoice.pdf")
        assertThat(PdfError.PasswordRequired("Secret.pdf").toUserMessage())
            .contains("Secret.pdf")
        assertThat(PdfError.DestinationWriteFailed.toUserMessage())
            .contains("kept locally")
        assertThat(PdfError.ReadOnlySource.toUserMessage())
            .contains("new copy")
        assertThat(PdfError.InvalidPageRange("5-20", pageCount = 10).toUserMessage())
            .contains("1 and 10")
        assertThat(
            PdfError.InsufficientStorage(
                requiredBytes = 5L * 1024L * 1024L,
                availableBytes = 1024L * 1024L,
            ).toUserMessage(),
        ).contains("5.0 MB")
        assertThat(PdfError.OutputValidationFailed("Corrupt trailer").toUserMessage())
            .contains("original file is unchanged")
        assertThat(PdfError.Cancelled.toUserMessage())
            .isEqualTo("Operation cancelled.")
    }

    @Test
    fun toUserMessage_sanitizesSensitiveUrisAndStackTraces() {
        val uriLeak = PdfError.FileNotFound("content://com.android.externalstorage.documents/document/primary%3ASecret.pdf")
        assertThat(uriLeak.toUserMessage()).doesNotContain("content://")

        val stackLeak = PdfError.Unknown(
            safeMessage = "java.io.IOException: failed\n\tat com.quire.pdf.Engine.open(Engine.kt:42)",
            causeType = "IOException",
        )
        assertThat(stackLeak.toUserMessage()).doesNotContain("IOException")
        assertThat(stackLeak.toUserMessage()).doesNotContain("Engine.kt")

        val filePathLeak = PdfError.CorruptedDocument("Cannot read /data/user/0/com.quire.pdf/files/secret.pdf")
        assertThat(filePathLeak.toUserMessage()).doesNotContain("/data/user")
    }

    @Test
    fun toStageLabel_mapsAllOperationStages() {
        PdfOperationStage.entries.forEach { stage ->
            val label = stage.toStageLabel()
            assertThat(label).isNotEmpty()
        }
        assertThat(PdfOperationStage.PREPARING.toStageLabel()).isEqualTo("Preparing...")
        assertThat(PdfOperationStage.EXPORTING.toStageLabel()).isEqualTo("Saving copy...")
    }

    @Test
    fun accessStateBadgeLabels_matchExpectedVisibility() {
        assertThat(DocumentAccessState.UNAVAILABLE.toBadgeLabel()).isEqualTo("Unavailable")
        assertThat(DocumentAccessState.TEMPORARY.toBadgeLabel()).isEqualTo("Temporary")
        assertThat(DocumentAccessState.PERSISTENT_READ_ONLY.toBadgeLabel()).isEqualTo("Read-only")
        assertThat(DocumentAccessState.PERSISTENT_READ_WRITE.toBadgeLabel()).isNull()
        assertThat(DocumentAccessState.UNKNOWN.toBadgeLabel()).isNull()
    }
}
