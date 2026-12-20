package com.quire.pdf.feature.viewer.annotation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quire.pdf.core.model.SavedSignature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Offline visual signature picker & drawing pad ModalBottomSheet.
 *
 * Strictly obeys ADR-011:
 * - Always labels saved and drawn items as *"Visual signature stamp"* (never *"Digitally signed"*).
 * - Tightly crops drawn strokes into transparent `ARGB_8888` PNG bytes via [SignaturePngEncoder].
 * - Never logs signature bytes or pixel data.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignaturePadSheet(
    savedSignatures: List<SavedSignature>,
    signatureBitmapProvider: suspend (assetKey: String) -> ImageBitmap?,
    onSelectSignature: (SavedSignature) -> Unit,
    onSaveNewSignature: (label: String, pngBytes: ByteArray, aspectRatio: Float) -> Unit,
    onDeleteSignature: (Long) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
    var isDrawingMode by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (isDrawingMode) "Draw Visual Signature Stamp" else "Visual Signature Stamps",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Saved locally on this device as a transparent visual image stamp, not a cryptographic digital signature.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (isDrawingMode) {
                SignatureDrawingPadContent(
                    onCancel = {
                        if (savedSignatures.isNotEmpty()) {
                            isDrawingMode = false
                        } else {
                            onDismiss()
                        }
                    },
                    onSave = { label, pngBytes, aspectRatio ->
                        onSaveNewSignature(label, pngBytes, aspectRatio)
                        isDrawingMode = false
                    },
                )
            } else {
                SavedSignaturesListContent(
                    savedSignatures = savedSignatures,
                    signatureBitmapProvider = signatureBitmapProvider,
                    onSelectSignature = onSelectSignature,
                    onDeleteSignature = onDeleteSignature,
                    onStartDrawNew = { isDrawingMode = true },
                )
            }
        }
    }
}

@Composable
private fun SavedSignaturesListContent(
    savedSignatures: List<SavedSignature>,
    signatureBitmapProvider: suspend (assetKey: String) -> ImageBitmap?,
    onSelectSignature: (SavedSignature) -> Unit,
    onDeleteSignature: (Long) -> Unit,
    onStartDrawNew: () -> Unit,
) {
    if (savedSignatures.isEmpty()) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Draw,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp),
                )
                Text(
                    text = "No saved visual signatures yet",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Draw a visual signature stamp once and reuse it offline on any PDF.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 300.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(
                items = savedSignatures,
                key = { it.id },
            ) { signature ->
                SavedSignatureRow(
                    signature = signature,
                    signatureBitmapProvider = signatureBitmapProvider,
                    onClick = { onSelectSignature(signature) },
                    onDelete = { onDeleteSignature(signature.id) },
                )
            }
        }
    }

    Button(
        onClick = onStartDrawNew,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(bottom = 8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = "+ Draw Signature")
    }
}

@Composable
private fun SavedSignatureRow(
    signature: SavedSignature,
    signatureBitmapProvider: suspend (assetKey: String) -> ImageBitmap?,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    var bitmap by remember(signature.assetKey) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(signature.assetKey, signatureBitmapProvider) {
        bitmap = signatureBitmapProvider(signature.assetKey)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Crisp white paper preview swatch so dark ink stays readable in Dark Theme too.
            Box(
                modifier = Modifier
                    .size(width = 108.dp, height = 52.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(8.dp),
                    )
                    .padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = bitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = "Preview of visual signature stamp ${signature.label}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = signature.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Visual signature stamp · Tap to place",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete visual signature stamp ${signature.label}",
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SignatureDrawingPadContent(
    onCancel: () -> Unit,
    onSave: (label: String, pngBytes: ByteArray, aspectRatio: Float) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var label by remember { mutableStateOf("Visual signature stamp") }
    var selectedColorArgb by remember { mutableIntStateOf(AnnotationPalette.SignatureBlack) }
    var selectedWidth by remember { mutableStateOf(StrokeWidthPreset.MEDIUM) }
    var isEncoding by remember { mutableStateOf(false) }

    val committedStrokes = remember { mutableStateListOf<SignatureDrawStroke>() }
    val activeStrokePoints = remember { mutableStateListOf<Pair<Float, Float>>() }

    val latestColor by rememberUpdatedState(selectedColorArgb)
    val latestWidth by rememberUpdatedState(selectedWidth)

    OutlinedTextField(
        value = label,
        onValueChange = { label = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Label") },
        singleLine = true,
    )

    // Tactile white-paper drawing canvas
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(210.dp),
        shape = RoundedCornerShape(14.dp),
        color = Color.White,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics {
                        contentDescription = "Visual signature drawing area"
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val pointerId = down.id
                            activeStrokePoints.clear()
                            activeStrokePoints.add(down.position.x to down.position.y)
                            down.consume()

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                activeStrokePoints.add(change.position.x to change.position.y)
                                change.consume()
                            }

                            if (activeStrokePoints.isNotEmpty()) {
                                committedStrokes.add(
                                    SignatureDrawStroke(
                                        points = activeStrokePoints.toList(),
                                        argbColor = latestColor,
                                        strokeWidthPx = latestWidth.signaturePadWidthPx,
                                    ),
                                )
                                activeStrokePoints.clear()
                            }
                        }
                    },
            ) {
                // Subtle baseline guide (visual cue only — never encoded into the PNG)
                val guideY = size.height * 0.74f
                drawLine(
                    color = Color(0xFFD5D0C8),
                    start = Offset(24f, guideY),
                    end = Offset(size.width - 24f, guideY),
                    strokeWidth = 2f,
                )

                for (stroke in committedStrokes) {
                    drawPadStroke(stroke)
                }

                if (activeStrokePoints.isNotEmpty()) {
                    drawPadStroke(
                        SignatureDrawStroke(
                            points = activeStrokePoints.toList(),
                            argbColor = selectedColorArgb,
                            strokeWidthPx = selectedWidth.signaturePadWidthPx,
                        ),
                    )
                }
            }

            if (committedStrokes.isEmpty() && activeStrokePoints.isEmpty()) {
                Text(
                    text = "Sign above the line",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF8C877E),
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    }

    // Ink color (Black / Blue / Red) & stroke width presets
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AnnotationPalette.signatureColors.forEach { option ->
            val isSelected = option.argb == selectedColorArgb
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.RadioButton) { selectedColorArgb = option.argb }
                    .semantics {
                        selected = isSelected
                        contentDescription = option.label
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isSelected) 28.dp else 22.dp)
                        .clip(CircleShape)
                        .background(Color(option.argb))
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            },
                            shape = CircleShape,
                        ),
                )
            }
        }

        StrokeWidthPreset.entries.forEach { preset ->
            FilterChip(
                selected = preset == selectedWidth,
                onClick = { selectedWidth = preset },
                label = { Text(preset.label) },
            )
        }
    }

    // Undo / Clear / Cancel / Save controls
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(
                onClick = {
                    if (committedStrokes.isNotEmpty()) {
                        committedStrokes.removeAt(committedStrokes.lastIndex)
                    }
                },
                enabled = committedStrokes.isNotEmpty() && !isEncoding,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = "Undo signature stroke",
                )
            }
            TextButton(
                onClick = {
                    committedStrokes.clear()
                    activeStrokePoints.clear()
                },
                enabled = committedStrokes.isNotEmpty() && !isEncoding,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("Clear")
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onCancel,
                enabled = !isEncoding,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("Cancel")
            }
            Button(
                onClick = {
                    val snapshot = committedStrokes.toList()
                    if (snapshot.isEmpty() || isEncoding) return@Button
                    isEncoding = true
                    scope.launch {
                        val encoded = withContext(Dispatchers.Default) {
                            SignaturePngEncoder.encodeCroppedTransparentPng(snapshot)
                        }
                        isEncoding = false
                        if (encoded != null) {
                            onSave(label, encoded.pngBytes, encoded.aspectRatio)
                        }
                    }
                },
                enabled = committedStrokes.isNotEmpty() && !isEncoding,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(if (isEncoding) "Saving..." else "Save")
            }
        }
    }
}

private fun DrawScope.drawPadStroke(stroke: SignatureDrawStroke) {
    val pts = stroke.points
    if (pts.isEmpty()) return
    val color = Color(stroke.argbColor)

    when (pts.size) {
        1 -> {
            drawCircle(
                color = color,
                radius = stroke.strokeWidthPx / 2f,
                center = Offset(pts[0].first, pts[0].second),
            )
        }
        2 -> {
            drawLine(
                color = color,
                start = Offset(pts[0].first, pts[0].second),
                end = Offset(pts[1].first, pts[1].second),
                strokeWidth = stroke.strokeWidthPx,
                cap = StrokeCap.Round,
            )
        }
        else -> {
            val path = Path().apply {
                moveTo(pts[0].first, pts[0].second)
                for (i in 1 until pts.size - 1) {
                    val ctrl = pts[i]
                    val next = pts[i + 1]
                    val midX = (ctrl.first + next.first) / 2f
                    val midY = (ctrl.second + next.second) / 2f
                    quadraticTo(ctrl.first, ctrl.second, midX, midY)
                }
                lineTo(pts.last().first, pts.last().second)
            }
            drawPath(
                path = path,
                color = color,
                style = Stroke(
                    width = stroke.strokeWidthPx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}
