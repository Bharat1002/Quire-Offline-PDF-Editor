package com.quire.pdf.core.pdfengine.reader

import android.graphics.pdf.PdfRenderer
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfFormSupport
import kotlinx.coroutines.CancellationException
import org.junit.Assert.fail
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException

class PdfReadErrorMapperTest {

    @Test
    fun mapFormType_mapsAllAndroid15FormTypes() {
        assertThat(PdfReadErrorMapper.mapFormType(PdfRenderer.PDF_FORM_TYPE_ACRO_FORM))
            .isEqualTo(PdfFormSupport.ACROFORM_SUPPORTED)
        assertThat(PdfReadErrorMapper.mapFormType(PdfRenderer.PDF_FORM_TYPE_XFA_FULL))
            .isEqualTo(PdfFormSupport.XFA_READ_ONLY)
        assertThat(PdfReadErrorMapper.mapFormType(PdfRenderer.PDF_FORM_TYPE_XFA_FOREGROUND))
            .isEqualTo(PdfFormSupport.XFA_READ_ONLY)
        assertThat(PdfReadErrorMapper.mapFormType(PdfRenderer.PDF_FORM_TYPE_NONE))
            .isEqualTo(PdfFormSupport.NONE)
        assertThat(PdfReadErrorMapper.mapFormType(999))
            .isEqualTo(PdfFormSupport.NONE)
    }

    @Test
    fun mapDescriptorOpenError_mapsSecurityAndFileNotFoundSafely() {
        assertThat(
            PdfReadErrorMapper.mapDescriptorOpenError(
                SecurityException("content://secret/uri"),
                safeDisplayName = "report.pdf",
            ),
        ).isEqualTo(PdfError.PermissionRevoked)

        assertThat(
            PdfReadErrorMapper.mapDescriptorOpenError(
                FileNotFoundException("/private/path/secret.pdf"),
                safeDisplayName = "report.pdf",
            ),
        ).isEqualTo(PdfError.FileNotFound(safeDisplayName = "report.pdf"))

        val ioError = PdfReadErrorMapper.mapDescriptorOpenError(
            IOException("raw /data/user/0/secret"),
            safeDisplayName = "report.pdf",
        )
        assertThat(ioError).isInstanceOf(PdfError.CorruptedDocument::class.java)
        assertThat((ioError as PdfError.CorruptedDocument).safeMessage).doesNotContain("/data/")
    }

    @Test
    fun mapRendererOpenError_distinguishesPasswordRequiredFromInvalidPassword() {
        val noPassword = PdfReadErrorMapper.mapRendererOpenError(
            error = SecurityException("Password required"),
            passwordProvided = false,
            safeDisplayName = "locked.pdf",
        )
        assertThat(noPassword).isEqualTo(PdfError.PasswordRequired(safeDisplayName = "locked.pdf"))

        val wrongPassword = PdfReadErrorMapper.mapRendererOpenError(
            error = SecurityException("Bad password"),
            passwordProvided = true,
            safeDisplayName = "locked.pdf",
        )
        assertThat(wrongPassword).isEqualTo(PdfError.InvalidPassword)

        val corrupt = PdfReadErrorMapper.mapRendererOpenError(
            error = IOException("bad header in content://private/doc"),
            passwordProvided = false,
            safeDisplayName = "corrupt.pdf",
        )
        assertThat(corrupt).isInstanceOf(PdfError.CorruptedDocument::class.java)
        assertThat((corrupt as PdfError.CorruptedDocument).safeMessage).doesNotContain("content://")
    }

    @Test
    fun mapErrors_alwaysRethrowCancellationException() {
        try {
            PdfReadErrorMapper.mapDescriptorOpenError(CancellationException("cancel"), "doc.pdf")
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // expected
        }

        try {
            PdfReadErrorMapper.mapRendererOpenError(CancellationException("cancel"), false, "doc.pdf")
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // expected
        }

        try {
            PdfReadErrorMapper.mapRuntimeError(CancellationException("cancel"), "fallback")
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // expected
        }
    }

    @Test
    fun mapRuntimeError_mapsOutOfMemoryAndNeverLeaksSensitiveMessage() {
        val oom = PdfReadErrorMapper.mapRuntimeError(
            OutOfMemoryError("alloc failed"),
            safeFallbackMessage = "Render failed",
        )
        assertThat(oom).isInstanceOf(PdfError.Unknown::class.java)
        assertThat((oom as PdfError.Unknown).causeType).isEqualTo("OutOfMemoryError")

        val unknown = PdfReadErrorMapper.mapRuntimeError(
            RuntimeException("content://com.secret.provider/private_file.pdf"),
            safeFallbackMessage = "Render failed",
        )
        assertThat(unknown).isEqualTo(
            PdfError.Unknown(safeMessage = "Render failed", causeType = "RuntimeException"),
        )
    }
}
