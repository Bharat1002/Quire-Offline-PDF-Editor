package com.quire.pdf.feature.tools.pages

import android.net.Uri
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.pdfengine.mutation.PdfMutationEngineFactory
import com.quire.pdf.core.testing.FakeSafUriHelper
import com.quire.pdf.core.testing.MainDispatcherRule
import com.quire.pdf.core.testing.TestQuireDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SplitPdfViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val sourceUriString = "content://com.quire.test/docs/Report.pdf"
    private val treeUri = Uri.parse("content://com.quire.test/tree/ExportFolder")

    private lateinit var sourceResolver: FakePdfSourceResolver
    private lateinit var readEngine: ConfigurablePdfReadEngine
    private lateinit var baseStagingStore: com.quire.pdf.core.testing.FakeStagingAndPendingStore
    private lateinit var stagingStore: PerItemStagingStore
    private lateinit var mutationEngine: RecordingPdfMutationEngine
    private lateinit var safUriHelper: FakeSafUriHelper
    private lateinit var dispatchers: TestQuireDispatchers
    private val pageRangeParser = PdfMutationEngineFactory.createPageRangeParser()

    private var failingTreeFileNames = mutableSetOf<String>()
    private val treeDocumentCreator = SafTreeDocumentCreator { _, fileName ->
        if (fileName in failingTreeFileNames) {
            null
        } else {
            Uri.parse("content://com.quire.test/tree/ExportFolder/$fileName")
        }
    }

    @Before
    fun setUp() {
        dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher)
        failingTreeFileNames.clear()
        sourceResolver = FakePdfSourceResolver().apply {
            displayNames[sourceUriString] = "Report.pdf"
            byteSizes[sourceUriString] = 52_000L
        }
        readEngine = ConfigurablePdfReadEngine(defaultPageCount = 10)
        baseStagingStore = createTempStagingStore()
        stagingStore = PerItemStagingStore(baseStagingStore)
        mutationEngine = RecordingPdfMutationEngine(baseStagingStore)
        safUriHelper = FakeSafUriHelper().apply {
            displayNames[sourceUriString] = "Report.pdf"
            fileSizes[sourceUriString] = 52_000L
        }
    }

    private fun createViewModel(
        initialUriString: String? = sourceUriString,
    ): SplitPdfViewModel = SplitPdfViewModel(
        initialUriString = initialUriString,
        sourceResolver = sourceResolver,
        readEngine = readEngine,
        mutationEngine = mutationEngine,
        pageRangeParser = pageRangeParser,
        stagingStore = stagingStore,
        safUriHelper = safUriHelper,
        treeDocumentCreator = treeDocumentCreator,
        dispatchers = dispatchers,
    )

    @Test
    fun customRangeValidation_handlesValidInvertedOutOfBoundsAndDuplicates() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.uiState.test {
                val loaded = awaitItem()
                assertThat(loaded.totalPages).isEqualTo(10)
                assertThat(loaded.canSplit).isFalse()

                // Valid expression
                viewModel.updateCustomRangeExpression("1-3, 5, 8-10")
                val valid = awaitItem()
                assertThat(valid.rangeValidationError).isNull()
                assertThat(valid.canSplit).isTrue()
                assertThat(valid.previewParts).hasSize(3)
                assertThat(valid.previewParts.map { it.rangeSummary })
                    .containsExactly("pp. 1–3", "p. 5", "pp. 8–10")
                    .inOrder()
                assertThat(valid.previewParts.map { it.outputFileName })
                    .containsExactly("Report_part1.pdf", "Report_part2.pdf", "Report_part3.pdf")
                    .inOrder()

                // Inverted range
                viewModel.updateCustomRangeExpression("5-2")
                val inverted = awaitItem()
                assertThat(inverted.rangeValidationError).isNotNull()
                assertThat(inverted.previewParts).isEmpty()
                assertThat(inverted.canSplit).isFalse()

                // Out-of-bounds page (12 > 10)
                viewModel.updateCustomRangeExpression("1-12")
                val outOfBounds = awaitItem()
                assertThat(outOfBounds.rangeValidationError).isNotNull()
                assertThat(outOfBounds.previewParts).isEmpty()
                assertThat(outOfBounds.canSplit).isFalse()

                // Duplicate page (2 appears twice)
                viewModel.updateCustomRangeExpression("1-3, 2")
                val duplicate = awaitItem()
                assertThat(duplicate.rangeValidationError).isNotNull()
                assertThat(duplicate.previewParts).isEmpty()
                assertThat(duplicate.canSplit).isFalse()

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun splitEveryN_calculatesChunksAndClampsBounds() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.selectMode(SplitMode.SPLIT_EVERY_N)
        viewModel.setEveryNPages(3)

        val state = viewModel.uiState.value
        assertThat(state.canSplit).isTrue()
        assertThat(state.everyNPages).isEqualTo(3)
        assertThat(state.previewParts).hasSize(4)
        assertThat(state.previewParts.map { it.rangeSummary })
            .containsExactly("pp. 1–3", "pp. 4–6", "pp. 7–9", "p. 10")
            .inOrder()

        // Clamp upper and lower bounds
        viewModel.setEveryNPages(99)
        assertThat(viewModel.uiState.value.everyNPages).isEqualTo(10)
        assertThat(viewModel.uiState.value.previewParts).hasSize(1)

        viewModel.setEveryNPages(0)
        assertThat(viewModel.uiState.value.everyNPages).isEqualTo(1)
        assertThat(viewModel.uiState.value.previewParts).hasSize(10)
    }

    @Test
    fun encryptedSource_promptsPasswordAndUnlocksForInspection() = runTest(mainDispatcherRule.dispatcher) {
        readEngine.requiredPasswordsByUri[sourceUriString] = "split-pass"
        val viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.passwordPrompt).isNotNull()

        viewModel.submitPassword(PdfPassword.from("bad"))
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.passwordPrompt?.errorMessage).isNotNull()

        viewModel.submitPassword(PdfPassword.from("split-pass"))
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.passwordPrompt).isNull()
        assertThat(viewModel.uiState.value.totalPages).isEqualTo(10)
    }

    @Test
    fun partialMultiFileExportFailure_retainsUnexportedPendingItemsAndAllowsRetry() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.updateCustomRangeExpression("1-3, 4-6, 7-10")
            viewModel.startSplit()
            advanceUntilIdle()

            val initialBatch = requireNotNull(viewModel.uiState.value.exportBatch)
            assertThat(initialBatch.remainingPending).hasSize(3)
            val part1 = initialBatch.remainingPending[0]
            val part2 = initialBatch.remainingPending[1]
            val part3 = initialBatch.remainingPending[2]

            // Part 1 succeeds; Part 2 fails on SAF write; Part 3 fails creating document in folder
            stagingStore.exportFailureByPendingId[part2.id] = PdfError.DestinationWriteFailed
            failingTreeFileNames += part3.suggestedFileName

            viewModel.exportPendingToFolder(treeUri)
            advanceUntilIdle()

            val partialBatch = requireNotNull(viewModel.uiState.value.exportBatch)
            assertThat(partialBatch.hasPartialOrFullFailure).isTrue()
            assertThat(partialBatch.isComplete).isFalse()
            assertThat(partialBatch.exportedFiles.map { it.fileName })
                .containsExactly(part1.suggestedFileName)
            assertThat(partialBatch.failedExports.map { it.pending.id to it.error })
                .containsExactly(
                    part2.id to PdfError.DestinationWriteFailed,
                    part3.id to PdfError.DestinationUnavailable,
                )
                .inOrder()
            assertThat(partialBatch.remainingPending.map { it.id })
                .containsExactly(part2.id, part3.id)
                .inOrder()

            // Durable pending store MUST retain unexported outputs and remove only the exported one
            assertThat(baseStagingStore.pending).doesNotContainKey(part1.id)
            assertThat(baseStagingStore.pending).containsKey(part2.id)
            assertThat(baseStagingStore.pending).containsKey(part3.id)

            // Retry after resolving destination errors exports ONLY the 2 remaining pending items
            stagingStore.exportFailureByPendingId.remove(part2.id)
            failingTreeFileNames.clear()

            viewModel.exportPendingToFolder(treeUri)
            advanceUntilIdle()

            val completedBatch = requireNotNull(viewModel.uiState.value.exportBatch)
            assertThat(completedBatch.isComplete).isTrue()
            assertThat(completedBatch.remainingPending).isEmpty()
            assertThat(completedBatch.failedExports).isEmpty()
            assertThat(completedBatch.exportedFiles.map { it.fileName })
                .containsExactly(
                    part1.suggestedFileName,
                    part2.suggestedFileName,
                    part3.suggestedFileName,
                )
                .inOrder()
            assertThat(baseStagingStore.pending).isEmpty()
        }

    @Test
    fun discardRemainingPendingExports_clearsDurablePendingStore() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.updateCustomRangeExpression("1-5, 6-10")
            viewModel.startSplit()
            advanceUntilIdle()

            val batch = requireNotNull(viewModel.uiState.value.exportBatch)
            val ids = batch.remainingPending.map { it.id }
            assertThat(ids).hasSize(2)

            viewModel.discardRemainingPendingExports()
            advanceUntilIdle()

            assertThat(stagingStore.discardedIds).containsExactlyElementsIn(ids)
            assertThat(baseStagingStore.pending).isEmpty()
            assertThat(viewModel.uiState.value.exportBatch).isNull()
        }
}
