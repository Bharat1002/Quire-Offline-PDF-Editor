package com.quire.pdf.feature.viewer.annotation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material.icons.rounded.BorderColor
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.SavedSignature
import com.quire.pdf.core.ui.components.ConfirmDiscardOrSaveSheet
import com.quire.pdf.core.ui.components.OperationProgressDialog
import com.quire.pdf.core.ui.util.toUserMessage

/**
 * Compact Material 3 bottom editing toolbar for Quire's non-destructive inline annotation studio.
 *
 * Includes tool selector (Pen, Highlighter, Text, Visual Signature Stamp, Eraser),
 * contextual color swatches & stroke/text presets, Undo/Redo, and **"Save a Copy"** CTA.
 */
@Composable
fun AnnotationToolbar(
    uiState: AnnotationUiState,
    onSelectTool: (AnnotationTool) -> Unit,
    onSelectColor: (Int) -> Unit,
    onSelectStrokeWidth: (StrokeWidthPreset) -> Unit,
    onSelectTextSize: (TextSizePreset) -> Unit,
    onOpenSignaturePicker: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSaveCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ContextualToolOptionsRow(
                uiState = uiState,
                onSelectColor = onSelectColor,
                onSelectStrokeWidth = onSelectStrokeWidth,
                onSelectTextSize = onSelectTextSize,
                onOpenSignaturePicker = onOpenSignaturePicker,
            )

            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    ToolSelectorButton(
                        icon = Icons.Rounded.Edit,
                        label = "Pen tool",
                        selected = uiState.activeTool == AnnotationTool.PEN,
                        onClick = { onSelectTool(AnnotationTool.PEN) },
                    )
                    ToolSelectorButton(
                        icon = Icons.Rounded.BorderColor,
                        label = "Highlighter tool",
                        selected = uiState.activeTool == AnnotationTool.HIGHLIGHTER,
                        onClick = { onSelectTool(AnnotationTool.HIGHLIGHTER) },
                    )
                    ToolSelectorButton(
                        icon = Icons.Rounded.TextFields,
                        label = "Text note tool",
                        selected = uiState.activeTool == AnnotationTool.TEXT_BOX,
                        onClick = { onSelectTool(AnnotationTool.TEXT_BOX) },
                    )
                    ToolSelectorButton(
                        icon = Icons.Rounded.Draw,
                        label = "Visual signature stamp",
                        selected = uiState.activeTool == AnnotationTool.SIGNATURE_STAMP,
                        onClick = { onSelectTool(AnnotationTool.SIGNATURE_STAMP) },
                    )
                    ToolSelectorButton(
                        icon = Icons.Rounded.AutoFixNormal,
                        label = "Eraser tool",
                        selected = uiState.activeTool == AnnotationTool.ERASER,
                        onClick = { onSelectTool(AnnotationTool.ERASER) },
                    )

                    Spacer(modifier = Modifier.width(4.dp))

                    IconButton(
                        onClick = onUndo,
                        enabled = uiState.canUndo,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Undo,
                            contentDescription = "Undo annotation",
                        )
                    }
                    IconButton(
                        onClick = onRedo,
                        enabled = uiState.canRedo,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Redo,
                            contentDescription = "Redo annotation",
                        )
                    }
                }

                Button(
                    onClick = onSaveCopy,
                    enabled = uiState.canSaveCopy,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SaveAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Save a Copy",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ContextualToolOptionsRow(
    uiState: AnnotationUiState,
    onSelectColor: (Int) -> Unit,
    onSelectStrokeWidth: (StrokeWidthPreset) -> Unit,
    onSelectTextSize: (TextSizePreset) -> Unit,
    onOpenSignaturePicker: () -> Unit,
) {
    when (uiState.activeTool) {
        AnnotationTool.PEN,
        AnnotationTool.HIGHLIGHTER,
        -> {
            val colors = if (uiState.activeTool == AnnotationTool.HIGHLIGHTER) {
                AnnotationPalette.highlighterColors
            } else {
                AnnotationPalette.penColors
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                colors.forEach { option ->
                    ColorDotOption(
                        option = option,
                        selected = option.argb == uiState.activeColorArgb,
                        onClick = { onSelectColor(option.argb) },
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                StrokeWidthPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = preset == uiState.strokeWidthPreset,
                        onClick = { onSelectStrokeWidth(preset) },
                        label = { Text(text = preset.label) },
                    )
                }
            }
        }

        AnnotationTool.TEXT_BOX -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AnnotationPalette.penColors.forEach { option ->
                    ColorDotOption(
                        option = option,
                        selected = option.argb == uiState.selectedTextColor,
                        onClick = { onSelectColor(option.argb) },
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                TextSizePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = preset == uiState.textSizePreset,
                        onClick = { onSelectTextSize(preset) },
                        label = { Text(text = preset.label) },
                    )
                }
            }
        }

        AnnotationTool.ERASER -> {
            Text(
                text = "Tap or drag over Quire markup to remove it. Original PDF content stays unchanged.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            )
        }

        AnnotationTool.SIGNATURE_STAMP -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (uiState.activeSignaturePlacement != null) {
                        "Drag, resize, or rotate your visual signature stamp, then tap Place."
                    } else {
                        "Visual signature stamp (image overlay, not a digital certificate)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )
                FilledTonalButton(
                    onClick = onOpenSignaturePicker,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = "Signatures")
                }
            }
        }
    }
}

@Composable
private fun ToolSelectorButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        Color.Transparent
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                this.selected = selected
                this.contentDescription = label
            },
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(12.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun ColorDotOption(
    option: ColorOption,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                this.selected = selected
                this.contentDescription = option.label
            },
        contentAlignment = Alignment.Center,
    ) {
        val swatchSize = if (selected) 28.dp else 22.dp
        Box(
            modifier = Modifier
                .size(swatchSize)
                .clip(CircleShape)
                .background(Color(option.argb))
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outline
                    },
                    shape = CircleShape,
                ),
        )
    }
}

/**
 * Honest, non-blocking read-only disclosure banner for XFA or unsupported PDF forms (ADR-011).
 */
@Composable
fun FormReadOnlyNoticeBanner(
    notice: FormSupportNotice,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = null,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = notice.title,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = notice.message,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Dismiss form notice",
                )
            }
        }
    }
}

/**
 * Recovery banner displayed whenever a SAF Save a Copy export fails or is cancelled.
 * Surfaces explicit Retry Save and Discard actions while retaining the validated local pending PDF.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PendingExportRetryBanner(
    error: PdfError,
    suggestedFileName: String,
    onRetrySave: () -> Unit,
    onDiscardPending: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Could not finish saving \"$suggestedFileName\"",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = error.toUserMessage(),
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onRetrySave,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = "Retry Save")
                }
                OutlinedButton(
                    onClick = onDiscardPending,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = "Discard Copy")
                }
            }
        }
    }
}

/**
 * Convenience host wiring modal dialogs & bottom sheets owned by [AnnotationSessionViewModel]
 * so `ViewerScreen.kt` can attach them cleanly in one place.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnnotationSessionDialogs(
    uiState: AnnotationUiState,
    currentPageIndex: Int,
    signatureBitmapProvider: suspend (assetKey: String) -> ImageBitmap?,
    onSelectTextColor: (Int) -> Unit,
    onSelectTextSize: (TextSizePreset) -> Unit,
    onCommitTextBox: (text: String, pageIndex: Int, anchor: com.quire.pdf.core.model.NormalizedPoint) -> Unit,
    onDismissTextBoxDraft: () -> Unit,
    onSelectSavedSignature: (SavedSignature, Int) -> Unit,
    onSaveNewSignature: (label: String, pngBytes: ByteArray, aspectRatio: Float) -> Unit,
    onDeleteSavedSignature: (Long) -> Unit,
    onDismissSignatureSheet: () -> Unit,
    onCancelOperation: () -> Unit,
    onSaveCopyFromDiscardSheet: () -> Unit,
    onDiscardAndExit: () -> Unit,
    onKeepEditing: () -> Unit,
) {
    val activeOp = uiState.activeOperation
    if (activeOp != null) {
        OperationProgressDialog(
            progress = activeOp.progress,
            title = activeOp.title,
            onCancel = onCancelOperation,
        )
    }

    val draft = uiState.pendingTextBoxDraft
    if (draft != null) {
        AnnotationTextBoxDialog(
            draft = draft,
            selectedColorArgb = uiState.selectedTextColor,
            selectedTextSize = uiState.textSizePreset,
            onSelectColor = onSelectTextColor,
            onSelectTextSize = onSelectTextSize,
            onConfirm = { text ->
                onCommitTextBox(text, draft.pageIndex, draft.anchorNormalized)
            },
            onDismiss = onDismissTextBoxDraft,
        )
    }

    if (uiState.isSignatureSheetOpen) {
        SignaturePadSheet(
            savedSignatures = uiState.savedSignatures,
            signatureBitmapProvider = signatureBitmapProvider,
            onSelectSignature = { sig -> onSelectSavedSignature(sig, currentPageIndex) },
            onSaveNewSignature = onSaveNewSignature,
            onDeleteSignature = onDeleteSavedSignature,
            onDismiss = onDismissSignatureSheet,
        )
    }

    if (uiState.showDiscardOrSaveSheet) {
        ConfirmDiscardOrSaveSheet(
            onSaveCopy = onSaveCopyFromDiscardSheet,
            onDiscard = onDiscardAndExit,
            onKeepEditing = onKeepEditing,
        )
    }
}
