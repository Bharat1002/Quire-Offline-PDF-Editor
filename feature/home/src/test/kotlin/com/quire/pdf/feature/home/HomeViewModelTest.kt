package com.quire.pdf.feature.home

import android.content.Intent
import android.net.Uri
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.UriAccess
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.RecentDocument
import com.quire.pdf.core.testing.FakeRecentDocumentRepository
import com.quire.pdf.core.testing.FakeSafUriHelper
import com.quire.pdf.core.testing.FakeStagingAndPendingStore
import com.quire.pdf.core.testing.MainDispatcherRule
import com.quire.pdf.core.testing.TestQuireDispatchers
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var recentRepository: FakeRecentDocumentRepository
    private lateinit var stagingStore: FakeStagingAndPendingStore
    private lateinit var fakeSafHelper: FakeSafUriHelper
    private lateinit var countingSafHelper: CountingSafUriHelper
    private lateinit var dispatchers: TestQuireDispatchers

    @Before
    fun setUp() {
        recentRepository = FakeRecentDocumentRepository()
        stagingStore = FakeStagingAndPendingStore(tempFolder.newFolder("staging"))
        fakeSafHelper = FakeSafUriHelper()
        countingSafHelper = CountingSafUriHelper(fakeSafHelper)
        dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher)
    }

    private fun createViewModel(): HomeViewModel = HomeViewModel(
        recentDocumentRepository = recentRepository,
        stagingStore = stagingStore,
        safUriHelper = countingSafHelper,
        dispatchers = dispatchers,
    )

    @Test
    fun searchAndFavoritesFiltering_updatesRecentsAndNeverProbesOnStartup() = runTest {
        recentRepository.seed(
            listOf(
                sampleRecent(
                    uri = "content://docs/invoice.pdf",
                    name = "Invoice_2026.pdf",
                    isFavorite = true,
                    openedAt = 300L,
                ),
                sampleRecent(
                    uri = "content://docs/notes.pdf",
                    name = "Lecture_Notes.pdf",
                    isFavorite = false,
                    openedAt = 200L,
                ),
                sampleRecent(
                    uri = "content://docs/receipt.pdf",
                    name = "Receipt_March.pdf",
                    isFavorite = true,
                    openedAt = 100L,
                ),
            ),
        )

        val viewModel = createViewModel()

        viewModel.uiState.test {
            // Initial state before repository emission or first resolved emission
            advanceUntilIdle()
            val allState = expectMostRecentItem()
            assertThat(allState.isLoadingRecents).isFalse()
            assertThat(allState.recents.map { it.displayName }).containsExactly(
                "Invoice_2026.pdf",
                "Lecture_Notes.pdf",
                "Receipt_March.pdf",
            ).inOrder()
            // Home startup must NEVER probe SAF URIs for every recent document
            assertThat(countingSafHelper.inspectAccessCalls).isEqualTo(0)

            // Filter to Favorites only
            viewModel.onFilterSelected(favoritesOnly = true)
            advanceUntilIdle()
            val favState = expectMostRecentItem()
            assertThat(favState.favoritesOnly).isTrue()
            assertThat(favState.recents.map { it.displayName }).containsExactly(
                "Invoice_2026.pdf",
                "Receipt_March.pdf",
            ).inOrder()

            // Local filename search within Favorites
            viewModel.onToggleSearchExpanded(true)
            viewModel.onSearchQueryChange("receipt")
            advanceUntilIdle()
            val searchState = expectMostRecentItem()
            assertThat(searchState.isSearchExpanded).isTrue()
            assertThat(searchState.recents.map { it.displayName }).containsExactly("Receipt_March.pdf")

            // Collapsing search clears query
            viewModel.onToggleSearchExpanded(false)
            advanceUntilIdle()
            val collapsedState = expectMostRecentItem()
            assertThat(collapsedState.isSearchExpanded).isFalse()
            assertThat(collapsedState.searchQuery).isEmpty()
            assertThat(collapsedState.recents).hasSize(2)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun handleSelectedDocument_persistsRecentAndEmitsOpenViewer() = runTest {
        val uri = Uri.parse("content://com.android.externalstorage.documents/document/contract.pdf")
        fakeSafHelper.displayNames[uri.toString()] = "Contract_Final.pdf"
        fakeSafHelper.fileSizes[uri.toString()] = 8_192L

        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.handleSelectedDocument(uri)
            advanceUntilIdle()

            val event = awaitItem()
            assertThat(event).isEqualTo(HomeEvent.OpenViewer(uri.toString(), initialPageIndex = 0))

            val persisted = recentRepository.getByUri(uri.toString())
            assertThat(persisted).isNotNull()
            assertThat(persisted?.displayName).isEqualTo("Contract_Final.pdf")
            assertThat(persisted?.fileSizeBytes).isEqualTo(8_192L)
            assertThat(persisted?.accessState).isEqualTo(DocumentAccessState.PERSISTENT_READ_WRITE)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun handleSelectedDocument_resumesExistingLastReadPage() = runTest {
        val uri = Uri.parse("content://docs/book.pdf")
        recentRepository.seed(
            listOf(
                sampleRecent(
                    uri = uri.toString(),
                    name = "Book.pdf",
                    pageCount = 40,
                    lastReadPageIndex = 11,
                ),
            ),
        )
        fakeSafHelper.displayNames[uri.toString()] = "Book.pdf"

        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.handleSelectedDocument(uri)
            advanceUntilIdle()

            val event = awaitItem()
            assertThat(event).isEqualTo(HomeEvent.OpenViewer(uri.toString(), initialPageIndex = 11))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun handleSelectedDocument_cancelledPickerNullUri_isCleanNoOp() = runTest {
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.handleSelectedDocument(uri = null)
            advanceUntilIdle()
            expectNoEvents()
        }

        assertThat(recentRepository.getByUri("null")).isNull()
        assertThat(countingSafHelper.inspectAndPersistCalls).isEqualTo(0)
    }

    @Test
    fun handleExternalDocumentUri_temporaryGrantRecordsTemporaryAccessState() = runTest {
        val uri = Uri.parse("content://com.example.mail.provider/attachment/temp.pdf")
        fakeSafHelper.accessByUri[uri.toString()] = UriAccess(
            canRead = true,
            canWrite = false,
            hasPersistedReadGrant = false,
            hasPersistedWriteGrant = false,
            isTemporaryGrant = true,
        )
        fakeSafHelper.displayNames[uri.toString()] = "Shared_Attachment.pdf"

        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.handleExternalDocumentUri(
                uri = uri,
                intentFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
            advanceUntilIdle()

            val event = awaitItem()
            assertThat(event).isEqualTo(HomeEvent.OpenViewer(uri.toString(), initialPageIndex = 0))

            val persisted = recentRepository.getByUri(uri.toString())
            assertThat(persisted?.accessState).isEqualTo(DocumentAccessState.TEMPORARY)
            assertThat(persisted?.displayName).isEqualTo("Shared_Attachment.pdf")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun clickingRevokedUri_opensRecoveryDialogWithoutDeletingEntry() = runTest {
        val doc = sampleRecent(
            uri = "content://docs/revoked.pdf",
            name = "Revoked.pdf",
            accessState = DocumentAccessState.PERSISTENT_READ_WRITE,
        )
        recentRepository.seed(listOf(doc))
        fakeSafHelper.accessByUri[doc.uriString] = UriAccess(
            canRead = false,
            canWrite = false,
            hasPersistedReadGrant = false,
            hasPersistedWriteGrant = false,
            isTemporaryGrant = false,
        )

        val viewModel = createViewModel()

        viewModel.uiState.test {
            advanceUntilIdle()
            viewModel.onRecentDocumentClicked(doc)
            advanceUntilIdle()

            val state = expectMostRecentItem()
            assertThat(state.unavailableDocumentDialog).isNotNull()
            assertThat(state.unavailableDocumentDialog?.uriString).isEqualTo(doc.uriString)
            assertThat(state.unavailableDocumentDialog?.accessState).isEqualTo(DocumentAccessState.UNAVAILABLE)

            // Entry must NOT be silently removed; its accessState is marked UNAVAILABLE
            val updated = recentRepository.getByUri(doc.uriString)
            assertThat(updated).isNotNull()
            assertThat(updated?.accessState).isEqualTo(DocumentAccessState.UNAVAILABLE)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun handleReplacementDocument_replacesBrokenRecentAndPreservesFavorite() = runTest {
        val broken = sampleRecent(
            uri = "content://docs/broken.pdf",
            name = "Tax_2025.pdf",
            isFavorite = true,
            accessState = DocumentAccessState.UNAVAILABLE,
        )
        recentRepository.seed(listOf(broken))

        val replacementUri = Uri.parse("content://docs/relocated_tax_2025.pdf")
        fakeSafHelper.displayNames[replacementUri.toString()] = "Tax_2025.pdf"

        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.handleReplacementDocument(
                unavailableUriString = broken.uriString,
                replacementUri = replacementUri,
            )
            advanceUntilIdle()

            val event = awaitItem()
            assertThat(event).isEqualTo(HomeEvent.OpenViewer(replacementUri.toString(), 0))
            assertThat(recentRepository.getByUri(broken.uriString)).isNull()

            val replacement = recentRepository.getByUri(replacementUri.toString())
            assertThat(replacement).isNotNull()
            assertThat(replacement?.isFavorite).isTrue()
            assertThat(replacement?.accessState).isEqualTo(DocumentAccessState.PERSISTENT_READ_WRITE)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun removeFromRecents_leavesExternalFileUntouchedAndSupportsUndo() = runTest {
        val externalFile = tempFolder.newFile("keep_me.pdf").apply {
            writeText("%PDF-1.4\n")
        }
        val doc = sampleRecent(
            uri = Uri.fromFile(externalFile).toString(),
            name = "keep_me.pdf",
            pageCount = 12,
            lastReadPageIndex = 5,
            isFavorite = true,
        )
        recentRepository.seed(listOf(doc))

        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onRemoveFromRecents(doc)
            advanceUntilIdle()

            val snackbar = awaitItem() as HomeEvent.ShowSnackbar
            assertThat(snackbar.actionLabel).isEqualTo("Undo")
            assertThat(snackbar.undoRemoveUri).isEqualTo(doc.uriString)

            // Removed from Recents, but external file MUST remain intact
            assertThat(recentRepository.getByUri(doc.uriString)).isNull()
            assertThat(externalFile.exists()).isTrue()

            // Undo restores entry with favorite and reading progress intact
            viewModel.undoLastRemove()
            advanceUntilIdle()

            val restored = recentRepository.getByUri(doc.uriString)
            assertThat(restored).isNotNull()
            assertThat(restored?.isFavorite).isTrue()
            assertThat(restored?.lastReadPageIndex).isEqualTo(5)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun toggleFavorite_updatesRepositoryState() = runTest {
        val doc = sampleRecent(uri = "content://docs/a.pdf", name = "A.pdf", isFavorite = false)
        recentRepository.seed(listOf(doc))

        val viewModel = createViewModel()
        viewModel.onToggleFavorite(doc)
        advanceUntilIdle()

        assertThat(recentRepository.getByUri(doc.uriString)?.isFavorite).isTrue()
    }

    @Test
    fun pendingOutputsBanner_listsExportsHandlesFailureAndDiscardsCleanly() = runTest {
        val pendingA = PendingPdfOutput(
            id = "pending-1",
            suggestedFileName = "Merged_Report.pdf",
            byteSize = 12_288L,
            pageCount = 6,
            createdEpochMs = 2_000L,
            operationLabel = "Merge PDFs",
        )
        val pendingB = PendingPdfOutput(
            id = "pending-2",
            suggestedFileName = "Compressed_Slides.pdf",
            byteSize = 6_144L,
            pageCount = 4,
            createdEpochMs = 1_000L,
            operationLabel = "Compress PDF",
        )
        stagingStore.pending[pendingA.id] = pendingA
        stagingStore.pending[pendingB.id] = pendingB

        val viewModel = createViewModel()

        viewModel.uiState.test {
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertThat(initial.pendingOutputs.map { it.id })
                .containsExactly("pending-1", "pending-2")
                .inOrder()

            // Cancelled CreateDocument picker is a clean no-op
            viewModel.exportPendingOutput(pendingA.id, destinationUri = null)
            advanceUntilIdle()
            assertThat(stagingStore.pending).containsKey(pendingA.id)

            // Failed SAF export retains durable pending output for retry
            stagingStore.exportResultOverride = QuireResult.Failure(PdfError.DestinationWriteFailed)
            viewModel.exportPendingOutput(pendingA.id, Uri.parse("content://dest/failed.pdf"))
            advanceUntilIdle()
            val afterFailedExport = expectMostRecentItem()
            assertThat(afterFailedExport.pendingOutputs.map { it.id }).contains("pending-1")
            assertThat(afterFailedExport.exportProgress).isNull()

            // Successful SAF export clears pending output
            stagingStore.exportResultOverride = null
            viewModel.exportPendingOutput(pendingA.id, Uri.parse("content://dest/merged.pdf"))
            advanceUntilIdle()
            val afterSuccessExport = expectMostRecentItem()
            assertThat(afterSuccessExport.pendingOutputs.map { it.id }).containsExactly("pending-2")

            // Discard removes remaining pending output
            viewModel.discardPendingOutput(pendingB.id)
            advanceUntilIdle()
            val afterDiscard = expectMostRecentItem()
            assertThat(afterDiscard.pendingOutputs).isEmpty()

            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun sampleRecent(
        uri: String,
        name: String,
        isFavorite: Boolean = false,
        pageCount: Int? = 10,
        lastReadPageIndex: Int = 0,
        openedAt: Long = 1_000L,
        accessState: DocumentAccessState = DocumentAccessState.PERSISTENT_READ_WRITE,
    ): RecentDocument = RecentDocument(
        uriString = uri,
        displayName = name,
        fileSizeBytes = 2_048L,
        pageCount = pageCount,
        lastReadPageIndex = lastReadPageIndex,
        lastOpenedEpochMs = openedAt,
        isFavorite = isFavorite,
        accessState = accessState,
    )

    private class CountingSafUriHelper(
        private val delegate: SafUriHelper,
    ) : SafUriHelper by delegate {
        var inspectAndPersistCalls = 0
        var inspectAccessCalls = 0

        override fun inspectAndPersistIfGranted(uri: Uri, intentFlags: Int): UriAccess {
            inspectAndPersistCalls++
            return delegate.inspectAndPersistIfGranted(uri, intentFlags)
        }

        override fun inspectAccess(uri: Uri): UriAccess {
            inspectAccessCalls++
            return delegate.inspectAccess(uri)
        }
    }
}
