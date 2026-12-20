package com.quire.pdf.core.model

/** Typed, privacy-safe error taxonomy (never embed full URIs or raw stack traces). */
sealed interface PdfError {
    data class FileNotFound(val safeDisplayName: String? = null) : PdfError
    data object PermissionRevoked : PdfError
    data object ReadOnlySource : PdfError
    data object DestinationUnavailable : PdfError
    data object DestinationWriteFailed : PdfError
    data class PasswordRequired(val safeDisplayName: String? = null) : PdfError
    data object InvalidPassword : PdfError
    data object UnsupportedEncryption : PdfError
    data class CorruptedDocument(val safeMessage: String) : PdfError
    data class UnsupportedFeature(val feature: String, val detail: String? = null) : PdfError
    data class InvalidPageRange(val expression: String, val pageCount: Int) : PdfError
    data class InsufficientStorage(val requiredBytes: Long?, val availableBytes: Long?) : PdfError
    data class OutputValidationFailed(val reason: String) : PdfError
    /** UI state only; suspend code MUST rethrow CancellationException. */
    data object Cancelled : PdfError
    data class Unknown(val safeMessage: String, val causeType: String? = null) : PdfError
}

sealed interface QuireResult<out T> {
    data class Success<T>(val data: T, val warnings: List<String> = emptyList()) : QuireResult<T>
    data class Failure(val error: PdfError) : QuireResult<Nothing>
}

inline fun <T, R> QuireResult<T>.map(transform: (T) -> R): QuireResult<R> = when (this) {
    is QuireResult.Success -> QuireResult.Success(transform(data), warnings)
    is QuireResult.Failure -> this
}

enum class PdfOperationStage {
    PREPARING,
    SPOOLING_INPUT,
    PARSING,
    PROCESSING_PAGES,
    WRITING_OUTPUT,
    VALIDATING,
    EXPORTING,
}

/** Honest progress snapshot: completed/total are null when indeterminate. */
data class PdfOperationProgress(
    val stage: PdfOperationStage,
    val completed: Long? = null,
    val total: Long? = null,
    val itemLabel: String? = null,
) {
    val fraction: Float?
        get() = if (completed == null || total == null || total <= 0L) {
            null
        } else {
            (completed.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }
}

/** Short-lived password wrapper preventing accidental toString() secret leaks. */
class PdfPassword(chars: CharArray) {
    private val value: CharArray = chars.copyOf()

    fun asCharArrayCopy(): CharArray = value.copyOf()

    fun asStringUnsafe(): String = String(value)

    fun isEmpty(): Boolean = value.isEmpty()

    fun clear() {
        value.fill('\u0000')
    }

    override fun toString(): String = "PdfPassword(***)"

    companion object {
        fun from(raw: String): PdfPassword = PdfPassword(raw.toCharArray())
    }
}
