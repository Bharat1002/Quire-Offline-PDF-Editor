package com.quire.pdf.feature.tools.creation

import android.net.Uri
import androidx.lifecycle.ViewModel
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PageMargin
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPageSize
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.TextToPdfRequest
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.ProgressSink
import com.quire.pdf.core.testing.FakePdfMutationEngine
import com.quire.pdf.core.testing.FakeStagingAndPendingStore
import com.quire.pdf.core.testing.MainDispatcherRule
import com.quire.pdf.core.testing.TestQuireDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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
class TextToPdfViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var baseEngine: FakePdfMutationEngine
    private lateinit var engine: SpyTextMutationEngine
    private lateinit var stagingStore: FakeStagingAndPendingStore
    private lateinit var dispatchers: TestQuireDispatchers
    private lateinit var viewModel: TextToPdfViewModel

    @Before
    fun setUp() {
        baseEngine = FakePdfMutationEngine()
        engine = SpyTextMutationEngine(baseEngine)
        stagingStore = FakeStagingAndPendingStore(tempFolder.newFolder("staging"))
        dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher)
        viewModel = TextToPdfViewModel(
            mutationEngine = engine,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
        )
    }

    @Test
    fun blankInputGuard_blocksGenerationWithoutCallingEngine() = runTest(mainDispatcherRule.dispatcher) {
        viewModel.updateTitle("   ")
        viewModel.updateBodyText("\n   \t")

        assertThat(viewModel.uiState.value.canGenerate).isFalse()

        viewModel.generatePdf()
        advanceUntilIdle()

        assertThat(engine.capturedRequests).isEmpty()
        assertThat(viewModel.uiState.value.pendingOutput).isNull()
        assertThat(viewModel.uiState.value.error).isInstanceOf(PdfError.Unknown::class.java)
    }

    @Test
    fun formattingHelpers_applyHeadingsBoldItalicListsAndDivider() {
        // Bold wrapping selected word
        viewModel.updateBodyText("Hello world")
        val boldRes = viewModel.applyFormat(TextFormatAction.BOLD, 6, 11)
        assertThat(boldRes.text).isEqualTo("Hello **world**")
        assertThat(viewModel.uiState.value.bodyText).isEqualTo("Hello **world**")

        // Italic at collapsed cursor inserts markers and places cursor between them
        viewModel.updateBodyText("Note: ")
        val italicRes = viewModel.applyFormat(TextFormatAction.ITALIC, 6, 6)
        assertThat(italicRes.text).isEqualTo("Note: **")
        assertThat(italicRes.selectionStart).isEqualTo(7)
        assertThat(italicRes.selectionEnd).isEqualTo(7)

        // Heading 1 prefix and toggle off
        viewModel.updateBodyText("Summary")
        val h1 = viewModel.applyFormat(TextFormatAction.HEADING_1, 3, 3)
        assertThat(h1.text).isEqualTo("# Summary")
        val h1Off = viewModel.applyFormat(TextFormatAction.HEADING_1, 5, 5)
        assertThat(h1Off.text).isEqualTo("Summary")

        // Replacing Heading 1 with Heading 2 cleanly swaps prefix
        viewModel.applyFormat(TextFormatAction.HEADING_1, 0, 0)
        val h2 = viewModel.applyFormat(TextFormatAction.HEADING_2, 2, 2)
        assertThat(h2.text).isEqualTo("## Summary")

        // Bullet list
        val bullet = viewModel.applyFormat(TextFormatAction.BULLET_LIST, 3, 3)
        assertThat(bullet.text).isEqualTo("- Summary")

        // Numbered list infers next item number from previous line
        viewModel.updateBodyText("1. First item\nSecond item")
        val numbered = viewModel.applyFormat(TextFormatAction.NUMBERED_LIST, 14, 14)
        assertThat(numbered.text).isEqualTo("1. First item\n2. Second item")

        // Horizontal divider insertion
        viewModel.updateBodyText("Section one")
        val divider = viewModel.applyFormat(TextFormatAction.DIVIDER, 11, 11)
        assertThat(divider.text).isEqualTo("Section one\n---\n")
    }

    @Test
    fun pageLayoutOptions_enforceSupportedPageSizesAndMargins() {
        viewModel.setPageSize(PdfPageSize.LETTER)
        assertThat(viewModel.uiState.value.pageSize).isEqualTo(PdfPageSize.LETTER)

        // FIT_TO_IMAGE is not valid for text notes; falls back to A4
        viewModel.setPageSize(PdfPageSize.FIT_TO_IMAGE)
        assertThat(viewModel.uiState.value.pageSize).isEqualTo(PdfPageSize.A4)

        viewModel.setMargin(PageMargin.SMALL)
        assertThat(viewModel.uiState.value.margin).isEqualTo(PageMargin.SMALL)

        // NONE coerces to SMALL so text never clips against paper edges
        viewModel.setMargin(PageMargin.NONE)
        assertThat(viewModel.uiState.value.margin).isEqualTo(PageMargin.SMALL)

        viewModel.selectTab(TextEditorTab.PREVIEW)
        assertThat(viewModel.uiState.value.activeTab).isEqualTo(TextEditorTab.PREVIEW)
    }

    @Test
    fun generatePdf_dispatchesUnicodeIndicContentAndUpdatesProgress() =
        runTest(mainDispatcherRule.dispatcher) {
            val indicBody = "# નોંધ\n- **नमस्ते** world\n---\n1. Offline PDF"
            viewModel.updateTitle("Study Guide: 2026")
            viewModel.updateBodyText(indicBody)
            viewModel.setPageSize(PdfPageSize.LETTER)
            viewModel.setMargin(PageMargin.SMALL)

            val gate = CompletableDeferred<Unit>()
            engine.onCreateFromText = { request, onProgress ->
                onProgress(
                    PdfOperationProgress(
                        stage = PdfOperationStage.PROCESSING_PAGES,
                        completed = 2L,
                        total = 4L,
                    ),
                )
                gate.await()
                baseEngine.createFromText(request, onProgress)
            }

            viewModel.uiState.test {
                val initial = awaitItem()
                assertThat(initial.isGenerating).isFalse()

                viewModel.generatePdf()
                val preparing = awaitItem()
                assertThat(preparing.isGenerating).isTrue()
                assertThat(preparing.progress?.stage).isEqualTo(PdfOperationStage.PREPARING)

                runCurrent()
                val processing = awaitItem()
                assertThat(processing.progress?.stage).isEqualTo(PdfOperationStage.PROCESSING_PAGES)
                assertThat(processing.progress?.fraction).isWithin(0.01f).of(0.5f)

                gate.complete(Unit)
                advanceUntilIdle()

                val completed = awaitItem()
                assertThat(completed.isGenerating).isFalse()
                assertThat(completed.progress).isNull()
                assertThat(completed.pendingOutput).isNotNull()
                cancelAndIgnoreRemainingEvents()
            }

            val sentRequest = engine.capturedRequests.single()
            assertThat(sentRequest.title).isEqualTo("Study Guide: 2026")
            assertThat(sentRequest.bodyText).isEqualTo(indicBody)
            assertThat(sentRequest.pageSize).isEqualTo(PdfPageSize.LETTER)
            assertThat(sentRequest.margin).isEqualTo(PageMargin.SMALL)
            assertThat(sentRequest.suggestedFileName).isEqualTo("Study_Guide_2026.pdf")
        }

    @Test
    fun cancelOperation_midCreationCancelsEngineAndSetsCancelledError() =
        runTest(mainDispatcherRule.dispatcher) {
            viewModel.updateBodyText("Long document draft")
            val started = CompletableDeferred<Unit>()
            val neverFinishes = CompletableDeferred<Unit>()
            var sawCancellation = false

            engine.onCreateFromText = { _, onProgress ->
                onProgress(PdfOperationProgress(PdfOperationStage.WRITING_OUTPUT))
                started.complete(Unit)
                try {
                    neverFinishes.await()
                    error("Unreachable")
                } catch (ce: CancellationException) {
                    sawCancellation = true
                    throw ce
                }
            }

            viewModel.generatePdf()
            runCurrent()
            started.await()
            assertThat(viewModel.uiState.value.isGenerating).isTrue()

            viewModel.cancelOperation()
            advanceUntilIdle()

            assertThat(sawCancellation).isTrue()
            assertThat(viewModel.uiState.value.isGenerating).isFalse()
            assertThat(viewModel.uiState.value.progress).isNull()
            assertThat(viewModel.uiState.value.pendingOutput).isNull()
            assertThat(viewModel.uiState.value.error).isEqualTo(PdfError.Cancelled)
        }

    @Test
    fun exportPendingToUri_retainsPendingOutputOnSafFailureAndSucceedsOnRetry() =
        runTest(mainDispatcherRule.dispatcher) {
            viewModel.updateTitle("Draft")
            viewModel.updateBodyText("Body text")
            viewModel.generatePdf()
            advanceUntilIdle()

            val generated = requireNotNull(viewModel.uiState.value.pendingOutput)
            stagingStore.pending[generated.id] = generated
            stagingStore.exportResultOverride = QuireResult.Failure(PdfError.DestinationUnavailable)
            val destination = Uri.parse("content://com.android.externalstorage.documents/document/Draft.pdf")

            viewModel.exportPendingToUri(destination)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.exportError).isEqualTo(PdfError.DestinationUnavailable)
            assertThat(viewModel.uiState.value.pendingOutput).isEqualTo(generated)
            assertThat(viewModel.uiState.value.savedUriString).isNull()

            // Retry export
            stagingStore.exportResultOverride = null
            viewModel.exportPendingToUri(destination)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.exportError).isNull()
            assertThat(viewModel.uiState.value.savedUriString).isEqualTo(destination.toString())
            assertThat(viewModel.uiState.value.hasUnsavedPendingOutput).isFalse()
        }

    @Test
    fun discardPendingOutput_removesPendingFromStore() = runTest(mainDispatcherRule.dispatcher) {
        viewModel.updateBodyText("Temporary note")
        viewModel.generatePdf()
        advanceUntilIdle()

        val generated = requireNotNull(viewModel.uiState.value.pendingOutput)
        stagingStore.pending[generated.id] = generated

        viewModel.discardPendingOutput()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.pendingOutput).isNull()
        assertThat(stagingStore.pending).doesNotContainKey(generated.id)
    }

    @Test
    fun parseNotePreviewBlocks_parsesHeadingsListsEmphasisDividersAndUnicode() {
        val blocks = parseNotePreviewBlocks(
            title = "Quarterly Review",
            bodyText = "# Overview\n## Highlights\n- **Fast** and *offline*\n1. ગુજરાતી નોંધ\n---\nFinal ***summary***.",
        )

        assertThat(blocks).containsExactly(
            NotePreviewBlock.Title("Quarterly Review"),
            NotePreviewBlock.Heading1("Overview"),
            NotePreviewBlock.Heading2("Highlights"),
            NotePreviewBlock.BulletItem(
                listOf(
                    NotePreviewInlineRun("Fast", isBold = true),
                    NotePreviewInlineRun(" and "),
                    NotePreviewInlineRun("offline", isItalic = true),
                ),
            ),
            NotePreviewBlock.NumberedItem(
                numberLabel = "1.",
                runs = listOf(NotePreviewInlineRun("ગુજરાતી નોંધ")),
            ),
            NotePreviewBlock.Divider,
            NotePreviewBlock.Paragraph(
                listOf(
                    NotePreviewInlineRun("Final "),
                    NotePreviewInlineRun("summary", isBold = true, isItalic = true),
                    NotePreviewInlineRun("."),
                ),
            ),
        ).inOrder()
    }

    @Test
    fun factory_createsViewModelAndRejectsUnknownClass() {
        val factory = TextToPdfViewModelFactory(
            mutationEngine = engine,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
        )

        val vm = factory.create(TextToPdfViewModel::class.java)
        assertThat(vm.uiState.value.activeTab).isEqualTo(TextEditorTab.WRITE)

        val thrown = runCatching { factory.create(DummyViewModel::class.java) }.exceptionOrNull()
        assertThat(thrown).isInstanceOf(IllegalArgumentException::class.java)
    }

    private class DummyViewModel : ViewModel()

    private class SpyTextMutationEngine(
        private val delegate: FakePdfMutationEngine,
    ) : PdfMutationEngine by delegate {
        val capturedRequests = mutableListOf<TextToPdfRequest>()
        var onCreateFromText: (suspend (TextToPdfRequest, ProgressSink) -> QuireResult<PendingPdfOutput>)? = null

        override suspend fun createFromText(
            request: TextToPdfRequest,
            onProgress: ProgressSink,
        ): QuireResult<PendingPdfOutput> {
            capturedRequests += request
            return onCreateFromText?.invoke(request, onProgress)
                ?: delegate.createFromText(request, onProgress)
        }
    }
}
