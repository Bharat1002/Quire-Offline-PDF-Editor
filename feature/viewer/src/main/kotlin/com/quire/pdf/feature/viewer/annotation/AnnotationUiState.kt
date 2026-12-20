package com.quire.pdf.feature.viewer.annotation

import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.NormalizedRect
import com.quire.pdf.core.model.PdfAnnotationCommand
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfFormSupport
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.SavedSignature
import com.quire.pdf.core.model.SignatureStampSpec

/**
 * Tools available inside Quire's non-destructive inline annotation studio.
 *
 * Strictly obeys ADR-011:
 * - No fake white-box "redaction" tool.
 * - Signatures are explicitly visual image stamps, never cryptographic certificates.
 */
enum class AnnotationTool {
    PEN,
    HIGHLIGHTER,
    TEXT_BOX,
    ERASER,
    SIGNATURE_STAMP,
}

enum class StrokeWidthPreset(
    val label: String,
    /** Fraction of page visual width for pen ink strokes. */
    val penWidthFraction: Float,
    /** Fraction of page visual width for highlighter strokes. */
    val highlighterWidthFraction: Float,
    /** Stroke width in px on the visual signature drawing pad. */
    val signaturePadWidthPx: Float,
) {
    THIN(
        label = "Fine",
        penWidthFraction = 0.0028f,
        highlighterWidthFraction = 0.016f,
        signaturePadWidthPx = 4.5f,
    ),
    MEDIUM(
        label = "Medium",
        penWidthFraction = 0.005f,
        highlighterWidthFraction = 0.026f,
        signaturePadWidthPx = 7.5f,
    ),
    THICK(
        label = "Bold",
        penWidthFraction = 0.009f,
        highlighterWidthFraction = 0.038f,
        signaturePadWidthPx = 11.5f,
    ),
}

enum class TextSizePreset(
    val label: String,
    val fontSizePt: Float,
) {
    SMALL("Small", 12f),
    MEDIUM("Medium", 15f),
    LARGE("Large", 20f),
}

data class ColorOption(
    val label: String,
    val argb: Int,
)

/** Restrained, legible offline color presets for pen, text, highlighter, and signature ink. */
object AnnotationPalette {
    val InkBlack: Int = 0xFF1B1C1E.toInt()
    val NavyBlue: Int = 0xFF1B3A6B.toInt()
    val CrimsonRed: Int = 0xFFB3261E.toInt()
    val ForestGreen: Int = 0xFF1E5E3A.toInt()

    val HighlighterYellow: Int = 0x66F5D033.toInt()
    val HighlighterMint: Int = 0x665CD6A8.toInt()
    val HighlighterRose: Int = 0x66F27999.toInt()

    val SignatureBlack: Int = 0xFF111318.toInt()
    val SignatureBlue: Int = 0xFF163B7A.toInt()
    val SignatureRed: Int = 0xFF9E1F1F.toInt()

    val penColors: List<ColorOption> = listOf(
        ColorOption("Ink Black", InkBlack),
        ColorOption("Navy Blue", NavyBlue),
        ColorOption("Crimson Red", CrimsonRed),
        ColorOption("Forest Green", ForestGreen),
    )

    val highlighterColors: List<ColorOption> = listOf(
        ColorOption("Highlighter Yellow", HighlighterYellow),
        ColorOption("Highlighter Mint", HighlighterMint),
        ColorOption("Highlighter Rose", HighlighterRose),
    )

    val signatureColors: List<ColorOption> = listOf(
        ColorOption("Black Ink", SignatureBlack),
        ColorOption("Blue Ink", SignatureBlue),
        ColorOption("Red Ink", SignatureRed),
    )
}

/** Interactive visual signature stamp currently being positioned on a page before confirmation. */
data class PendingSignaturePlacement(
    val signature: SavedSignature,
    val pageIndex: Int,
    val boundsNormalized: NormalizedRect,
    val rotationDegrees: Float = 0f,
) {
    fun toSignatureStampSpec(): SignatureStampSpec = SignatureStampSpec(
        signatureAssetKey = signature.assetKey,
        pageIndex = pageIndex,
        boundsNormalized = boundsNormalized.clamped(),
        rotationDegrees = rotationDegrees,
    )
}

/** Pending tap location where the user is entering text for a new overlay text box. */
data class PendingTextBoxDraft(
    val pageIndex: Int,
    val anchorNormalized: NormalizedPoint,
    val initialText: String = "",
)

/** Active blocking mutation or SAF export operation shown via OperationProgressDialog. */
data class ActiveAnnotationOperation(
    val title: String,
    val progress: PdfOperationProgress,
)

/** Durable non-destructive Save a Copy lifecycle (ADR-004). */
sealed interface AnnotationExportState {
    data object Idle : AnnotationExportState

    /** Validated pending PDF is ready locally; UI should launch SAF CreateDocument. */
    data class ReadyToExport(val pending: PendingPdfOutput) : AnnotationExportState

    /** SAF streaming failed or was cancelled; pending output is retained locally for retry. */
    data class ExportFailed(
        val pending: PendingPdfOutput,
        val error: PdfError,
    ) : AnnotationExportState

    /** Export succeeded and pending file was cleaned up. */
    data class ExportSucceeded(
        val suggestedFileName: String,
        val bytesWritten: Long,
        val warnings: List<String> = emptyList(),
    ) : AnnotationExportState
}

/** Honest, non-blocking disclosure for form capabilities (ADR-011). */
data class FormSupportNotice(
    val title: String,
    val message: String,
    val isReadOnly: Boolean,
)

/**
 * Immutable UI state for an active document's annotation, visual signature stamp,
 * and form-support notice session.
 */
data class AnnotationUiState(
    val documentUri: String? = null,
    val isEditing: Boolean = false,
    val activeTool: AnnotationTool = AnnotationTool.PEN,
    val selectedPenColor: Int = AnnotationPalette.InkBlack,
    val selectedHighlighterColor: Int = AnnotationPalette.HighlighterYellow,
    val selectedTextColor: Int = AnnotationPalette.InkBlack,
    val strokeWidthPreset: StrokeWidthPreset = StrokeWidthPreset.MEDIUM,
    val textSizePreset: TextSizePreset = TextSizePreset.MEDIUM,
    val commands: List<PdfAnnotationCommand> = emptyList(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val hasUnsavedChanges: Boolean = false,
    val savedSignatures: List<SavedSignature> = emptyList(),
    val activeSignaturePlacement: PendingSignaturePlacement? = null,
    val pendingTextBoxDraft: PendingTextBoxDraft? = null,
    val isSignatureSheetOpen: Boolean = false,
    val showDiscardOrSaveSheet: Boolean = false,
    val formSupport: PdfFormSupport = PdfFormSupport.NONE,
    val formNotice: FormSupportNotice? = null,
    val isFormNoticeDismissed: Boolean = false,
    val activeOperation: ActiveAnnotationOperation? = null,
    val exportState: AnnotationExportState = AnnotationExportState.Idle,
    val error: PdfError? = null,
) {
    val activeColorArgb: Int
        get() = when (activeTool) {
            AnnotationTool.HIGHLIGHTER -> selectedHighlighterColor
            AnnotationTool.TEXT_BOX -> selectedTextColor
            else -> selectedPenColor
        }

    val activeStrokeWidthFraction: Float
        get() = when (activeTool) {
            AnnotationTool.HIGHLIGHTER -> strokeWidthPreset.highlighterWidthFraction
            else -> strokeWidthPreset.penWidthFraction
        }

    val activePendingOutput: PendingPdfOutput?
        get() = when (val state = exportState) {
            is AnnotationExportState.ReadyToExport -> state.pending
            is AnnotationExportState.ExportFailed -> state.pending
            AnnotationExportState.Idle,
            is AnnotationExportState.ExportSucceeded,
            -> null
        }

    val hasDirtySession: Boolean
        get() = hasUnsavedChanges || activePendingOutput != null || activeSignaturePlacement != null

    val canSaveCopy: Boolean
        get() = activeOperation == null && (commands.isNotEmpty() || activePendingOutput != null)

    val shouldShowFormNotice: Boolean
        get() = formNotice != null && !isFormNoticeDismissed

    fun commandsForPage(pageIndex: Int): List<PdfAnnotationCommand> =
        commands.filter { it.pageIndex == pageIndex }
}
