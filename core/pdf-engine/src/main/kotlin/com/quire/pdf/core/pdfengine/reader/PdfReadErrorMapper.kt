package com.quire.pdf.core.pdfengine.reader

import android.graphics.pdf.PdfRenderer
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfFormSupport
import kotlinx.coroutines.CancellationException
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Pure mapping helpers translating Android 15 `PdfRenderer` platform signals and exceptions
 * into privacy-safe [PdfError] and [PdfFormSupport] domain values.
 *
 * All mapping functions strictly rethrow [CancellationException] and never leak raw exception
 * messages, file paths, or SAF content URIs into UI-facing errors.
 */
object PdfReadErrorMapper {

    fun mapFormType(pdfFormType: Int): PdfFormSupport = when (pdfFormType) {
        PdfRenderer.PDF_FORM_TYPE_ACRO_FORM -> PdfFormSupport.ACROFORM_SUPPORTED
        PdfRenderer.PDF_FORM_TYPE_XFA_FULL,
        PdfRenderer.PDF_FORM_TYPE_XFA_FOREGROUND,
        -> PdfFormSupport.XFA_READ_ONLY
        else -> PdfFormSupport.NONE
    }

    fun mapDescriptorOpenError(
        error: Throwable,
        safeDisplayName: String?,
    ): PdfError {
        if (error is CancellationException) throw error
        return when (error) {
            is SecurityException -> PdfError.PermissionRevoked
            is FileNotFoundException -> PdfError.FileNotFound(safeDisplayName = safeDisplayName)
            is IOException -> PdfError.CorruptedDocument("Unable to read PDF source descriptor.")
            else -> PdfError.Unknown(
                safeMessage = "Unable to open PDF source.",
                causeType = error::class.simpleName,
            )
        }
    }

    fun mapRendererOpenError(
        error: Throwable,
        passwordProvided: Boolean,
        safeDisplayName: String?,
    ): PdfError {
        if (error is CancellationException) throw error
        return when (error) {
            is SecurityException -> if (passwordProvided) {
                PdfError.InvalidPassword
            } else {
                PdfError.PasswordRequired(safeDisplayName = safeDisplayName)
            }
            is IOException -> PdfError.CorruptedDocument("Unable to open PDF document.")
            is IllegalArgumentException,
            is IllegalStateException,
            -> PdfError.CorruptedDocument("PDF document structure is invalid or unreadable.")
            is OutOfMemoryError -> PdfError.Unknown(
                safeMessage = "Insufficient memory to open PDF document.",
                causeType = "OutOfMemoryError",
            )
            else -> PdfError.Unknown(
                safeMessage = "Unexpected error while opening PDF document.",
                causeType = error::class.simpleName,
            )
        }
    }

    fun mapRuntimeError(
        error: Throwable,
        safeFallbackMessage: String,
    ): PdfError {
        if (error is CancellationException) throw error
        return when (error) {
            is SecurityException -> PdfError.PermissionRevoked
            is IOException -> PdfError.CorruptedDocument(safeFallbackMessage)
            is OutOfMemoryError -> PdfError.Unknown(
                safeMessage = "Insufficient memory to complete PDF operation.",
                causeType = "OutOfMemoryError",
            )
            else -> PdfError.Unknown(
                safeMessage = safeFallbackMessage,
                causeType = error::class.simpleName,
            )
        }
    }
}
