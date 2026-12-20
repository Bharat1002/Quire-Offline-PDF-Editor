package com.quire.pdf.feature.tools.creation

import android.net.Uri
import androidx.lifecycle.ViewModel
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.ImagesToPdfRequest
import com.quire.pdf.core.model.NormalizedRect
import com.quire.pdf.core.model.PageMargin
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPageSize
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.RotationDegrees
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
class ImagesToPdfViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var baseEngine: FakePdfMutationEngine
    private lateinit var engine: SpyImagesMutationEngine
    private lateinit var stagingStore: FakeStagingAndPendingStore
    private lateinit var dispatchers: TestQuireDispatchers

    @Before
    fun setUp() {
        baseEngine = FakePdfMutationEngine()
        engine = SpyImagesMutationEngine(baseEngine)
        stagingStore = FakeStagingAndPendingStore(tempFolder.newFolder("staging"))
        dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher)
    }

    private fun createViewModel(
        initialUris: List<String> = emptyList(),
    ): ImagesToPdfViewModel {
        var counter = 0
        return ImagesToPdfViewModel(
            mutationEngine = engine,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
            initialImageUris = initialUris,
            idGenerator = { "img_${++counter}" },
        )
    }

    @Test
    fun initialIntentUris_prepopulateItemsAndIgnoreBlanks() {
        val viewModel = createViewModel(
            initialUris = listOf("content://media/1", "  ", "content://media/2", ""),
        )

        val state = viewModel.uiState.value
        assertThat(state.items.map { it.uriString }).containsExactly(
            "content://media/1",
            "content://media/2",
        ).inOrder()
        assertThat(state.canGenerate).isTrue()
    }

    @Test
    fun addReorderRotateCropRemove_updatesItemsAccurately() {
        val viewModel = createViewModel()
        viewModel.addImageUris(listOf("content://img/a", "content://img/b", "content://img/c"))

        // Reorder: move index 2 up to index 1, then move index 0 down to index 1
        viewModel.moveImageUp(2)
        assertThat(viewModel.uiState.value.items.map { it.uriString })
            .containsExactly("content://img/a", "content://img/c", "content://img/b")
            .inOrder()

        viewModel.moveImageDown(0)
        assertThat(viewModel.uiState.value.items.map { it.uriString })
            .containsExactly("content://img/c", "content://img/a", "content://img/b")
            .inOrder()

        // Rotate CW full 360 cycle
        viewModel.rotateImageCw(0)
        assertThat(viewModel.uiState.value.items[0].rotation).isEqualTo(RotationDegrees.DEG_90)
        viewModel.rotateImageCw(0)
        assertThat(viewModel.uiState.value.items[0].rotation).isEqualTo(RotationDegrees.DEG_180)
        viewModel.rotateImageCw(0)
        assertThat(viewModel.uiState.value.items[0].rotation).isEqualTo(RotationDegrees.DEG_270)
        viewModel.rotateImageCw(0)
        assertThat(viewModel.uiState.value.items[0].rotation).isEqualTo(RotationDegrees.DEG_0)

        // Crop clamping and reset
        viewModel.updateImageCrop(1, NormalizedRect(-0.2f, 0.1f, 1.4f, 0.9f))
        assertThat(viewModel.uiState.value.items[1].cropNormalized)
            .isEqualTo(NormalizedRect(0f, 0.1f, 1f, 0.9f))

        viewModel.updateImageCrop(1, null)
        assertThat(viewModel.uiState.value.items[1].cropNormalized).isNull()

        // Remove middle item
        viewModel.removeImage(1)
        assertThat(viewModel.uiState.value.items.map { it.uriString })
            .containsExactly("content://img/c", "content://img/b")
            .inOrder()
    }

    @Test
    fun addImageUris_enforcesMax50LimitWithNotice() {
        val viewModel = createViewModel()
        val sixtyUris = (1..60).map { "content://media/$it" }

        viewModel.addImageUris(sixtyUris)

        val state = viewModel.uiState.value
        assertThat(state.items).hasSize(MAX_IMAGES_TO_PDF)
        assertThat(state.remainingSlots).isEqualTo(0)
        assertThat(state.limitNotice).contains("10 skipped")

        viewModel.dismissLimitNotice()
        assertThat(viewModel.uiState.value.limitNotice).isNull()
    }

    @Test
    fun markImageUnreadable_removesCorruptItemAndIncrementsSkippedCount() {
        val viewModel = createViewModel(listOf("content://img/good", "content://img/raw_corrupt"))
        val badId = viewModel.uiState.value.items[1].id

        viewModel.markImageUnreadable(badId)

        val state = viewModel.uiState.value
        assertThat(state.items.map { it.uriString }).containsExactly("content://img/good")
        assertThat(state.skippedUnsupportedCount).isEqualTo(1)

        viewModel.dismissSkippedNotice()
        assertThat(viewModel.uiState.value.skippedUnsupportedCount).isEqualTo(0)
    }

    @Test
    fun emptyListGuard_blocksGenerationWithoutCallingEngine() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = createViewModel()

        viewModel.generatePdf()
        advanceUntilIdle()

        assertThat(engine.capturedRequests).isEmpty()
        assertThat(viewModel.uiState.value.isGenerating).isFalse()
        assertThat(viewModel.uiState.value.pendingOutput).isNull()
        assertThat(viewModel.uiState.value.error).isInstanceOf(PdfError.Unknown::class.java)
    }

    @Test
    fun generatePdf_dispatchesConfiguredOptionsAndEmitsProgress() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = createViewModel(listOf("content://img/1", "content://img/2"))
        viewModel.rotateImageCw(0)
        viewModel.updateImageCrop(1, NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f))
        viewModel.setPageSize(PdfPageSize.LETTER)
        viewModel.setMargin(PageMargin.NONE)
        viewModel.setJpegQuality(90)

        val gate = CompletableDeferred<Unit>()
        engine.onCreateFromImages = { request, onProgress ->
            onProgress(
                PdfOperationProgress(
                    stage = PdfOperationStage.PROCESSING_PAGES,
                    completed = 1L,
                    total = request.items.size.toLong(),
                    itemLabel = "Image 1 of 2",
                ),
            )
            gate.await()
            baseEngine.createFromImages(request, onProgress)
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
            assertThat(completed.pendingOutput?.pageCount).isEqualTo(2)
            cancelAndIgnoreRemainingEvents()
        }

        val sentRequest = engine.capturedRequests.single()
        assertThat(sentRequest.pageSize).isEqualTo(PdfPageSize.LETTER)
        assertThat(sentRequest.margin).isEqualTo(PageMargin.NONE)
        assertThat(sentRequest.jpegQuality).isEqualTo(90)
        assertThat(sentRequest.items[0].rotation).isEqualTo(RotationDegrees.DEG_90)
        assertThat(sentRequest.items[1].cropNormalized).isEqualTo(NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f))
    }

    @Test
    fun cancelOperation_midCreationCancelsEngineAndSetsCancelledError() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = createViewModel(listOf("content://img/1"))
        val started = CompletableDeferred<Unit>()
        val neverFinishes = CompletableDeferred<Unit>()
        var sawCancellation = false

        engine.onCreateFromImages = { _, onProgress ->
            onProgress(PdfOperationProgress(PdfOperationStage.PROCESSING_PAGES, 0L, 1L))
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
            val viewModel = createViewModel(listOf("content://img/1", "content://img/2"))
            viewModel.generatePdf()
            advanceUntilIdle()

            val generated = requireNotNull(viewModel.uiState.value.pendingOutput)
            stagingStore.pending[generated.id] = generated

            // Simulate SAF destination write failure
            stagingStore.exportResultOverride = QuireResult.Failure(PdfError.DestinationWriteFailed)
            val destination = Uri.parse("content://com.android.externalstorage.documents/document/out.pdf")

            viewModel.exportPendingToUri(destination)
            advanceUntilIdle()

            val failedState = viewModel.uiState.value
            assertThat(failedState.isExporting).isFalse()
            assertThat(failedState.exportError).isEqualTo(PdfError.DestinationWriteFailed)
            assertThat(failedState.pendingOutput).isEqualTo(generated)
            assertThat(failedState.savedUriString).isNull()
            assertThat(failedState.hasUnsavedPendingOutput).isTrue()

            // Retry SAF export with healthy provider
            stagingStore.exportResultOverride = null
            viewModel.exportPendingToUri(destination)
            advanceUntilIdle()

            val savedState = viewModel.uiState.value
            assertThat(savedState.isExporting).isFalse()
            assertThat(savedState.exportError).isNull()
            assertThat(savedState.pendingOutput).isEqualTo(generated)
            assertThat(savedState.savedUriString).isEqualTo(destination.toString())
            assertThat(savedState.hasUnsavedPendingOutput).isFalse()
        }

    @Test
    fun discardPendingOutput_clearsStateAndDiscardsUnclaimedPendingFile() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = createViewModel(listOf("content://img/1"))
            viewModel.generatePdf()
            advanceUntilIdle()

            val generated = requireNotNull(viewModel.uiState.value.pendingOutput)
            stagingStore.pending[generated.id] = generated

            viewModel.discardPendingOutput()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.pendingOutput).isNull()
            assertThat(viewModel.uiState.value.savedUriString).isNull()
            assertThat(stagingStore.pending).doesNotContainKey(generated.id)
        }

    @Test
    fun jpegQuality_clampsToSupportedBounds() {
        val viewModel = createViewModel()

        viewModel.setJpegQuality(10)
        assertThat(viewModel.uiState.value.jpegQuality).isEqualTo(MIN_JPEG_QUALITY)

        viewModel.setJpegQuality(100)
        assertThat(viewModel.uiState.value.jpegQuality).isEqualTo(MAX_JPEG_QUALITY)
    }

    @Test
    fun factory_createsViewModelAndRejectsUnknownClass() {
        val factory = ImagesToPdfViewModelFactory(
            mutationEngine = engine,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
            initialImageUris = listOf("content://img/init"),
        )

        val vm = factory.create(ImagesToPdfViewModel::class.java)
        assertThat(vm.uiState.value.items.map { it.uriString }).containsExactly("content://img/init")

        val thrown = runCatching { factory.create(DummyViewModel::class.java) }.exceptionOrNull()
        assertThat(thrown).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun calculateInSampleSize_downsamplesLargeImagesSafely() {
        assertThat(LocalImageThumbnailLoader.calculateInSampleSize(4000, 3000, 360, 360))
            .isEqualTo(8)
        assertThat(LocalImageThumbnailLoader.calculateInSampleSize(300, 200, 360, 360))
            .isEqualTo(1)
    }

    private class DummyViewModel : ViewModel()

    private class SpyImagesMutationEngine(
        private val delegate: FakePdfMutationEngine,
    ) : PdfMutationEngine by delegate {
        val capturedRequests = mutableListOf<ImagesToPdfRequest>()
        var onCreateFromImages: (suspend (ImagesToPdfRequest, ProgressSink) -> QuireResult<PendingPdfOutput>)? = null

        override suspend fun createFromImages(
            request: ImagesToPdfRequest,
            onProgress: ProgressSink,
        ): QuireResult<PendingPdfOutput> {
            capturedRequests += request
            return onCreateFromImages?.invoke(request, onProgress)
                ?: delegate.createFromImages(request, onProgress)
        }
    }
}
