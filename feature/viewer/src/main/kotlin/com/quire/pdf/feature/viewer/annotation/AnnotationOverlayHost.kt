package com.quire.pdf.feature.viewer.annotation

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateLeft
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.NormalizedRect
import com.quire.pdf.core.model.PdfAnnotationCommand
import com.quire.pdf.feature.viewer.DefaultViewerCoordinateBridge
import com.quire.pdf.feature.viewer.ViewerCoordinateBridge
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

private const val MAX_SIGNATURE_DECODE_EDGE_PX = 1024
private const val SIGNATURE_BITMAP_CACHE_ENTRIES = 16
private const val REFERENCE_PAGE_WIDTH_PT = 595f

/**
 * Creates a safe, bounded in-memory signature bitmap loader that decodes transparent PNGs
 * off-main with `inSampleSize` capping and never recycles bitmaps owned by Compose [ImageBitmap].
 */
@Composable
fun rememberSignatureBitmapLoader(
    loadBytes: suspend (assetKey: String) -> ByteArray?,
    dispatchers: QuireDispatchers,
): suspend (assetKey: String) -> ImageBitmap? {
    val latestLoadBytes by rememberUpdatedState(loadBytes)
    val cache = remember { LruCache<String, ImageBitmap>(SIGNATURE_BITMAP_CACHE_ENTRIES) }

    return remember(dispatchers) {
        val loader: suspend (String) -> ImageBitmap? = { assetKey ->
            cache.get(assetKey) ?: withContext(dispatchers.io) {
                val bytes = latestLoadBytes(assetKey) ?: return@withContext null
                decodeSignatureImageBitmap(bytes)?.also { decoded ->
                    cache.put(assetKey, decoded)
                }
            }
        }
        loader
    }
}

internal fun decodeSignatureImageBitmap(
    pngBytes: ByteArray,
    maxEdgePx: Int = MAX_SIGNATURE_DECODE_EDGE_PX,
): ImageBitmap? {
    if (pngBytes.size < 8) return null
    val isPng = pngBytes[0] == 0x89.toByte() &&
        pngBytes[1] == 0x50.toByte() &&
        pngBytes[2] == 0x4E.toByte() &&
        pngBytes[3] == 0x47.toByte()
    if (!isPng) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    var longest = max(bounds.outWidth, bounds.outHeight)
    while (longest / 2 >= maxEdgePx) {
        sampleSize *= 2
        longest /= 2
    }

    val decodeOptions = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
    }
    val bitmap = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size, decodeOptions)
        ?: return null
    return bitmap.asImageBitmap()
}

/**
 * Per-page annotation rendering & interaction overlay.
 *
 * - When [isEditing] is `false`: mounts zero pointer or accessibility interceptors so 100% of
 *   scroll, pinch-zoom, text-selection, and TalkBack events pass straight through to the reader.
 * - When [isEditing] is `true`: captures single-pointer pen/highlighter strokes, tap-to-place
 *   text boxes, eraser hit-testing on Quire annotations only, and interactive visual signature
 *   stamp drag/resize/rotate placement, while yielding two-finger gestures to parent pan/zoom.
 */
@Composable
fun AnnotationOverlayHost(
    pageIndex: Int,
    commands: List<PdfAnnotationCommand>,
    isEditing: Boolean,
    activeTool: AnnotationTool,
    activeColorArgb: Int,
    activeStrokeWidthFraction: Float,
    activeSignaturePlacement: PendingSignaturePlacement?,
    signatureBitmapProvider: suspend (assetKey: String) -> ImageBitmap?,
    onCommitStroke: (pageIndex: Int, points: List<NormalizedPoint>) -> Unit,
    onTapPlaceTextBox: (pageIndex: Int, anchorNormalized: NormalizedPoint) -> Unit,
    onEraseAt: (pageIndex: Int, tapNormalized: NormalizedPoint) -> Unit,
    onUpdateSignaturePlacement: (boundsNormalized: NormalizedRect, rotationDegrees: Float) -> Unit,
    onConfirmSignaturePlacement: () -> Unit,
    onCancelSignaturePlacement: () -> Unit,
    modifier: Modifier = Modifier,
    coordinateBridge: ViewerCoordinateBridge = DefaultViewerCoordinateBridge,
) {
    val pageCommands = remember(commands, pageIndex) {
        commands.filter { it.pageIndex == pageIndex }
    }
    val placementOnThisPage = activeSignaturePlacement?.takeIf { it.pageIndex == pageIndex }

    var pageSlotSizePx by remember { mutableStateOf(IntSize.Zero) }
    val liveStrokePoints = remember(pageIndex) { mutableStateListOf<NormalizedPoint>() }
    val loadedBitmaps = remember { mutableStateMapOf<String, ImageBitmap>() }
    val textMeasurer = rememberTextMeasurer()
    val touchSlop = LocalViewConfiguration.current.touchSlop

    val requiredAssetKeys = remember(pageCommands, placementOnThisPage) {
        buildSet {
            pageCommands.forEach { cmd ->
                if (cmd is PdfAnnotationCommand.SignatureStamp) add(cmd.signatureAssetKey)
            }
            placementOnThisPage?.let { add(it.signature.assetKey) }
        }
    }

    LaunchedEffect(requiredAssetKeys, signatureBitmapProvider) {
        for (assetKey in requiredAssetKeys) {
            if (!loadedBitmaps.containsKey(assetKey)) {
                val bmp = signatureBitmapProvider(assetKey)
                if (bmp != null) {
                    loadedBitmaps[assetKey] = bmp
                }
            }
        }
    }

    val latestCommitStroke by rememberUpdatedState(onCommitStroke)
    val latestTapTextBox by rememberUpdatedState(onTapPlaceTextBox)
    val latestEraseAt by rememberUpdatedState(onEraseAt)
    val latestBridge by rememberUpdatedState(coordinateBridge)

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { pageSlotSizePx = it },
    ) {
        // Static + live-stroke vector/text/stamp rendering surface (never intercepts input).
        Canvas(modifier = Modifier.fillMaxSize()) {
            val canvasSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
            if (canvasSize.width <= 0 || canvasSize.height <= 0) return@Canvas

            clipRect(0f, 0f, size.width, size.height) {
                for (command in pageCommands) {
                    when (command) {
                        is PdfAnnotationCommand.InkStroke -> drawInkStroke(
                            stroke = command,
                            canvasSize = canvasSize,
                            bridge = latestBridge,
                        )
                        is PdfAnnotationCommand.TextBox -> drawTextBox(
                            textBox = command,
                            canvasSize = canvasSize,
                            bridge = latestBridge,
                            textMeasurer = textMeasurer,
                            showEditBounds = isEditing,
                        )
                        is PdfAnnotationCommand.SignatureStamp -> drawSignatureStamp(
                            stamp = command,
                            bitmap = loadedBitmaps[command.signatureAssetKey],
                            canvasSize = canvasSize,
                            bridge = latestBridge,
                        )
                    }
                }

                if (isEditing && liveStrokePoints.isNotEmpty()) {
                    val previewCommand = PdfAnnotationCommand.InkStroke(
                        id = "live",
                        pageIndex = pageIndex,
                        points = liveStrokePoints.toList(),
                        argbColor = activeColorArgb,
                        strokeWidthFraction = activeStrokeWidthFraction,
                        isHighlighter = activeTool == AnnotationTool.HIGHLIGHTER,
                    )
                    drawInkStroke(
                        stroke = previewCommand,
                        canvasSize = canvasSize,
                        bridge = latestBridge,
                    )
                }
            }
        }

        // Interaction layer: mounted ONLY when Edit Mode is ON.
        if (isEditing && placementOnThisPage == null && activeTool != AnnotationTool.SIGNATURE_STAMP) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(activeTool, pageIndex, pageSlotSizePx, touchSlop) {
                        if (pageSlotSizePx.width <= 0 || pageSlotSizePx.height <= 0) return@pointerInput

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val pointerId = down.id
                            val startPos = down.position

                            when (activeTool) {
                                AnnotationTool.PEN,
                                AnnotationTool.HIGHLIGHTER,
                                -> {
                                    liveStrokePoints.clear()
                                    liveStrokePoints.add(
                                        latestBridge.screenToNormalized(startPos, pageSlotSizePx),
                                    )
                                    down.consume()

                                    var multiTouchCancelled = false
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        if (event.changes.count { it.pressed } > 1) {
                                            // Yield immediately so two-finger pinch/zoom passes through.
                                            liveStrokePoints.clear()
                                            multiTouchCancelled = true
                                            break
                                        }
                                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            break
                                        }
                                        liveStrokePoints.add(
                                            latestBridge.screenToNormalized(change.position, pageSlotSizePx),
                                        )
                                        change.consume()
                                    }

                                    if (!multiTouchCancelled && liveStrokePoints.isNotEmpty()) {
                                        val committed = liveStrokePoints.toList()
                                        liveStrokePoints.clear()
                                        latestCommitStroke(pageIndex, committed)
                                    } else {
                                        liveStrokePoints.clear()
                                    }
                                }

                                AnnotationTool.TEXT_BOX -> {
                                    var movedTooFar = false
                                    var multiTouch = false
                                    var finalPos = startPos
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        if (event.changes.count { it.pressed } > 1) {
                                            multiTouch = true
                                            break
                                        }
                                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                        finalPos = change.position
                                        if (hypot(finalPos.x - startPos.x, finalPos.y - startPos.y) > touchSlop) {
                                            movedTooFar = true
                                        }
                                        if (!change.pressed) {
                                            if (!movedTooFar && !multiTouch) {
                                                change.consume()
                                                latestTapTextBox(
                                                    pageIndex,
                                                    latestBridge.screenToNormalized(finalPos, pageSlotSizePx),
                                                )
                                            }
                                            break
                                        }
                                    }
                                }

                                AnnotationTool.ERASER -> {
                                    down.consume()
                                    latestEraseAt(
                                        pageIndex,
                                        latestBridge.screenToNormalized(startPos, pageSlotSizePx),
                                    )
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        if (event.changes.count { it.pressed } > 1) {
                                            break
                                        }
                                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            break
                                        }
                                        latestEraseAt(
                                            pageIndex,
                                            latestBridge.screenToNormalized(change.position, pageSlotSizePx),
                                        )
                                        change.consume()
                                    }
                                }

                                AnnotationTool.SIGNATURE_STAMP -> Unit
                            }
                        }
                    },
            )
        }

        // Interactive visual signature stamp placement box (only when active on this page).
        if (isEditing && placementOnThisPage != null && pageSlotSizePx.width > 0 && pageSlotSizePx.height > 0) {
            InteractiveSignaturePlacementOverlay(
                placement = placementOnThisPage,
                bitmap = loadedBitmaps[placementOnThisPage.signature.assetKey],
                pageSlotSizePx = pageSlotSizePx,
                coordinateBridge = latestBridge,
                onUpdatePlacement = onUpdateSignaturePlacement,
                onConfirm = onConfirmSignaturePlacement,
                onCancel = onCancelSignaturePlacement,
            )
        }
    }
}

@Composable
private fun InteractiveSignaturePlacementOverlay(
    placement: PendingSignaturePlacement,
    bitmap: ImageBitmap?,
    pageSlotSizePx: IntSize,
    coordinateBridge: ViewerCoordinateBridge,
    onUpdatePlacement: (NormalizedRect, Float) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val density = LocalDensity.current
    val (topLeft, bottomRight) = coordinateBridge.normalizedRectToScreen(
        rect = placement.boundsNormalized,
        pageSlotSizePx = pageSlotSizePx,
    )
    val boxWidthPx = (bottomRight.x - topLeft.x).coerceAtLeast(48f)
    val boxHeightPx = (bottomRight.y - topLeft.y).coerceAtLeast(32f)
    val pageAspectRatio = pageSlotSizePx.width.toFloat() / pageSlotSizePx.height.toFloat()

    val latestPlacement by rememberUpdatedState(placement)
    val latestUpdate by rememberUpdatedState(onUpdatePlacement)

    val boxWidthDp = with(density) { boxWidthPx.toDp() }
    val boxHeightDp = with(density) { boxHeightPx.toDp() }
    val handleSizePx = with(density) { 48.dp.toPx() }
    val handleHitRadiusPx = with(density) { 36.dp.toPx() }
    val primaryColor = MaterialTheme.colorScheme.primary

    Box(modifier = Modifier.fillMaxSize()) {
        // Stationary full-page gesture surface prevents offset-induced drag oscillation.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(pageSlotSizePx, pageAspectRatio, handleHitRadiusPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val pointerId = down.id
                        val cur = latestPlacement
                        val (curTopLeft, curBottomRight) = coordinateBridge.normalizedRectToScreen(
                            rect = cur.boundsNormalized,
                            pageSlotSizePx = pageSlotSizePx,
                        )
                        val distToHandle = hypot(
                            down.position.x - curBottomRight.x,
                            down.position.y - curBottomRight.y,
                        )
                        val isResize = distToHandle <= handleHitRadiusPx
                        val isMove = !isResize &&
                            down.position.x in curTopLeft.x..curBottomRight.x &&
                            down.position.y in curTopLeft.y..curBottomRight.y

                        if (!isResize && !isMove) return@awaitEachGesture
                        down.consume()

                        var prevPos = down.position
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } > 1) break
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val delta = change.position - prevPos
                            prevPos = change.position
                            if (delta != Offset.Zero) {
                                val dxNorm = delta.x / pageSlotSizePx.width.toFloat()
                                val dyNorm = delta.y / pageSlotSizePx.height.toFloat()
                                val active = latestPlacement
                                val nextBounds = if (isResize) {
                                    AnnotationPlacementMath.resizeFromBottomRight(
                                        bounds = active.boundsNormalized,
                                        dx = dxNorm,
                                        dy = dyNorm,
                                        signatureAspectRatio = active.signature.aspectRatio,
                                        pageAspectRatio = pageAspectRatio,
                                    )
                                } else {
                                    AnnotationPlacementMath.translateClamped(
                                        bounds = active.boundsNormalized,
                                        dx = dxNorm,
                                        dy = dyNorm,
                                    )
                                }
                                latestUpdate(nextBounds, active.rotationDegrees)
                            }
                            change.consume()
                        }
                    }
                },
        )

        // Visual signature stamp frame (rendered purely from state; gestures handled above)
        Box(
            modifier = Modifier
                .offset { IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()) }
                .size(width = boxWidthDp, height = boxHeightDp)
                .graphicsLayer { rotationZ = placement.rotationDegrees }
                .border(
                    border = BorderStroke(2.dp, primaryColor),
                    shape = RoundedCornerShape(6.dp),
                )
                .background(
                    color = primaryColor.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(6.dp),
                )
                .semantics {
                    contentDescription = "Visual signature stamp placement box. Drag to move."
                },
        ) {
            if (bitmap != null) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawImage(
                        image = bitmap,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    )
                }
            }
        }

        // Bottom-right corner resize handle visual affordance (48dp target hit-tested above)
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = (bottomRight.x - handleSizePx / 2f).roundToInt(),
                        y = (bottomRight.y - handleSizePx / 2f).roundToInt(),
                    )
                }
                .size(48.dp)
                .semantics {
                    contentDescription = "Resize visual signature stamp"
                },
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.size(28.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shadowElevation = 2.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.OpenInFull,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        // Compact floating Confirm / Cancel / Rotate controls docked safely inside page bounds
        val controlsHeightPx = with(density) { 64.dp.toPx() }
        val preferredControlsY = if (bottomRight.y + controlsHeightPx + 16f <= pageSlotSizePx.height) {
            bottomRight.y + 12f
        } else {
            (topLeft.y - controlsHeightPx - 12f).coerceAtLeast(8f)
        }

        Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset { IntOffset(0, preferredControlsY.roundToInt()) }
                .padding(horizontal = 8.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
            shadowElevation = 4.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(
                    onClick = {
                        onUpdatePlacement(
                            placement.boundsNormalized,
                            placement.rotationDegrees - 15f,
                        )
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.RotateLeft,
                        contentDescription = "Rotate visual signature stamp counter-clockwise",
                    )
                }
                IconButton(
                    onClick = {
                        onUpdatePlacement(
                            placement.boundsNormalized,
                            placement.rotationDegrees + 15f,
                        )
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.RotateRight,
                        contentDescription = "Rotate visual signature stamp clockwise",
                    )
                }
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel visual signature stamp placement",
                    )
                }
                Button(
                    onClick = onConfirm,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Place",
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * Dialog shown when the user taps a page with the Text Box tool active.
 * Adds a new overlay text annotation only (ADR-011 — does not alter existing PDF text).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnnotationTextBoxDialog(
    draft: PendingTextBoxDraft,
    selectedColorArgb: Int,
    selectedTextSize: TextSizePreset,
    onSelectColor: (Int) -> Unit,
    onSelectTextSize: (TextSizePreset) -> Unit,
    onConfirm: (text: String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember(draft) { mutableStateOf(draft.initialText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = { Text(text = "Add text note") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Note text") },
                    placeholder = { Text("Type text to overlay on this page") },
                    minLines = 2,
                    maxLines = 5,
                )

                Text(
                    text = "Text size",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextSizePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = preset == selectedTextSize,
                            onClick = { onSelectTextSize(preset) },
                            label = { Text(preset.label) },
                        )
                    }
                }

                Text(
                    text = "Ink color",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnnotationPalette.penColors.forEach { option ->
                        val selected = option.argb == selectedColorArgb
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable { onSelectColor(option.argb) }
                                .semantics {
                                    contentDescription = if (selected) {
                                        "${option.label}, selected"
                                    } else {
                                        option.label
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (selected) 30.dp else 24.dp)
                                    .clip(CircleShape)
                                    .background(Color(option.argb))
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant
                                        },
                                        shape = CircleShape,
                                    ),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text) },
                enabled = text.trim().isNotEmpty(),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("Cancel")
            }
        },
    )
}

// -------------------------------------------------------------------------
// Canvas Drawing Primitives (Matching HybridPdfMutationEngine Geometry)
// -------------------------------------------------------------------------

private fun DrawScope.drawInkStroke(
    stroke: PdfAnnotationCommand.InkStroke,
    canvasSize: IntSize,
    bridge: ViewerCoordinateBridge,
) {
    if (stroke.points.isEmpty()) return
    val screenPoints = stroke.points.map { bridge.normalizedToScreen(it, canvasSize) }
    val strokeWidthPx = (stroke.strokeWidthFraction * canvasSize.width).coerceAtLeast(2f)

    val rawColor = Color(stroke.argbColor)
    val drawColor = if (stroke.isHighlighter) {
        val effAlpha = if (rawColor.alpha >= 0.99f) 0.35f else rawColor.alpha.coerceIn(0.12f, 0.55f)
        rawColor.copy(alpha = effAlpha)
    } else {
        rawColor
    }

    when (screenPoints.size) {
        1 -> {
            drawCircle(
                color = drawColor,
                radius = strokeWidthPx / 2f,
                center = screenPoints[0],
            )
        }
        2 -> {
            drawLine(
                color = drawColor,
                start = screenPoints[0],
                end = screenPoints[1],
                strokeWidth = strokeWidthPx,
                cap = StrokeCap.Round,
            )
        }
        else -> {
            val path = Path().apply {
                moveTo(screenPoints[0].x, screenPoints[0].y)
                for (i in 1 until screenPoints.size - 1) {
                    val ctrl = screenPoints[i]
                    val next = screenPoints[i + 1]
                    val midX = (ctrl.x + next.x) / 2f
                    val midY = (ctrl.y + next.y) / 2f
                    quadraticTo(ctrl.x, ctrl.y, midX, midY)
                }
                lineTo(screenPoints.last().x, screenPoints.last().y)
            }
            drawPath(
                path = path,
                color = drawColor,
                style = Stroke(
                    width = strokeWidthPx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

private fun DrawScope.drawTextBox(
    textBox: PdfAnnotationCommand.TextBox,
    canvasSize: IntSize,
    bridge: ViewerCoordinateBridge,
    textMeasurer: TextMeasurer,
    showEditBounds: Boolean,
) {
    if (textBox.text.isBlank()) return
    val (topLeft, bottomRight) = bridge.normalizedRectToScreen(textBox.boundsNormalized, canvasSize)
    val boxWidthPx = (bottomRight.x - topLeft.x).coerceAtLeast(24f)
    val boxHeightPx = (bottomRight.y - topLeft.y).coerceAtLeast(16f)

    val fontSizePx = (textBox.fontSizePt.coerceIn(6f, 144f) * (canvasSize.width / REFERENCE_PAGE_WIDTH_PT))
        .coerceIn(8f, 160f)

    val layoutResult = textMeasurer.measure(
        text = textBox.text,
        style = TextStyle(
            color = Color(textBox.argbColor),
            fontSize = fontSizePx.toSp(),
            lineHeight = (fontSizePx * 1.25f).toSp(),
            fontFamily = FontFamily.SansSerif,
        ),
        constraints = Constraints(
            maxWidth = boxWidthPx.roundToInt().coerceAtLeast(16),
        ),
    )

    if (showEditBounds) {
        drawRect(
            color = Color(0x664A5568),
            topLeft = Offset(topLeft.x - 2f, topLeft.y - 2f),
            size = Size(
                width = max(boxWidthPx, layoutResult.size.width.toFloat()) + 4f,
                height = max(boxHeightPx, layoutResult.size.height.toFloat()) + 4f,
            ),
            style = Stroke(
                width = 1.5f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
            ),
        )
    }

    drawText(
        textLayoutResult = layoutResult,
        topLeft = topLeft,
    )
}

private fun DrawScope.drawSignatureStamp(
    stamp: PdfAnnotationCommand.SignatureStamp,
    bitmap: ImageBitmap?,
    canvasSize: IntSize,
    bridge: ViewerCoordinateBridge,
) {
    val (topLeft, bottomRight) = bridge.normalizedRectToScreen(stamp.boundsNormalized, canvasSize)
    val w = (bottomRight.x - topLeft.x).roundToInt()
    val h = (bottomRight.y - topLeft.y).roundToInt()
    if (w <= 1 || h <= 1) return

    val center = Offset(
        x = (topLeft.x + bottomRight.x) / 2f,
        y = (topLeft.y + bottomRight.y) / 2f,
    )

    rotate(degrees = stamp.rotationDegrees, pivot = center) {
        if (bitmap != null) {
            drawImage(
                image = bitmap,
                dstOffset = IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()),
                dstSize = IntSize(w, h),
            )
        } else {
            // Subtle placeholder while local PNG decodes off-main
            drawRect(
                color = Color(0x334A5568),
                topLeft = topLeft,
                size = Size(w.toFloat(), h.toFloat()),
                style = Stroke(width = 1.5f),
            )
        }
    }
}
