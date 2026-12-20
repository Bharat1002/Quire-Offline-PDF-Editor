package com.quire.pdf.core.ui.util

import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationStage

private val SENSITIVE_URI_REGEX = Regex(
    pattern = """(content://|file://|/[a-zA-Z0-9._-]+/[a-zA-Z0-9._/-]+|[A-Za-z]:\\[^\s]+)""",
    option = RegexOption.IGNORE_CASE,
)

private val STACK_TRACE_REGEX = Regex(
    pattern = """(\bat\s+[a-zA-Z0-9_.$]+\(|Exception:|Error:|Caused by:)""",
)

/**
 * Maps every sealed [PdfError] variant to clean, honest, privacy-safe user copy.
 * Never embeds raw SAF content URIs, local file paths, or stack traces.
 */
fun PdfError.toUserMessage(): String = when (this) {
    is PdfError.FileNotFound -> {
        val name = sanitizeDisplayName(safeDisplayName)
        if (name != null) {
            "Could not find \"$name\". It may have been moved or deleted."
        } else {
            "Could not find this file. It may have been moved or deleted."
        }
    }

    PdfError.PermissionRevoked ->
        "Access to this file was revoked by Android. Choose the file again to reopen it."

    PdfError.ReadOnlySource ->
        "This file is read-only. You can still view it and save your edits as a new copy."

    PdfError.DestinationUnavailable ->
        "The selected save location is currently unavailable. Choose another location and try again."

    PdfError.DestinationWriteFailed ->
        "Could not finish saving to the selected location. Your processed copy is kept locally so you can retry."

    is PdfError.PasswordRequired -> {
        val name = sanitizeDisplayName(safeDisplayName)
        if (name != null) {
            "\"$name\" is password-protected. Enter the password to open it."
        } else {
            "This PDF is password-protected. Enter the password to open it."
        }
    }

    PdfError.InvalidPassword ->
        "Incorrect password. Check your entry and try again."

    PdfError.UnsupportedEncryption ->
        "This PDF uses an encryption method that Quire cannot unlock offline."

    is PdfError.CorruptedDocument -> {
        val detail = sanitizeDetail(safeMessage)
        if (detail != null) {
            "This PDF appears to be damaged or unreadable: $detail"
        } else {
            "This PDF appears to be damaged or unreadable."
        }
    }

    is PdfError.UnsupportedFeature -> {
        val safeFeature = sanitizeDetail(feature) ?: "This PDF feature"
        val safeDetail = sanitizeDetail(detail)
        if (safeDetail != null) {
            "$safeFeature is not supported in this version of Quire ($safeDetail)."
        } else {
            "$safeFeature is not supported in this version of Quire."
        }
    }

    is PdfError.InvalidPageRange -> {
        val safeExpr = sanitizeDetail(expression) ?: "The entered range"
        if (pageCount <= 1) {
            "\"$safeExpr\" is not a valid page range for a $pageCount-page document."
        } else {
            "\"$safeExpr\" is not a valid page range for a $pageCount-page document. Enter pages between 1 and $pageCount."
        }
    }

    is PdfError.InsufficientStorage -> {
        val req = requiredBytes
        val avail = availableBytes
        when {
            req != null && avail != null ->
                "Not enough free storage on this device. Needed about ${formatFileSize(req)}, with ${formatFileSize(avail)} available."
            req != null ->
                "Not enough free storage on this device. Free up at least ${formatFileSize(req)} and try again."
            else ->
                "Not enough free storage on this device. Free up some space and try again."
        }
    }

    is PdfError.OutputValidationFailed -> {
        val safeReason = sanitizeDetail(reason)
        if (safeReason != null) {
            "The generated PDF failed validation and was not saved ($safeReason). Your original file is unchanged."
        } else {
            "The generated PDF failed validation and was not saved. Your original file is unchanged."
        }
    }

    PdfError.Cancelled ->
        "Operation cancelled."

    is PdfError.Unknown -> {
        sanitizeDetail(safeMessage)
            ?: "Something went wrong while working with this PDF. Please try again."
    }
}

/**
 * Maps a [PdfOperationStage] to concise, honest progress copy.
 */
fun PdfOperationStage.toStageLabel(): String = when (this) {
    PdfOperationStage.PREPARING -> "Preparing..."
    PdfOperationStage.SPOOLING_INPUT -> "Reading local copy..."
    PdfOperationStage.PARSING -> "Analyzing PDF..."
    PdfOperationStage.PROCESSING_PAGES -> "Processing pages..."
    PdfOperationStage.WRITING_OUTPUT -> "Writing PDF..."
    PdfOperationStage.VALIDATING -> "Validating output..."
    PdfOperationStage.EXPORTING -> "Saving copy..."
}

private fun sanitizeDisplayName(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    if (SENSITIVE_URI_REGEX.containsMatchIn(trimmed)) return null
    return trimmed.replace('\n', ' ').replace('\r', ' ')
}

private fun sanitizeDetail(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    if (SENSITIVE_URI_REGEX.containsMatchIn(trimmed)) return null
    if (STACK_TRACE_REGEX.containsMatchIn(trimmed)) return null
    return trimmed.replace('\n', ' ').replace('\r', ' ')
}
