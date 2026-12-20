package com.quire.pdf.feature.viewer.annotation

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.database.SignatureRepository
import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.NormalizedRect
import com.quire.pdf.core.model.PdfAnnotationCommand
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfFormSupport
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.SavedSignature
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Manages a document's non-destructive inline annotation session, saved visual signature stamps,
 * bounded undo/redo history, honest form-support notices, and durable Save a Copy export flow.
 *
 * Manual constructor injection only (ADR-009 — no Hilt).
 */
class AnnotationSessionViewModel(
    private val mutationEngine: PdfMutationEngine,
    private val stagingStore: StagingAndPendingStore,
    private val signatureRepository: SignatureRepository,
    private val dispatchers: QuireDispatchers,
    private val maxUndoSteps: Int = DEFAULT_MAX_UNDO_STEPS,
) : ViewModel() {

    private val boundedUndoLimit: Int = maxUndoSteps.coerceAtLeast(1)
    private val undoStack = ArrayDeque<List<PdfAnnotationCommand>>()
    private val redoStack = ArrayDeque<List<PdfAnnotationCommand>>()

    private val _uiState = MutableStateFlow(AnnotationUiState())
    val uiState: StateFlow<AnnotationUiState> = _uiState.asStateFlow()

    private var activeOperationJob: Job? = null

    init {
        viewModelScope.launch {
            signatureRepository.observeSignatures().collect { signatures ->
                _uiState.update { state ->
                    val activePlacement = state.activeSignaturePlacement
                    val stillExists = activePlacement == null ||
                        signatures.any { it.id == activePlacement.signature.id }
                    state.copy(
                        savedSignatures = signatures,
                        activeSignaturePlacement = if (stillExists) activePlacement else null,
                    )
                }
            }
        }
    }

    /**
     * Binds the session to [documentUri] and updates its [formSupport] disclosure.
     * Switching to a different document resets the in-memory command stack.
     */
    fun bindDocument(
        documentUri: String,
        formSupport: PdfFormSupport = PdfFormSupport.NONE,
    ) {
        val currentUri = _uiState.value.documentUri
        if (currentUri != documentUri) {
            activeOperationJob?.cancel()
            activeOperationJob = null
            undoStack.clear()
            redoStack.clear()
            _uiState.update { state ->
                state.copy(
                    documentUri = documentUri,
                    isEditing = false,
                    commands = emptyList(),
                    canUndo = false,
                    canRedo = false,
                    hasUnsavedChanges = false,
                    activeSignaturePlacement = null,
                    pendingTextBoxDraft = null,
                    isSignatureSheetOpen = false,
                    showDiscardOrSaveSheet = false,
                    formSupport = formSupport,
                    formNotice = formNoticeFor(formSupport),
                    isFormNoticeDismissed = false,
                    activeOperation = null,
                    exportState = AnnotationExportState.Idle,
                    error = null,
                )
            }
        } else {
            updateFormSupport(formSupport)
        }
    }

    /** Updates the honest read-only disclosure when the reader inspects document form metadata. */
    fun updateFormSupport(formSupport: PdfFormSupport) {
        _uiState.update { state ->
            val notice = formNoticeFor(formSupport)
            val resetDismiss = state.formSupport != formSupport
            state.copy(
                formSupport = formSupport,
                formNotice = notice,
                isFormNoticeDismissed = if (resetDismiss) false else state.isFormNoticeDismissed,
            )
        }
    }

    fun dismissFormNotice() {
        _uiState.update { it.copy(isFormNoticeDismissed = true) }
    }

    // -------------------------------------------------------------------------
    // Edit Mode & Tool Selection
    // -------------------------------------------------------------------------

    fun setEditing(editing: Boolean) {
        _uiState.update { state ->
            if (editing == state.isEditing) {
                state
            } else {
                state.copy(
                    isEditing = editing,
                    activeSignaturePlacement = if (editing) state.activeSignaturePlacement else null,
                    pendingTextBoxDraft = if (editing) state.pendingTextBoxDraft else null,
                    isSignatureSheetOpen = if (editing) state.isSignatureSheetOpen else false,
                )
            }
        }
    }

    fun toggleEditing() {
        setEditing(!_uiState.value.isEditing)
    }

    fun selectTool(tool: AnnotationTool) {
        _uiState.update { state ->
            state.copy(
                isEditing = true,
                activeTool = tool,
                pendingTextBoxDraft = if (tool == AnnotationTool.TEXT_BOX) state.pendingTextBoxDraft else null,
                activeSignaturePlacement = if (tool == AnnotationTool.SIGNATURE_STAMP) {
                    state.activeSignaturePlacement
                } else {
                    null
                },
                isSignatureSheetOpen = tool == AnnotationTool.SIGNATURE_STAMP && state.activeSignaturePlacement == null,
            )
        }
    }

    fun selectColor(argbColor: Int) {
        _uiState.update { state ->
            when (state.activeTool) {
                AnnotationTool.HIGHLIGHTER -> state.copy(selectedHighlighterColor = argbColor)
                AnnotationTool.TEXT_BOX -> state.copy(selectedTextColor = argbColor)
                else -> state.copy(selectedPenColor = argbColor)
            }
        }
    }

    fun selectStrokeWidth(preset: StrokeWidthPreset) {
        _uiState.update { it.copy(strokeWidthPreset = preset) }
    }

    fun selectTextSize(preset: TextSizePreset) {
        _uiState.update { it.copy(textSizePreset = preset) }
    }

    // -------------------------------------------------------------------------
    // Annotation Commands & Bounded Undo/Redo
    // -------------------------------------------------------------------------

    fun addInkStroke(pageIndex: Int, points: List<NormalizedPoint>) {
        if (pageIndex < 0 || points.isEmpty()) return
        val simplified = StrokePathSmoother.decimate(points)
        if (simplified.isEmpty()) return

        val state = _uiState.value
        val isHighlighter = state.activeTool == AnnotationTool.HIGHLIGHTER
        val command = PdfAnnotationCommand.InkStroke(
            id = UUID.randomUUID().toString(),
            pageIndex = pageIndex,
            points = simplified,
            argbColor = if (isHighlighter) state.selectedHighlighterColor else state.selectedPenColor,
            strokeWidthFraction = if (isHighlighter) {
                state.strokeWidthPreset.highlighterWidthFraction
            } else {
                state.strokeWidthPreset.penWidthFraction
            },
            isHighlighter = isHighlighter,
        )
        applyCommandSnapshot(state.commands + command)
    }

    fun addCommand(command: PdfAnnotationCommand) {
        if (command.pageIndex < 0) return
        applyCommandSnapshot(_uiState.value.commands + command)
    }

    fun openTextBoxDraft(pageIndex: Int, anchorNormalized: NormalizedPoint) {
        if (pageIndex < 0) return
        _uiState.update { state ->
            state.copy(
                pendingTextBoxDraft = PendingTextBoxDraft(
                    pageIndex = pageIndex,
                    anchorNormalized = anchorNormalized.clamped(),
                ),
            )
        }
    }

    fun dismissTextBoxDraft() {
        _uiState.update { it.copy(pendingTextBoxDraft = null) }
    }

    fun commitTextBox(
        text: String,
        pageIndex: Int,
        anchorNormalized: NormalizedPoint,
        argbColor: Int = _uiState.value.selectedTextColor,
        fontSizePt: Float = _uiState.value.textSizePreset.fontSizePt,
    ) {
        val trimmed = text.trim()
        if (pageIndex < 0 || trimmed.isEmpty()) {
            dismissTextBoxDraft()
            return
        }
        val bounds = AnnotationPlacementMath.defaultTextBoxBounds(
            anchorNormalized = anchorNormalized,
            text = trimmed,
            fontSizePt = fontSizePt,
        )
        val command = PdfAnnotationCommand.TextBox(
            id = UUID.randomUUID().toString(),
            pageIndex = pageIndex,
            boundsNormalized = bounds,
            text = trimmed,
            argbColor = argbColor,
            fontSizePt = fontSizePt,
        )
        _uiState.update { it.copy(pendingTextBoxDraft = null) }
        applyCommandSnapshot(_uiState.value.commands + command)
    }

    /**
     * Erases only Quire-created annotations on [pageIndex] whose normalized geometry
     * intersects [tapNormalized]. Never pretends to erase underlying original PDF content.
     */
    fun eraseAt(
        pageIndex: Int,
        tapNormalized: NormalizedPoint,
        hitRadiusNormalized: Float = 0.032f,
    ): Boolean {
        val pageCommands = _uiState.value.commands.filter { it.pageIndex == pageIndex }
        if (pageCommands.isEmpty()) return false
        val hitId = AnnotationHitTester.findHitCommandId(
            pageCommands = pageCommands,
            tapNormalized = tapNormalized,
            hitRadiusNormalized = hitRadiusNormalized,
        ) ?: return false
        return eraseCommandById(hitId)
    }

    fun eraseCommandById(commandId: String): Boolean {
        val current = _uiState.value.commands
        val updated = current.filterNot { it.id == commandId }
        if (updated.size == current.size) return false
        applyCommandSnapshot(updated)
        return true
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val current = _uiState.value.commands
        val previous = undoStack.removeLast()
        pushBounded(redoStack, current)
        invalidateStalePendingOutput()
        _uiState.update { state ->
            state.copy(
                commands = previous,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                hasUnsavedChanges = previous.isNotEmpty(),
                exportState = if (state.exportState is AnnotationExportState.ExportSucceeded) {
                    AnnotationExportState.Idle
                } else {
                    state.exportState
                },
            )
        }
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val current = _uiState.value.commands
        val next = redoStack.removeLast()
        pushBounded(undoStack, current)
        invalidateStalePendingOutput()
        _uiState.update { state ->
            state.copy(
                commands = next,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                hasUnsavedChanges = next.isNotEmpty(),
            )
        }
    }

    // -------------------------------------------------------------------------
    // Visual Signature Stamps (ADR-011)
    // -------------------------------------------------------------------------

    fun openSignatureSheet() {
        _uiState.update { it.copy(isSignatureSheetOpen = true) }
    }

    fun closeSignatureSheet() {
        _uiState.update { it.copy(isSignatureSheetOpen = false) }
    }

    fun saveNewSignature(
        label: String,
        pngBytes: ByteArray,
        aspectRatio: Float,
        autoPlaceOnPageIndex: Int? = null,
        pageAspectRatio: Float = 595f / 842f,
    ) {
        val safeCopy = pngBytes.copyOf()
        viewModelScope.launch {
            val result = withContext(dispatchers.io) {
                signatureRepository.saveSignature(
                    label = label.trim().ifEmpty { DEFAULT_SIGNATURE_LABEL },
                    pngBytes = safeCopy,
                    aspectRatio = aspectRatio,
                )
            }
            when (result) {
                is QuireResult.Success -> {
                    _uiState.update { it.copy(error = null) }
                    if (autoPlaceOnPageIndex != null && autoPlaceOnPageIndex >= 0) {
                        startSignaturePlacement(
                            signature = result.data,
                            pageIndex = autoPlaceOnPageIndex,
                            pageAspectRatio = pageAspectRatio,
                        )
                    }
                }
                is QuireResult.Failure -> {
                    _uiState.update { it.copy(error = result.error) }
                }
            }
        }
    }

    fun deleteSavedSignature(id: Long) {
        viewModelScope.launch {
            withContext(dispatchers.io) {
                signatureRepository.deleteSignature(id)
            }
            _uiState.update { state ->
                val placement = state.activeSignaturePlacement
                if (placement != null && placement.signature.id == id) {
                    state.copy(activeSignaturePlacement = null)
                } else {
                    state
                }
            }
        }
    }

    suspend fun loadSignatureBytes(assetKey: String): ByteArray? =
        withContext(dispatchers.io) {
            signatureRepository.loadSignatureBytes(assetKey)
        }

    fun startSignaturePlacement(
        signature: SavedSignature,
        pageIndex: Int,
        pageAspectRatio: Float = 595f / 842f,
    ) {
        if (pageIndex < 0) return
        val bounds = AnnotationPlacementMath.defaultSignatureBounds(
            signatureAspectRatio = signature.aspectRatio,
            pageAspectRatio = pageAspectRatio,
        )
        _uiState.update { state ->
            state.copy(
                isEditing = true,
                activeTool = AnnotationTool.SIGNATURE_STAMP,
                isSignatureSheetOpen = false,
                activeSignaturePlacement = PendingSignaturePlacement(
                    signature = signature,
                    pageIndex = pageIndex,
                    boundsNormalized = bounds,
                    rotationDegrees = 0f,
                ),
            )
        }
    }

    fun updateSignaturePlacement(
        boundsNormalized: NormalizedRect,
        rotationDegrees: Float,
    ) {
        _uiState.update { state ->
            val current = state.activeSignaturePlacement ?: return@update state
            state.copy(
                activeSignaturePlacement = current.copy(
                    boundsNormalized = boundsNormalized.clamped(),
                    rotationDegrees = AnnotationPlacementMath.normalizeAngleDegrees(rotationDegrees),
                ),
            )
        }
    }

    fun cancelSignaturePlacement() {
        _uiState.update { it.copy(activeSignaturePlacement = null) }
    }

    fun confirmSignaturePlacement() {
        val placement = _uiState.value.activeSignaturePlacement ?: return
        val command = PdfAnnotationCommand.SignatureStamp(
            id = UUID.randomUUID().toString(),
            pageIndex = placement.pageIndex,
            signatureAssetKey = placement.signature.assetKey,
            boundsNormalized = placement.boundsNormalized.clamped(),
            rotationDegrees = placement.rotationDegrees,
        )
        _uiState.update { it.copy(activeSignaturePlacement = null) }
        applyCommandSnapshot(_uiState.value.commands + command)
    }

    // -------------------------------------------------------------------------
    // Durable Save a Copy & SAF Export Transaction (ADR-004)
    // -------------------------------------------------------------------------

    /**
     * Renders all queued annotations into a validated local `PendingPdfOutput` without
     * modifying the original source PDF.
     */
    fun buildAnnotatedCopy(
        sourceUri: Uri,
        password: PdfPassword? = null,
    ) {
        if (activeOperationJob?.isActive == true) return
        val snapshot = _uiState.value.commands
        if (snapshot.isEmpty()) {
            _uiState.update {
                it.copy(error = PdfError.Unknown("Add at least one annotation before saving a copy."))
            }
            return
        }

        // Discard any previously superseded pending copy before building a fresh one.
        val priorPendingId = _uiState.value.activePendingOutput?.id

        _uiState.update { state ->
            state.copy(
                showDiscardOrSaveSheet = false,
                error = null,
                activeOperation = ActiveAnnotationOperation(
                    title = "Preparing annotated copy",
                    progress = PdfOperationProgress(PdfOperationStage.PREPARING),
                ),
            )
        }

        activeOperationJob = viewModelScope.launch {
            if (priorPendingId != null) {
                withContext(dispatchers.io) {
                    stagingStore.discardPending(priorPendingId)
                }
            }
            try {
                val result = mutationEngine.applyAnnotations(
                    sourceUri = sourceUri,
                    commands = snapshot,
                    password = password,
                ) { progress ->
                    _uiState.update { state ->
                        state.copy(
                            activeOperation = ActiveAnnotationOperation(
                                title = "Preparing annotated copy",
                                progress = progress,
                            ),
                        )
                    }
                }
                when (result) {
                    is QuireResult.Success -> {
                        val combinedWarnings = (result.data.warnings + result.warnings).distinct()
                        val pending = result.data.copy(warnings = combinedWarnings)
                        _uiState.update { state ->
                            state.copy(
                                activeOperation = null,
                                exportState = AnnotationExportState.ReadyToExport(pending),
                                error = null,
                            )
                        }
                    }
                    is QuireResult.Failure -> {
                        _uiState.update { state ->
                            state.copy(
                                activeOperation = null,
                                error = result.error,
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                _uiState.update { state ->
                    state.copy(
                        activeOperation = null,
                        error = PdfError.Cancelled,
                    )
                }
                throw ce
            }
        }
    }

    /**
     * Streams the active validated `PendingPdfOutput` to the user-selected SAF destination.
     *
     * **Zero Data Loss Guarantee (ADR-004):**
     * - On SAF failure or cancellation, retains the pending output and dirty flags so the
     *   user can immediately retry saving to another location.
     * - Clears dirty state, commands, and undo/redo history ONLY after confirmed export success.
     */
    fun exportPendingCopy(destinationUri: Uri) {
        if (activeOperationJob?.isActive == true) return
        val pending = _uiState.value.activePendingOutput ?: return

        _uiState.update { state ->
            state.copy(
                error = null,
                activeOperation = ActiveAnnotationOperation(
                    title = "Saving copy",
                    progress = PdfOperationProgress(PdfOperationStage.EXPORTING),
                ),
            )
        }

        activeOperationJob = viewModelScope.launch {
            try {
                val result = stagingStore.exportPendingToUri(
                    pendingId = pending.id,
                    destinationUri = destinationUri,
                ) { progress ->
                    _uiState.update { state ->
                        state.copy(
                            activeOperation = ActiveAnnotationOperation(
                                title = "Saving copy",
                                progress = progress,
                            ),
                        )
                    }
                }
                when (result) {
                    is QuireResult.Success -> {
                        undoStack.clear()
                        redoStack.clear()
                        _uiState.update { state ->
                            state.copy(
                                isEditing = false,
                                commands = emptyList(),
                                canUndo = false,
                                canRedo = false,
                                hasUnsavedChanges = false,
                                activeSignaturePlacement = null,
                                pendingTextBoxDraft = null,
                                showDiscardOrSaveSheet = false,
                                activeOperation = null,
                                exportState = AnnotationExportState.ExportSucceeded(
                                    suggestedFileName = pending.suggestedFileName,
                                    bytesWritten = result.data,
                                    warnings = (pending.warnings + result.warnings).distinct(),
                                ),
                                error = null,
                            )
                        }
                    }
                    is QuireResult.Failure -> {
                        // Retain pending output & dirty flags so user can retry SAF export.
                        _uiState.update { state ->
                            state.copy(
                                activeOperation = null,
                                exportState = AnnotationExportState.ExportFailed(
                                    pending = pending,
                                    error = result.error,
                                ),
                                error = result.error,
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                // Retain pending output on cancellation so user can retry or discard explicitly.
                _uiState.update { state ->
                    state.copy(
                        activeOperation = null,
                        exportState = AnnotationExportState.ExportFailed(
                            pending = pending,
                            error = PdfError.Cancelled,
                        ),
                        error = PdfError.Cancelled,
                    )
                }
                throw ce
            }
        }
    }

    /** Cancels any in-flight mutation or SAF export job promptly. */
    fun cancelActiveOperation() {
        val job = activeOperationJob
        activeOperationJob = null
        job?.cancel()
        _uiState.update { it.copy(activeOperation = null) }
    }

    // -------------------------------------------------------------------------
    // Predictive Back / Exit Protection & Explicit Discard
    // -------------------------------------------------------------------------

    /**
     * Checks dirty state before exiting the viewer or edit session.
     * Surfaces `ConfirmDiscardOrSaveSheet` if unsaved annotations or pending exports exist.
     */
    fun onRequestExit(onExitAllowed: () -> Unit) {
        if (_uiState.value.hasDirtySession) {
            _uiState.update { it.copy(showDiscardOrSaveSheet = true) }
        } else {
            _uiState.update { it.copy(isEditing = false) }
            onExitAllowed()
        }
    }

    fun dismissDiscardOrSaveSheet() {
        _uiState.update { it.copy(showDiscardOrSaveSheet = false) }
    }

    /** Explicitly discards all unsaved commands and deletes any local pending copy. */
    fun discardSessionAndPending(onDiscarded: () -> Unit = {}) {
        activeOperationJob?.cancel()
        activeOperationJob = null
        val pendingId = _uiState.value.activePendingOutput?.id

        undoStack.clear()
        redoStack.clear()
        _uiState.update { state ->
            state.copy(
                isEditing = false,
                commands = emptyList(),
                canUndo = false,
                canRedo = false,
                hasUnsavedChanges = false,
                activeSignaturePlacement = null,
                pendingTextBoxDraft = null,
                isSignatureSheetOpen = false,
                showDiscardOrSaveSheet = false,
                activeOperation = null,
                exportState = AnnotationExportState.Idle,
                error = null,
            )
        }

        if (pendingId != null) {
            viewModelScope.launch(dispatchers.io) {
                stagingStore.discardPending(pendingId)
            }
        }
        onDiscarded()
    }

    fun acknowledgeExportSuccess() {
        _uiState.update { state ->
            if (state.exportState is AnnotationExportState.ExportSucceeded) {
                state.copy(exportState = AnnotationExportState.Idle)
            } else {
                state
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    // -------------------------------------------------------------------------
    // Internal Helpers
    // -------------------------------------------------------------------------

    private fun applyCommandSnapshot(newCommands: List<PdfAnnotationCommand>) {
        val current = _uiState.value.commands
        pushBounded(undoStack, current)
        redoStack.clear()
        invalidateStalePendingOutput()
        _uiState.update { state ->
            state.copy(
                commands = newCommands,
                canUndo = undoStack.isNotEmpty(),
                canRedo = false,
                hasUnsavedChanges = newCommands.isNotEmpty(),
                error = null,
            )
        }
    }

    private fun pushBounded(
        stack: ArrayDeque<List<PdfAnnotationCommand>>,
        snapshot: List<PdfAnnotationCommand>,
    ) {
        while (stack.size >= boundedUndoLimit) {
            stack.removeFirst()
        }
        stack.addLast(snapshot)
    }

    private fun invalidateStalePendingOutput() {
        val stalePending = _uiState.value.activePendingOutput ?: return
        _uiState.update { it.copy(exportState = AnnotationExportState.Idle) }
        viewModelScope.launch(dispatchers.io) {
            stagingStore.discardPending(stalePending.id)
        }
    }

    override fun onCleared() {
        activeOperationJob?.cancel()
        super.onCleared()
    }

    companion object {
        const val DEFAULT_MAX_UNDO_STEPS: Int = 50
        const val DEFAULT_SIGNATURE_LABEL: String = "Visual signature stamp"

        const val XFA_READ_ONLY_TITLE: String = "XFA form (read-only)"
        const val XFA_READ_ONLY_MESSAGE: String =
            "This PDF uses an XFA form layout, which Quire displays as read-only. " +
                "You can still add markup or a visual signature stamp and save a copy."

        const val UNSUPPORTED_FORM_TITLE: String = "Form fields are read-only"
        const val UNSUPPORTED_FORM_MESSAGE: String =
            "Interactive form fields in this document cannot be edited directly. " +
                "You can still add visual annotations or a visual signature stamp and save a copy."

        internal fun formNoticeFor(formSupport: PdfFormSupport): FormSupportNotice? = when (formSupport) {
            PdfFormSupport.XFA_READ_ONLY -> FormSupportNotice(
                title = XFA_READ_ONLY_TITLE,
                message = XFA_READ_ONLY_MESSAGE,
                isReadOnly = true,
            )
            PdfFormSupport.UNSUPPORTED -> FormSupportNotice(
                title = UNSUPPORTED_FORM_TITLE,
                message = UNSUPPORTED_FORM_MESSAGE,
                isReadOnly = true,
            )
            PdfFormSupport.NONE,
            PdfFormSupport.ACROFORM_SUPPORTED,
            -> null
        }

        fun factory(
            mutationEngine: PdfMutationEngine,
            stagingStore: StagingAndPendingStore,
            signatureRepository: SignatureRepository,
            dispatchers: QuireDispatchers,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(AnnotationSessionViewModel::class.java)) {
                    return AnnotationSessionViewModel(
                        mutationEngine = mutationEngine,
                        stagingStore = stagingStore,
                        signatureRepository = signatureRepository,
                        dispatchers = dispatchers,
                    ) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
