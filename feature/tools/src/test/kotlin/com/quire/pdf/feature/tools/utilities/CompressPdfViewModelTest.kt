package com.quire.pdf.feature.tools.utilities

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.CompressionOutcome
import com.quire.pdf.core.model.CompressionPreset
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.testing.FakeSafUriHelper
import com.quire.pdf.core.testing.FakeStagingAndPendingStore
import com.quire.pdf.core.testing.MainDispatcherRule
import com.quire.pdf.core.testing.TestQuireDispatchers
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
class CompressPdfViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var mutationEngine: RecordingPdfMutationEngine
    private lateinit var stagingStore: FakeStagingAndPendingStore
    private lateinit var safUriHelper: FakeSafUriHelper
    private lateinit var dispatchers: TestQuireDispatchers

    private val sourceUri = "content://com.quire.test/documents/report.pdf"
    private val exportUri = "content://com.quire.test/documents/report_compressed.pdf"

    @Before
    fun setUp() {
        mutationEngine = RecordingPdfMutationEngine()
        stagingStore = FakeStagingAndPendingStore(tempFolder.newFolder("staging"))
        safUriHelper = FakeSafUriHelper().apply {
            displayNames[sourceUri] = "AnnualReport.pdf"
            fileSizes[sourceUri] = 1_000_000L
        }
        dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher)
    }

    private fun createViewModel(initialUri: String? = sourceUri): CompressPdfViewModel =
        CompressPdfViewModel(
            mutationEngine = mutationEngine,
            stagingStore = stagingStore,
            safUriHelper = safUriHelper,
            dispatchers = dispatchers,
            initialUriString = initialUri,
        )

    @Test
    fun initialSourceLoad_displaysOriginalFileNameAndByteSize() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = createViewModel(initialUri = sourceUri)

        viewModel.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertThat(state.hasSource).isTrue()
            assertThat(state.sourceDisplayName).isEqualTo("AnnualReport.pdf")
            assertThat(state.originalSizeBytes).isEqualTo(1_000_000L)
            assertThat(state.selectedPreset).isEqualTo(CompressionPreset.BALANCED)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun selectPresetAndCompress_reportsExactSavingsAndExportsWithoutDoubleCompression() =
        runTest(mainDispatcherRule.dispatcher) {
            val staged = PendingPdfOutput(
                id = "pending-compress-1",
                suggestedFileName = "AnnualReport_compressed.pdf",
                byteSize = 350_000L,
                pageCount = 12,
                createdEpochMs = 1_700_000_000_000L,
                operationLabel = "Compress PDF",
            )
            mutationEngine.compressHandler = { _, preset, _, onProgress ->
                onProgress(PdfOperationProgress(PdfOperationStage.PROCESSING_PAGES, 6, 12))
                stagingStore.pending[staged.id] = staged
                QuireResult.Success(
                    CompressionOutcome(
                        originalBytes = 1_000_000L,
                        pendingOutput = staged,
                        wasReduced = true,
                    ),
                )
            }

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.selectPreset(CompressionPreset.SMALLER_FILE)
            viewModel.compress()
            advanceUntilIdle()

            assertThat(mutationEngine.compressCallCount).isEqualTo(1)
            assertThat(mutationEngine.lastCompressPreset).isEqualTo(CompressionPreset.SMALLER_FILE)

            val afterCompress = viewModel.uiState.value
            assertThat(afterCompress.outcome?.wasReduced).isTrue()
            assertThat(afterCompress.outcome?.originalBytes).isEqualTo(1_000_000L)
            assertThat(afterCompress.outcome?.pendingOutput?.byteSize).isEqualTo(350_000L)
            assertThat(afterCompress.outcome?.savedPercent).isEqualTo(65)
            assertThat(afterCompress.hasUnsavedPendingOutput).isTrue()

            // Save a Copy streams the already-staged output with zero double-compression
            viewModel.exportPendingToUri(exportUri)
            advanceUntilIdle()

            assertThat(mutationEngine.compressCallCount).isEqualTo(1)
            assertThat(stagingStore.pending).doesNotContainKey(staged.id)
            assertThat(viewModel.uiState.value.exportedBytes).isEqualTo(350_000L)
            assertThat(viewModel.uiState.value.hasUnsavedPendingOutput).isFalse()
        }

    @Test
    fun nonReductionOutcome_surfacesHonestNoticeWithoutStagingOutput() =
        runTest(mainDispatcherRule.dispatcher) {
            mutationEngine.compressHandler = { _, _, _, _ ->
                QuireResult.Success(
                    data = CompressionOutcome(
                        originalBytes = 42_000L,
                        pendingOutput = null,
                        wasReduced = false,
                    ),
                    warnings = listOf("This PDF is already optimized; compression would not reduce its size."),
                )
            }

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.compress()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.outcome).isNotNull()
            assertThat(state.outcome?.wasReduced).isFalse()
            assertThat(state.outcome?.savedPercent).isEqualTo(0)
            assertThat(state.pendingOutput).isNull()
            assertThat(state.hasUnsavedPendingOutput).isFalse()
            assertThat(state.warnings).isNotEmpty()
        }

    @Test
    fun exportFailure_retainsPendingOutputForRetryOrDiscard() =
        runTest(mainDispatcherRule.dispatcher) {
            val staged = PendingPdfOutput(
                id = "pending-retry",
                suggestedFileName = "AnnualReport_compressed.pdf",
                byteSize = 400_000L,
                pageCount = 5,
                createdEpochMs = 1_700_000_000_000L,
                operationLabel = "Compress PDF",
            )
            mutationEngine.compressHandler = { _, _, _, _ ->
                stagingStore.pending[staged.id] = staged
                QuireResult.Success(
                    CompressionOutcome(
                        originalBytes = 1_000_000L,
                        pendingOutput = staged,
                        wasReduced = true,
                    ),
                )
            }
            stagingStore.exportResultOverride = QuireResult.Failure(PdfError.DestinationWriteFailed)

            val viewModel = createViewModel()
            advanceUntilIdle()
            viewModel.compress()
            advanceUntilIdle()

            viewModel.exportPendingToUri(exportUri)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.error).isEqualTo(PdfError.DestinationWriteFailed)
            assertThat(state.hasUnsavedPendingOutput).isTrue()
            assertThat(state.pendingOutput?.id).isEqualTo(staged.id)
            assertThat(stagingStore.pending).containsKey(staged.id)
        }

    @Test
    fun discardPendingOutput_cleansUpStagedFileAndResetsOutcome() =
        runTest(mainDispatcherRule.dispatcher) {
            val staged = PendingPdfOutput(
                id = "pending-discard",
                suggestedFileName = "AnnualReport_compressed.pdf",
                byteSize = 500_000L,
                pageCount = 4,
                createdEpochMs = 1_700_000_000_000L,
                operationLabel = "Compress PDF",
            )
            mutationEngine.compressHandler = { _, _, _, _ ->
                stagingStore.pending[staged.id] = staged
                QuireResult.Success(
                    CompressionOutcome(
                        originalBytes = 1_000_000L,
                        pendingOutput = staged,
                        wasReduced = true,
                    ),
                )
            }

            val viewModel = createViewModel()
            advanceUntilIdle()
            viewModel.compress()
            advanceUntilIdle()

            assertThat(stagingStore.pending).containsKey(staged.id)

            viewModel.discardPendingOutput()
            advanceUntilIdle()

            assertThat(stagingStore.pending).doesNotContainKey(staged.id)
            assertThat(viewModel.uiState.value.outcome).isNull()
            assertThat(viewModel.uiState.value.hasUnsavedPendingOutput).isFalse()
        }

    @Test
    fun cancelActiveOperation_cancelsCompressionAndReportsCancelledState() =
        runTest(mainDispatcherRule.dispatcher) {
            val gate = CompletableDeferred<Unit>()
            mutationEngine.compressHandler = { _, _, _, onProgress ->
                onProgress(PdfOperationProgress(PdfOperationStage.PROCESSING_PAGES, 1, 10))
                gate.await()
                QuireResult.Failure(PdfError.Unknown("Should have been cancelled"))
            }

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.compress()
            mainDispatcherRule.dispatcher.scheduler.runCurrent()
            assertThat(viewModel.uiState.value.operationProgress).isNotNull()

            viewModel.cancelActiveOperation()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.operationProgress).isNull()
            assertThat(state.error).isEqualTo(PdfError.Cancelled)
        }

    @Test
    fun passwordProtectedSource_promptsPasswordAndClearsSecretAfterAttempt() =
        runTest(mainDispatcherRule.dispatcher) {
            mutationEngine.compressHandler = { _, _, pwd, _ ->
                if (pwd == null || pwd.isEmpty()) {
                    QuireResult.Failure(PdfError.PasswordRequired("AnnualReport.pdf"))
                } else {
                    val staged = PendingPdfOutput(
                        id = "pending-pwd",
                        suggestedFileName = "AnnualReport_compressed.pdf",
                        byteSize = 300_000L,
                        pageCount = 2,
                        createdEpochMs = 1_700_000_000_000L,
                        operationLabel = "Compress PDF",
                    )
                    stagingStore.pending[staged.id] = staged
                    QuireResult.Success(
                        CompressionOutcome(1_000_000L, staged, wasReduced = true),
                    )
                }
            }

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.compress()
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.requiresPasswordPrompt).isTrue()

            val secret = PdfPassword.from("open-sesame")
            viewModel.compress(secret)
            advanceUntilIdle()

            assertThat(secret.isZeroed()).isTrue()
            assertThat(viewModel.uiState.value.requiresPasswordPrompt).isFalse()
            assertThat(viewModel.uiState.value.outcome?.wasReduced).isTrue()
        }
}
