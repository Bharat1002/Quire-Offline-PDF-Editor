package com.quire.pdf.feature.tools.utilities

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PdfDocumentInfo
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfFormSupport
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.pdfengine.mutation.DefaultPageRangeParser
import com.quire.pdf.core.testing.FakePdfReadEngine
import com.quire.pdf.core.testing.FakePdfReadSession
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
class WatermarkViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var sourceResolver: TestPdfSourceResolver
    private lateinit var readEngine: FakePdfReadEngine
    private lateinit var mutationEngine: RecordingPdfMutationEngine
    private lateinit var pageRangeParser: DefaultPageRangeParser
    private lateinit var stagingStore: FakeStagingAndPendingStore
    private lateinit var safUriHelper: FakeSafUriHelper
    private lateinit var dispatchers: TestQuireDispatchers

    private val sourceUri = "content://com.quire.test/documents/proposal.pdf"
    private val exportUri = "content://com.quire.test/documents/proposal_watermarked.pdf"

    @Before
    fun setUp() {
        sourceResolver = TestPdfSourceResolver()
        readEngine = FakePdfReadEngine()
        mutationEngine = RecordingPdfMutationEngine()
        pageRangeParser = DefaultPageRangeParser()
        stagingStore = FakeStagingAndPendingStore(tempFolder.newFolder("staging"))
        safUriHelper = FakeSafUriHelper().apply {
            displayNames[sourceUri] = "Proposal.pdf"
            fileSizes[sourceUri] = 180_000L
        }
        dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher)
    }

    private fun createViewModel(initialUri: String? = sourceUri): WatermarkViewModel =
        WatermarkViewModel(
            sourceResolver = sourceResolver,
            readEngine = readEngine,
            mutationEngine = mutationEngine,
            pageRangeParser = pageRangeParser,
            stagingStore = stagingStore,
            safUriHelper = safUriHelper,
            dispatchers = dispatchers,
            initialUriString = initialUri,
        )

    @Test
    fun emptyTextGuard_blocksApplyWatermarkAndSetsTextError() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.updateText("   ")
            viewModel.applyWatermark()
            advanceUntilIdle()

            assertThat(mutationEngine.applyWatermarkCallCount).isEqualTo(0)
            assertThat(viewModel.uiState.value.textError).isNotNull()
        }

    @Test
    fun customRangeValidation_rejectsOutOfBoundsAndAcceptsValidRange() =
        runTest(mainDispatcherRule.dispatcher) {
            val session = FakePdfReadSession(
                info = PdfDocumentInfo(
                    pageCount = 5,
                    isPasswordProtected = false,
                    supportsTextSearch = true,
                    supportsTextSelection = true,
                    formSupport = PdfFormSupport.NONE,
                ),
            )
            readEngine.nextOpenResult = QuireResult.Success(session)

            val viewModel = createViewModel()
            viewModel.uiState.test {
                advanceUntilIdle()
                val loaded = expectMostRecentItem()
                assertThat(loaded.pageCount).isEqualTo(5)
                assertThat(session.closed).isTrue()

                // Invalid custom range (exceeds 5 pages)
                viewModel.updateCustomRange("1-3, 9")
                val invalidState = awaitItem()
                assertThat(invalidState.customRangeError).isNotNull()

                viewModel.applyWatermark()
                advanceUntilIdle()
                assertThat(mutationEngine.applyWatermarkCallCount).isEqualTo(0)

                // Valid custom range: 1-based "1-3, 5" -> 0-based {0, 1, 2, 4}
                viewModel.updateCustomRange("1-3, 5")
                val validState = expectMostRecentItem()
                assertThat(validState.customRangeError).isNull()

                viewModel.applyWatermark()
                advanceUntilIdle()

                assertThat(mutationEngine.applyWatermarkCallCount).isEqualTo(1)
                assertThat(mutationEngine.lastWatermarkConfig?.pageIndices)
                    .containsExactly(0, 1, 2, 4)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun watermarkConfigMapping_clampsOpacityAndMapsAllFieldsAccurately() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = createViewModel()
            advanceUntilIdle()

            val crimson = 0xFFC62828.toInt()
            viewModel.updateText("  DRAFT  ")
            viewModel.updateOpacity(0.95f) // clamped to 0.80f
            viewModel.updateAngle(-45f)
            viewModel.updateFontSize(64f)
            viewModel.updateColor(crimson)
            viewModel.updatePageScope(WatermarkPageScope.ALL)

            viewModel.applyWatermark()
            advanceUntilIdle()

            val config = mutationEngine.lastWatermarkConfig
            assertThat(config).isNotNull()
            assertThat(config!!.text).isEqualTo("DRAFT")
            assertThat(config.opacity).isWithin(0.0001f).of(0.80f)
            assertThat(config.angleDegrees).isWithin(0.0001f).of(-45f)
            assertThat(config.fontSizePt).isWithin(0.0001f).of(64f)
            assertThat(config.argbColor).isEqualTo(crimson)
            assertThat(config.pageIndices).isNull()

            // Lower opacity clamp check
            viewModel.updateOpacity(0.01f)
            assertThat(viewModel.uiState.value.opacity).isWithin(0.0001f).of(0.10f)
        }

    @Test
    fun oddAndEvenPageScopes_mapToZeroBasedPageIndicesCorrectly() =
        runTest(mainDispatcherRule.dispatcher) {
            // Default FakePdfReadSession has 5 pages (1-based: 1,2,3,4,5 -> 0-based: 0,1,2,3,4)
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.updatePageScope(WatermarkPageScope.ODD)
            val oddConfig = (viewModel.buildWatermarkConfig() as QuireResult.Success).data
            assertThat(oddConfig.pageIndices).containsExactly(0, 2, 4)

            viewModel.updatePageScope(WatermarkPageScope.EVEN)
            val evenConfig = (viewModel.buildWatermarkConfig() as QuireResult.Success).data
            assertThat(evenConfig.pageIndices).containsExactly(1, 3)
        }

    @Test
    fun evenPageScopeOnSinglePagePdf_failsValidationWithoutCallingEngine() =
        runTest(mainDispatcherRule.dispatcher) {
            readEngine.nextOpenResult = QuireResult.Success(
                FakePdfReadSession(
                    info = PdfDocumentInfo(
                        pageCount = 1,
                        isPasswordProtected = false,
                        supportsTextSearch = true,
                        supportsTextSelection = true,
                        formSupport = PdfFormSupport.NONE,
                    ),
                ),
            )

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.updatePageScope(WatermarkPageScope.EVEN)
            viewModel.applyWatermark()
            advanceUntilIdle()

            assertThat(mutationEngine.applyWatermarkCallCount).isEqualTo(0)
            assertThat(viewModel.uiState.value.customRangeError).isNotNull()
        }

    @Test
    fun exportDiscardAndCancel_behaveSafely() =
        runTest(mainDispatcherRule.dispatcher) {
            val staged = PendingPdfOutput(
                id = "pending-wm-1",
                suggestedFileName = "Proposal_watermarked.pdf",
                byteSize = 185_000L,
                pageCount = 5,
                createdEpochMs = 1_700_000_000_000L,
                operationLabel = "Watermark PDF",
            )
            mutationEngine.applyWatermarkHandler = { _, _, _, _ ->
                stagingStore.pending[staged.id] = staged
                QuireResult.Success(staged)
            }

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.applyWatermark()
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.pendingOutput?.id).isEqualTo(staged.id)

            // Export failure retains pending output
            stagingStore.exportResultOverride = QuireResult.Failure(PdfError.DestinationWriteFailed)
            viewModel.exportPendingToUri(exportUri)
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.pendingOutput?.id).isEqualTo(staged.id)
            assertThat(stagingStore.pending).containsKey(staged.id)

            // Retry export succeeds
            stagingStore.exportResultOverride = null
            viewModel.exportPendingToUri(exportUri)
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.pendingOutput).isNull()
            assertThat(viewModel.uiState.value.exportedBytes).isEqualTo(185_000L)
            assertThat(stagingStore.pending).doesNotContainKey(staged.id)

            // Cancellation during slow watermark
            val gate = CompletableDeferred<Unit>()
            mutationEngine.applyWatermarkHandler = { _, _, _, _ ->
                gate.await()
                QuireResult.Failure(PdfError.Unknown("unreachable"))
            }
            viewModel.applyWatermark()
            mainDispatcherRule.dispatcher.scheduler.runCurrent()
            viewModel.cancelActiveOperation()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.operationProgress).isNull()
            assertThat(viewModel.uiState.value.error).isEqualTo(PdfError.Cancelled)
        }
}
