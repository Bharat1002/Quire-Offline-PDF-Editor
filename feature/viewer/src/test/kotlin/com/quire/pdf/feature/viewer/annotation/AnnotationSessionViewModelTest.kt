package com.quire.pdf.feature.viewer.annotation

import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.ViewModel
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.NormalizedPoint
import com.quire.pdf.core.model.NormalizedRect
import com.quire.pdf.core.model.PdfAnnotationCommand
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfFormSupport
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.SavedSignature
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.ProgressSink
import com.quire.pdf.core.testing.FakePdfMutationEngine
import com.quire.pdf.core.testing.FakeSignatureRepository
import com.quire.pdf.core.testing.FakeStagingAndPendingStore
import com.quire.pdf.core.testing.MainDispatcherRule
import com.quire.pdf.core.testing.TestQuireDispatchers
import com.quire.pdf.feature.viewer.DefaultViewerCoordinateBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AnnotationSessionViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var mutationEngine: FakePdfMutationEngine
    private lateinit var stagingStore: FakeStagingAndPendingStore
    private lateinit var signatureRepository: FakeSignatureRepository
    private lateinit var dispatchers: TestQuireDispatchers

    @Before
    fun setUp() {
        mutationEngine = FakePdfMutationEngine()
        stagingStore = FakeStagingAndPendingStore(tempFolder.newFolder("staging"))
        signatureRepository = FakeSignatureRepository()
        dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher)
    }

    private fun createViewModel(
        engine: PdfMutationEngine = mutationEngine,
        maxUndoSteps: Int = AnnotationSessionViewModel.DEFAULT_MAX_UNDO_STEPS,
    ): AnnotationSessionViewModel = AnnotationSessionViewModel(
        mutationEngine = engine,
        stagingStore = stagingStore,
        signatureRepository = signatureRepository,
        dispatchers = dispatchers,
        maxUndoSteps = maxUndoSteps,
    )

    @Test
    fun addPenAndHighlighterStrokes_updatesCommandsAndDirtyFlags() = runTest {
        val vm = createViewModel()
        vm.bindDocument("content://quire/doc-1")
        vm.selectTool(AnnotationTool.PEN)
        vm.selectColor(AnnotationPalette.NavyBlue)
        vm.selectStrokeWidth(StrokeWidthPreset.THICK)

        vm.addInkStroke(
            pageIndex = 0,
            points = listOf(NormalizedPoint(0.1f, 0.1f), NormalizedPoint(0.4f, 0.3f)),
        )

        vm.selectTool(AnnotationTool.HIGHLIGHTER)
        vm.selectColor(AnnotationPalette.HighlighterMint)
        vm.addInkStroke(
            pageIndex = 0,
            points = listOf(NormalizedPoint(0.2f, 0.5f), NormalizedPoint(0.7f, 0.5f)),
        )

        val state = vm.uiState.value
        assertThat(state.commands).hasSize(2)
        assertThat(state.hasUnsavedChanges).isTrue()
        assertThat(state.canUndo).isTrue()
        assertThat(state.canRedo).isFalse()

        val pen = state.commands[0] as PdfAnnotationCommand.InkStroke
        assertThat(pen.isHighlighter).isFalse()
        assertThat(pen.argbColor).isEqualTo(AnnotationPalette.NavyBlue)
        assertThat(pen.strokeWidthFraction).isEqualTo(StrokeWidthPreset.THICK.penWidthFraction)

        val hl = state.commands[1] as PdfAnnotationCommand.InkStroke
        assertThat(hl.isHighlighter).isTrue()
        assertThat(hl.argbColor).isEqualTo(AnnotationPalette.HighlighterMint)
        assertThat(hl.strokeWidthFraction).isEqualTo(StrokeWidthPreset.THICK.highlighterWidthFraction)
    }

    @Test
    fun commitTextBox_addsClampedOverlayAndIgnoresBlankInput() = runTest {
        val vm = createViewModel()
        vm.bindDocument("content://quire/doc-1")
        vm.openTextBoxDraft(pageIndex = 1, anchorNormalized = NormalizedPoint(0.85f, 0.92f))
        assertThat(vm.uiState.value.pendingTextBoxDraft).isNotNull()

        vm.commitTextBox(
            text = "   ",
            pageIndex = 1,
            anchorNormalized = NormalizedPoint(0.85f, 0.92f),
        )
        assertThat(vm.uiState.value.commands).isEmpty()
        assertThat(vm.uiState.value.pendingTextBoxDraft).isNull()

        vm.commitTextBox(
            text = "Review item",
            pageIndex = 1,
            anchorNormalized = NormalizedPoint(0.85f, 0.92f),
            argbColor = AnnotationPalette.CrimsonRed,
            fontSizePt = TextSizePreset.LARGE.fontSizePt,
        )

        val state = vm.uiState.value
        assertThat(state.commands).hasSize(1)
        val textBox = state.commands.single() as PdfAnnotationCommand.TextBox
        assertThat(textBox.pageIndex).isEqualTo(1)
        assertThat(textBox.text).isEqualTo("Review item")
        assertThat(textBox.argbColor).isEqualTo(AnnotationPalette.CrimsonRed)
        assertThat(textBox.fontSizePt).isEqualTo(TextSizePreset.LARGE.fontSizePt)
        assertThat(textBox.boundsNormalized.left).isAtLeast(0f)
        assertThat(textBox.boundsNormalized.right).isAtMost(1f)
        assertThat(textBox.boundsNormalized.top).isAtLeast(0f)
        assertThat(textBox.boundsNormalized.bottom).isAtMost(1f)
    }

    @Test
    fun eraseAt_removesHitQuireAnnotationsOnlyAndLeavesMissesUntouched() = runTest {
        val vm = createViewModel()
        vm.bindDocument("content://quire/doc-1")
        vm.addInkStroke(
            pageIndex = 0,
            points = listOf(NormalizedPoint(0.1f, 0.2f), NormalizedPoint(0.5f, 0.2f)),
        )
        vm.commitTextBox(
            text = "Keep me",
            pageIndex = 0,
            anchorNormalized = NormalizedPoint(0.1f, 0.7f),
        )

        // Miss far away -> no change
        val missed = vm.eraseAt(pageIndex = 0, tapNormalized = NormalizedPoint(0.95f, 0.05f))
        assertThat(missed).isFalse()
        assertThat(vm.uiState.value.commands).hasSize(2)

        // Hit the stroke midpoint -> removes stroke, keeps text box
        val hitStroke = vm.eraseAt(pageIndex = 0, tapNormalized = NormalizedPoint(0.3f, 0.2f))
        assertThat(hitStroke).isTrue()
        assertThat(vm.uiState.value.commands).hasSize(1)
        assertThat(vm.uiState.value.commands.single()).isInstanceOf(PdfAnnotationCommand.TextBox::class.java)
    }

    @Test
    fun undoRedo_enforcesBoundedHistoryAndDirtyStateLifecycle() = runTest {
        val vm = createViewModel(maxUndoSteps = 3)
        vm.bindDocument("content://quire/doc-1")

        repeat(5) { idx ->
            vm.addInkStroke(
                pageIndex = 0,
                points = listOf(NormalizedPoint(0.1f + idx * 0.05f, 0.2f), NormalizedPoint(0.2f + idx * 0.05f, 0.3f)),
            )
        }
        assertThat(vm.uiState.value.commands).hasSize(5)

        // Bounded to 3 undo steps
        vm.undo()
        vm.undo()
        vm.undo()
        assertThat(vm.uiState.value.commands).hasSize(2)
        assertThat(vm.uiState.value.canUndo).isFalse()
        assertThat(vm.uiState.value.canRedo).isTrue()

        // Redo restores step-by-step
        vm.redo()
        assertThat(vm.uiState.value.commands).hasSize(3)

        // New edit clears redo stack
        vm.addInkStroke(0, listOf(NormalizedPoint(0.5f, 0.5f), NormalizedPoint(0.6f, 0.6f)))
        assertThat(vm.uiState.value.canRedo).isFalse()

        // Separate fresh VM: undo back to empty clears hasUnsavedChanges
        val vm2 = createViewModel()
        vm2.addInkStroke(0, listOf(NormalizedPoint(0.1f, 0.1f)))
        assertThat(vm2.uiState.value.hasUnsavedChanges).isTrue()
        vm2.undo()
        assertThat(vm2.uiState.value.commands).isEmpty()
        assertThat(vm2.uiState.value.hasUnsavedChanges).isFalse()
    }

    @Test
    fun signatures_observeSavePlaceConfirmAndDelete() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()
        assertThat(vm.uiState.value.savedSignatures).isEmpty()

        val validPngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        vm.saveNewSignature(
            label = "My Visual Signature",
            pngBytes = validPngHeader,
            aspectRatio = 2.5f,
        )
        advanceUntilIdle()

        assertThat(vm.uiState.value.savedSignatures).hasSize(1)
        val saved: SavedSignature = vm.uiState.value.savedSignatures.single()
        assertThat(saved.label).isEqualTo("My Visual Signature")

        // Place, move/rotate, and confirm into PdfAnnotationCommand.SignatureStamp
        vm.startSignaturePlacement(saved, pageIndex = 2)
        assertThat(vm.uiState.value.activeSignaturePlacement).isNotNull()
        val movedBounds = NormalizedRect(0.4f, 0.5f, 0.75f, 0.65f)
        vm.updateSignaturePlacement(boundsNormalized = movedBounds, rotationDegrees = 375f)
        assertThat(vm.uiState.value.activeSignaturePlacement!!.rotationDegrees).isWithin(0.01f).of(15f)

        vm.confirmSignaturePlacement()
        assertThat(vm.uiState.value.activeSignaturePlacement).isNull()
        assertThat(vm.uiState.value.commands).hasSize(1)
        val stamp = vm.uiState.value.commands.single() as PdfAnnotationCommand.SignatureStamp
        assertThat(stamp.signatureAssetKey).isEqualTo(saved.assetKey)
        assertThat(stamp.pageIndex).isEqualTo(2)
        assertThat(stamp.rotationDegrees).isWithin(0.01f).of(15f)

        // Start a second placement, then delete signature -> active placement auto-clears
        vm.startSignaturePlacement(saved, pageIndex = 2)
        assertThat(vm.uiState.value.activeSignaturePlacement).isNotNull()
        vm.deleteSavedSignature(saved.id)
        advanceUntilIdle()
        assertThat(vm.uiState.value.savedSignatures).isEmpty()
        assertThat(vm.uiState.value.activeSignaturePlacement).isNull()
    }

    @Test
    fun buildAndExport_retainsPendingOutputOnSafFailureAndClearsOnlyAfterSuccess() = runTest {
        val vm = createViewModel()
        val sourceUri = Uri.parse("content://quire/original.pdf")
        val failedDestUri = Uri.parse("content://quire/readonly-dest.pdf")
        val retryDestUri = Uri.parse("content://quire/writable-dest.pdf")

        vm.bindDocument(sourceUri.toString())
        vm.addInkStroke(0, listOf(NormalizedPoint(0.2f, 0.2f), NormalizedPoint(0.6f, 0.6f)))

        // Step 1: Build local validated pending copy
        vm.buildAnnotatedCopy(sourceUri)
        advanceUntilIdle()

        val readyState = vm.uiState.value
        assertThat(readyState.activeOperation).isNull()
        assertThat(readyState.exportState).isInstanceOf(AnnotationExportState.ReadyToExport::class.java)
        val pending = readyState.activePendingOutput!!
        assertThat(readyState.hasUnsavedChanges).isTrue()
        assertThat(readyState.commands).hasSize(1)

        // Step 2: SAF export fails -> pending output MUST be retained for retry!
        stagingStore.exportResultOverride = QuireResult.Failure(PdfError.DestinationWriteFailed)
        vm.exportPendingCopy(failedDestUri)
        advanceUntilIdle()

        val failedState = vm.uiState.value
        assertThat(failedState.exportState).isInstanceOf(AnnotationExportState.ExportFailed::class.java)
        assertThat(failedState.activePendingOutput).isEqualTo(pending)
        assertThat(failedState.hasUnsavedChanges).isTrue()
        assertThat(failedState.hasDirtySession).isTrue()
        assertThat(failedState.commands).hasSize(1)
        assertThat(failedState.error).isEqualTo(PdfError.DestinationWriteFailed)

        // Step 3: Retry export succeeds -> dirty state, commands, and pending output cleared!
        stagingStore.exportResultOverride = QuireResult.Success(8_192L)
        vm.exportPendingCopy(retryDestUri)
        advanceUntilIdle()

        val succeededState = vm.uiState.value
        assertThat(succeededState.exportState).isInstanceOf(AnnotationExportState.ExportSucceeded::class.java)
        val success = succeededState.exportState as AnnotationExportState.ExportSucceeded
        assertThat(success.bytesWritten).isEqualTo(8_192L)
        assertThat(succeededState.activePendingOutput).isNull()
        assertThat(succeededState.commands).isEmpty()
        assertThat(succeededState.hasUnsavedChanges).isFalse()
        assertThat(succeededState.hasDirtySession).isFalse()
        assertThat(succeededState.canUndo).isFalse()
        assertThat(succeededState.canRedo).isFalse()
        assertThat(succeededState.isEditing).isFalse()
    }

    @Test
    fun buildAnnotatedCopy_emitsProgressAndSupportsCancellation() = runTest {
        val gate = CompletableDeferred<Unit>()
        val suspendingEngine = object : PdfMutationEngine by FakePdfMutationEngine() {
            override suspend fun applyAnnotations(
                sourceUri: Uri,
                commands: List<PdfAnnotationCommand>,
                password: PdfPassword?,
                onProgress: ProgressSink,
            ): QuireResult<PendingPdfOutput> {
                onProgress(
                    PdfOperationProgress(
                        stage = PdfOperationStage.PROCESSING_PAGES,
                        completed = 1,
                        total = 2,
                        itemLabel = "Page 1",
                    ),
                )
                gate.await()
                return QuireResult.Success(
                    PendingPdfOutput(
                        id = "pending-1",
                        suggestedFileName = "Annotated.pdf",
                        byteSize = 2048L,
                        pageCount = 2,
                        createdEpochMs = 100L,
                        operationLabel = "Annotated PDF",
                    ),
                )
            }
        }

        val vm = createViewModel(engine = suspendingEngine)
        val sourceUri = Uri.parse("content://quire/source.pdf")
        vm.addInkStroke(0, listOf(NormalizedPoint(0.1f, 0.1f), NormalizedPoint(0.3f, 0.3f)))

        vm.uiState.test {
            val initial = awaitItem()
            assertThat(initial.activeOperation).isNull()

            vm.buildAnnotatedCopy(sourceUri)

            // Wait until progress state reflects PROCESSING_PAGES
            var latest = awaitItem()
            while (latest.activeOperation?.progress?.stage != PdfOperationStage.PROCESSING_PAGES) {
                latest = awaitItem()
            }
            assertThat(latest.activeOperation?.progress?.fraction).isWithin(0.01f).of(0.5f)

            // Cancel active operation
            vm.cancelActiveOperation()
            advanceUntilIdle()

            val afterCancel = expectMostRecentItem()
            assertThat(afterCancel.activeOperation).isNull()
            assertThat(afterCancel.error).isEqualTo(PdfError.Cancelled)
            assertThat(afterCancel.hasUnsavedChanges).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun requestExitAndDiscard_promptsWhenDirtyAndCleansUpPendingOutput() = runTest {
        val vm = createViewModel()
        val sourceUri = Uri.parse("content://quire/doc.pdf")
        vm.bindDocument(sourceUri.toString())

        // Clean session exits immediately without sheet
        var exitedImmediately = false
        vm.onRequestExit { exitedImmediately = true }
        assertThat(exitedImmediately).isTrue()
        assertThat(vm.uiState.value.showDiscardOrSaveSheet).isFalse()

        // Dirty session with pending output prompts confirmation sheet
        vm.addInkStroke(0, listOf(NormalizedPoint(0.1f, 0.1f)))
        vm.buildAnnotatedCopy(sourceUri)
        advanceUntilIdle()
        val pending = vm.uiState.value.activePendingOutput!!
        stagingStore.pending[pending.id] = pending

        exitedImmediately = false
        vm.onRequestExit { exitedImmediately = true }
        assertThat(exitedImmediately).isFalse()
        assertThat(vm.uiState.value.showDiscardOrSaveSheet).isTrue()

        // Explicit discard clears session and deletes pending output from staging store
        var discardedCalled = false
        vm.discardSessionAndPending { discardedCalled = true }
        advanceUntilIdle()

        assertThat(discardedCalled).isTrue()
        assertThat(stagingStore.pending).doesNotContainKey(pending.id)
        assertThat(vm.uiState.value.commands).isEmpty()
        assertThat(vm.uiState.value.hasUnsavedChanges).isFalse()
        assertThat(vm.uiState.value.activePendingOutput).isNull()
        assertThat(vm.uiState.value.showDiscardOrSaveSheet).isFalse()
    }

    @Test
    fun formCapabilityGating_surfacesHonestReadOnlyNoticeForXfaAndNeverOffersRedaction() = runTest {
        val vm = createViewModel()
        vm.bindDocument("content://quire/xfa-form.pdf", formSupport = PdfFormSupport.XFA_READ_ONLY)

        val xfaState = vm.uiState.value
        assertThat(xfaState.formSupport).isEqualTo(PdfFormSupport.XFA_READ_ONLY)
        assertThat(xfaState.shouldShowFormNotice).isTrue()
        assertThat(xfaState.formNotice?.isReadOnly).isTrue()
        assertThat(xfaState.formNotice?.title).contains("XFA")
        assertThat(xfaState.formNotice?.message).contains("read-only")

        vm.dismissFormNotice()
        assertThat(vm.uiState.value.shouldShowFormNotice).isFalse()

        // Switching to NONE clears notice
        vm.updateFormSupport(PdfFormSupport.NONE)
        assertThat(vm.uiState.value.formNotice).isNull()
        assertThat(vm.uiState.value.shouldShowFormNotice).isFalse()

        // ADR-011 invariant: no fake redaction tool exists
        assertThat(AnnotationTool.entries.map { it.name }).doesNotContain("REDACT")
        assertThat(AnnotationTool.entries.map { it.name }).doesNotContain("REDACTION")
    }

    @Test
    fun coordinateBridgeAndPlacementMath_roundTripAcrossZoomLevelsAndRotations() {
        val zoomSlotSizes = listOf(
            IntSize(595, 842),     // 1x portrait
            IntSize(1190, 1684),   // 2x zoom portrait
            IntSize(1785, 2526),   // 3x zoom portrait
            IntSize(842, 595),     // 90/270-degree rotated landscape slot
        )
        val testPoint = NormalizedPoint(0.37f, 0.64f)

        for (slotSize in zoomSlotSizes) {
            val screen = DefaultViewerCoordinateBridge.normalizedToScreen(testPoint, slotSize)
            val roundTripped = DefaultViewerCoordinateBridge.screenToNormalized(screen, slotSize)
            assertThat(roundTripped.x).isWithin(0.002f).of(testPoint.x)
            assertThat(roundTripped.y).isWithin(0.002f).of(testPoint.y)

            // Out-of-bounds screen offsets clamp strictly within [0f..1f]
            val clampedNeg = DefaultViewerCoordinateBridge.screenToNormalized(Offset(-50f, -20f), slotSize)
            assertThat(clampedNeg).isEqualTo(NormalizedPoint(0f, 0f))
            val clampedMax = DefaultViewerCoordinateBridge.screenToNormalized(
                Offset(slotSize.width + 100f, slotSize.height + 100f),
                slotSize,
            )
            assertThat(clampedMax).isEqualTo(NormalizedPoint(1f, 1f))
        }

        // Rotated signature stamp hit-testing across 0, 90, 180, 270 degrees
        val rect = NormalizedRect(0.30f, 0.40f, 0.70f, 0.60f)
        for (rotation in listOf(0f, 90f, 180f, 270f)) {
            val stamp = PdfAnnotationCommand.SignatureStamp(
                id = "sig-$rotation",
                pageIndex = 0,
                signatureAssetKey = "sig_test.png",
                boundsNormalized = rect,
                rotationDegrees = rotation,
            )
            // Center is invariant under all rotations
            val hitId = AnnotationHitTester.findHitCommandId(
                pageCommands = listOf(stamp),
                tapNormalized = NormalizedPoint(0.50f, 0.50f),
            )
            assertThat(hitId).isEqualTo("sig-$rotation")
        }
    }

    @Test
    fun manualViewModelFactory_createsAnnotationSessionViewModelWithoutHilt() {
        val factory = AnnotationSessionViewModel.factory(
            mutationEngine = mutationEngine,
            stagingStore = stagingStore,
            signatureRepository = signatureRepository,
            dispatchers = dispatchers,
        )
        val created = factory.create(AnnotationSessionViewModel::class.java)
        assertThat(created).isInstanceOf(AnnotationSessionViewModel::class.java)

        class UnknownVm : ViewModel()
        val error = runCatching { factory.create(UnknownVm::class.java) }.exceptionOrNull()
        assertThat(error).isInstanceOf(IllegalArgumentException::class.java)
    }
}
