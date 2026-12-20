package com.quire.pdf.feature.tools.pages

import android.net.Uri
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PageTransformSpec
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.RotationDegrees
import com.quire.pdf.core.testing.FakeBookmarkRepository
import com.quire.pdf.core.testing.FakeSafUriHelper
import com.quire.pdf.core.testing.MainDispatcherRule
import com.quire.pdf.core.testing.TestQuireDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
class PageOrganizerViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val sourceUriString = "content://com.quire.test/docs/Report.pdf"
    private lateinit var sourceResolver: FakePdfSourceResolver
    private lateinit var readEngine: ConfigurablePdfReadEngine
    private lateinit var baseStagingStore: com.quire.pdf.core.testing.FakeStagingAndPendingStore
    private lateinit var stagingStore: PerItemStagingStore
    private lateinit var mutationEngine: RecordingPdfMutationEngine
    private lateinit var safUriHelper: FakeSafUriHelper
    private lateinit var bookmarkRepository: FakeBookmarkRepository
    private lateinit var dispatchers: TestQuireDispatchers

    @Before
    fun setUp() {
        dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher)
        sourceResolver = FakePdfSourceResolver().apply {
            displayNames[sourceUriString] = "Report.pdf"
        }
        readEngine = ConfigurablePdfReadEngine(defaultPageCount = 5)
        baseStagingStore = createTempStagingStore()
        stagingStore = PerItemStagingStore(baseStagingStore)
        mutationEngine = RecordingPdfMutationEngine(baseStagingStore)
        safUriHelper = FakeSafUriHelper().apply {
            displayNames[sourceUriString] = "Report.pdf"
        }
        bookmarkRepository = FakeBookmarkRepository()
    }

    private fun createViewModel(
        onBookmarksRemapped: (Map<Int, Int?>) -> Unit = {},
    ): PageOrganizerViewModel = PageOrganizerViewModel(
        sourceUriString = sourceUriString,
        sourceResolver = sourceResolver,
        readEngine = readEngine,
        mutationEngine = mutationEngine,
        stagingStore = stagingStore,
        safUriHelper = safUriHelper,
        bookmarkRepository = bookmarkRepository,
        dispatchers = dispatchers,
        onBookmarksRemapped = onBookmarksRemapped,
    )

    @Test
    fun init_loadsPagesAndLazilyRendersThumbnails() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.uiState.test {
            val loaded = awaitItem()
            assertThat(loaded.isLoadingDocument).isFalse()
            assertThat(loaded.loadError).isNull()
            assertThat(loaded.originalPageCount).isEqualTo(5)
            assertThat(loaded.pages.map { it.id }).containsExactly(0, 1, 2, 3, 4).inOrder()
            assertThat(loaded.thumbnails).isEmpty()

            viewModel.requestThumbnail(sourcePageIndex = 0)
            advanceUntilIdle()

            val withThumb = awaitItem()
            assertThat(withThumb.thumbnails).containsKey(0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun encryptedDocument_promptsPasswordAndUnlocksOnValidEntry() = runTest(mainDispatcherRule.dispatcher) {
        readEngine.requiredPasswordsByUri[sourceUriString] = "open-sesame"
        val viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.passwordPrompt).isNotNull()
        assertThat(viewModel.uiState.value.passwordPrompt?.documentName).isEqualTo("Report.pdf")

        // Wrong password keeps dialog open with inline error
        val wrong = PdfPassword.from("wrong")
        viewModel.submitPassword(wrong)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.passwordPrompt).isNotNull()
        assertThat(viewModel.uiState.value.passwordPrompt?.errorMessage).isNotNull()
        assertThat(wrong.asCharArrayCopy().all { it == '\u0000' }).isTrue()

        // Valid password unlocks document and populates pages
        val right = PdfPassword.from("open-sesame")
        viewModel.submitPassword(right)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.passwordPrompt).isNull()
        assertThat(state.pages).hasSize(5)
    }

    @Test
    fun reorderAndRotate_updatesInMemoryPlanAndReviewSummary() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = createViewModel()
        advanceUntilIdle()

        // Move page 2 (index 2) earlier to index 1, then move page 0 later to index 1
        viewModel.movePageEarlier(pageId = 2)
        assertThat(viewModel.uiState.value.pages.map { it.sourcePageIndex })
            .containsExactly(0, 2, 1, 3, 4)
            .inOrder()
        assertThat(viewModel.uiState.value.reviewSummary.isReordered).isTrue()
        assertThat(viewModel.uiState.value.reviewSummary.bookmarkRemapNotice).isNotNull()

        // Select pages 2 and 4, rotate 90° CW then 180°
        viewModel.toggleSelection(2)
        viewModel.toggleSelection(4)
        viewModel.rotateSelectedCw()
        assertThat(viewModel.uiState.value.pages.first { it.id == 2 }.additionalRotation)
            .isEqualTo(RotationDegrees.DEG_90)
        assertThat(viewModel.uiState.value.pages.first { it.id == 4 }.additionalRotation)
            .isEqualTo(RotationDegrees.DEG_90)
        assertThat(viewModel.uiState.value.reviewSummary.rotatedCount).isEqualTo(2)

        viewModel.rotateSelected180()
        assertThat(viewModel.uiState.value.pages.first { it.id == 2 }.additionalRotation)
            .isEqualTo(RotationDegrees.DEG_270)
    }

    @Test
    fun deleteSelected_supportsUndoAndPreventsDeletingFinalRemainingPage() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = createViewModel()
        advanceUntilIdle()

        // Delete pages 1 and 3
        viewModel.toggleSelection(1)
        viewModel.toggleSelection(3)
        viewModel.deleteSelected()

        val afterDelete = viewModel.uiState.value
        assertThat(afterDelete.pages.map { it.sourcePageIndex }).containsExactly(0, 2, 4).inOrder()
        assertThat(afterDelete.reviewSummary.originalPageCount).isEqualTo(5)
        assertThat(afterDelete.reviewSummary.newPageCount).isEqualTo(3)
        assertThat(afterDelete.reviewSummary.deletedCount).isEqualTo(2)
        assertThat(afterDelete.canUndoDelete).isTrue()
        assertThat(afterDelete.snackbarMessage?.isUndoDelete).isTrue()

        // Undo restores all 5 pages
        viewModel.undoLastDelete()
        val afterUndo = viewModel.uiState.value
        assertThat(afterUndo.pages.map { it.sourcePageIndex }).containsExactly(0, 1, 2, 3, 4).inOrder()
        assertThat(afterUndo.canUndoDelete).isFalse()

        // Final-page guard: selecting all pages and attempting delete must be rejected
        viewModel.selectAll()
        viewModel.deleteSelected()

        val afterBlockedDelete = viewModel.uiState.value
        assertThat(afterBlockedDelete.pages).hasSize(5)
        assertThat(afterBlockedDelete.snackbarMessage?.text).contains("last remaining page")
        assertThat(afterBlockedDelete.snackbarMessage?.isUndoDelete).isFalse()
    }

    @Test
    fun extractSelected_invokesOrganizeWithOnlySelectedSubsetInVisualOrder() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = createViewModel()
        advanceUntilIdle()

        // Reorder page 3 before page 2, rotate page 3 by 90°, select pages 0 and 3
        viewModel.movePage(fromIndex = 3, toIndex = 1)
        viewModel.toggleSelection(3)
        viewModel.rotateSelectedCw()
        viewModel.toggleSelection(0)

        viewModel.prepareExtractSelected()
        advanceUntilIdle()

        assertThat(mutationEngine.organizeCalls).hasSize(1)
        assertThat(mutationEngine.organizeCalls.single()).containsExactly(
            PageTransformSpec(sourcePageIndex = 0, additionalRotation = RotationDegrees.DEG_0),
            PageTransformSpec(sourcePageIndex = 3, additionalRotation = RotationDegrees.DEG_90),
        ).inOrder()

        val pending = viewModel.uiState.value.pendingExport
        assertThat(pending).isNotNull()
        assertThat(pending?.isExtract).isTrue()
        assertThat(pending?.suggestedFileName).isEqualTo("Report_extracted.pdf")
    }

    @Test
    fun saveCopy_exportsAndTriggersBookmarkRemapCallback() = runTest(mainDispatcherRule.dispatcher) {
        // Seed bookmarks on page 0, page 2 (will move to index 1), and page 1 (will be deleted)
        bookmarkRepository.toggleBookmark(sourceUriString, pageIndex = 0, defaultLabel = "Cover")
        bookmarkRepository.toggleBookmark(sourceUriString, pageIndex = 1, defaultLabel = "Removed")
        bookmarkRepository.toggleBookmark(sourceUriString, pageIndex = 2, defaultLabel = "Chapter 1")

        var remappedCallbackMap: Map<Int, Int?>? = null
        val viewModel = createViewModel(
            onBookmarksRemapped = { remappedCallbackMap = it },
        )
        advanceUntilIdle()

        // Delete page 1 and move page 4 to front -> [4, 0, 2, 3]
        viewModel.toggleSelection(1)
        viewModel.deleteSelected()
        viewModel.movePage(fromIndex = 3, toIndex = 0)
        advanceUntilIdle()

        val summary = viewModel.uiState.value.reviewSummary
        assertThat(summary.existingBookmarkCount).isEqualTo(3)
        assertThat(summary.droppedBookmarkCount).isEqualTo(1)
        assertThat(summary.bookmarkRemapNotice).contains("remap")

        viewModel.prepareOrganizeExport()
        advanceUntilIdle()

        val destUri = Uri.parse("content://com.quire.test/docs/Report_organized.pdf")
        safUriHelper.displayNames[destUri.toString()] = "Report_organized.pdf"
        viewModel.exportPendingToDestination(destUri)
        advanceUntilIdle()

        val expectedMap = mapOf(
            0 to 1,
            1 to null,
            2 to 2,
            3 to 3,
            4 to 0,
        )
        assertThat(remappedCallbackMap).isEqualTo(expectedMap)
        assertThat(viewModel.uiState.value.exportSuccess?.bookmarkRemapped).isTrue()

        // Original document bookmarks remain untouched; new copy receives remapped bookmarks
        val originalBookmarks = bookmarkRepository.observeBookmarks(sourceUriString).first()
        assertThat(originalBookmarks.map { it.pageIndex }).containsExactly(0, 1, 2).inOrder()

        val copyBookmarks = bookmarkRepository.observeBookmarks(destUri.toString()).first()
        assertThat(copyBookmarks.map { it.pageIndex to it.label }).containsExactly(
            1 to "Cover",
            2 to "Chapter 1",
        ).inOrder()
    }

    @Test
    fun exportFailure_retainsPendingOutputForRetry() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.toggleSelection(0)
        viewModel.rotateSelectedCw()
        viewModel.prepareOrganizeExport()
        advanceUntilIdle()

        val pendingId = requireNotNull(viewModel.uiState.value.pendingExport).output.id
        stagingStore.exportFailureByPendingId[pendingId] = PdfError.DestinationWriteFailed

        val destUri = Uri.parse("content://com.quire.test/docs/Failed.pdf")
        viewModel.exportPendingToDestination(destUri)
        advanceUntilIdle()

        val failedState = viewModel.uiState.value
        assertThat(failedState.pendingExport).isNotNull()
        assertThat(failedState.pendingExport?.exportError).isEqualTo(PdfError.DestinationWriteFailed)
        assertThat(baseStagingStore.pending).containsKey(pendingId)

        // Retry after clearing failure succeeds
        stagingStore.exportFailureByPendingId.remove(pendingId)
        viewModel.exportPendingToDestination(destUri)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.pendingExport).isNull()
        assertThat(viewModel.uiState.value.exportSuccess).isNotNull()
    }
}
