package com.quire.pdf.feature.tools.pages

import android.net.Uri
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.testing.FakeSafUriHelper
import com.quire.pdf.core.testing.MainDispatcherRule
import com.quire.pdf.core.testing.TestQuireDispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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
class MergePdfsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val uriA = Uri.parse("content://com.quire.test/docs/Alpha.pdf")
    private val uriB = Uri.parse("content://com.quire.test/docs/Beta.pdf")
    private val uriC = Uri.parse("content://com.quire.test/docs/Gamma.pdf")

    private lateinit var sourceResolver: FakePdfSourceResolver
    private lateinit var readEngine: ConfigurablePdfReadEngine
    private lateinit var baseStagingStore: com.quire.pdf.core.testing.FakeStagingAndPendingStore
    private lateinit var stagingStore: PerItemStagingStore
    private lateinit var mutationEngine: RecordingPdfMutationEngine
    private lateinit var safUriHelper: FakeSafUriHelper
    private lateinit var dispatchers: TestQuireDispatchers

    @Before
    fun setUp() {
        dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher)
        sourceResolver = FakePdfSourceResolver().apply {
            displayNames[uriA.toString()] = "Alpha.pdf"
            displayNames[uriB.toString()] = "Beta.pdf"
            displayNames[uriC.toString()] = "Gamma.pdf"
            byteSizes[uriA.toString()] = 10_000L
            byteSizes[uriB.toString()] = 20_000L
            byteSizes[uriC.toString()] = 30_000L
        }
        readEngine = ConfigurablePdfReadEngine(defaultPageCount = 3).apply {
            pageCountsByUri[uriA.toString()] = 2
            pageCountsByUri[uriB.toString()] = 4
            pageCountsByUri[uriC.toString()] = 5
        }
        baseStagingStore = createTempStagingStore()
        stagingStore = PerItemStagingStore(baseStagingStore)
        mutationEngine = RecordingPdfMutationEngine(baseStagingStore)
        safUriHelper = FakeSafUriHelper().apply {
            displayNames[uriA.toString()] = "Alpha.pdf"
            displayNames[uriB.toString()] = "Beta.pdf"
            displayNames[uriC.toString()] = "Gamma.pdf"
            fileSizes[uriA.toString()] = 10_000L
            fileSizes[uriB.toString()] = 20_000L
            fileSizes[uriC.toString()] = 30_000L
        }
    }

    private fun createViewModel(): MergePdfsViewModel = MergePdfsViewModel(
        sourceResolver = sourceResolver,
        readEngine = readEngine,
        mutationEngine = mutationEngine,
        stagingStore = stagingStore,
        safUriHelper = safUriHelper,
        dispatchers = dispatchers,
    )

    @Test
    fun fewerThanTwoFiles_disablesMergeAndGuardsStartMerge() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = createViewModel()

        viewModel.uiState.test {
            val empty = awaitItem()
            assertThat(empty.hasMinimumFiles).isFalse()
            assertThat(empty.canMerge).isFalse()

            viewModel.addDocuments(listOf(uriA))
            advanceUntilIdle()
            val oneFile = expectMostRecentItem()
            assertThat(oneFile.items).hasSize(1)
            assertThat(oneFile.hasMinimumFiles).isFalse()
            assertThat(oneFile.canMerge).isFalse()

            viewModel.startMerge()
            advanceUntilIdle()
            val afterGuardedStart = expectMostRecentItem()
            assertThat(mutationEngine.mergeCalls).isEmpty()
            assertThat(afterGuardedStart.snackbarMessage?.text).contains("at least 2")

            viewModel.addDocuments(listOf(uriB))
            advanceUntilIdle()
            val twoFiles = expectMostRecentItem()
            assertThat(twoFiles.items).hasSize(2)
            assertThat(twoFiles.hasMinimumFiles).isTrue()
            assertThat(twoFiles.canMerge).isTrue()
            assertThat(twoFiles.totalKnownPages).isEqualTo(6)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun reorderAndRemove_updatesOrderPassedToMutationEngine() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = createViewModel()
        viewModel.addDocuments(listOf(uriA, uriB, uriC))
        advanceUntilIdle()

        val initialIds = viewModel.uiState.value.items.map { it.id }
        // Move Gamma (index 2) up to index 1, then remove Beta (now at index 2)
        viewModel.moveItemEarlier(initialIds[2])
        assertThat(viewModel.uiState.value.items.map { it.displayName })
            .containsExactly("Alpha.pdf", "Gamma.pdf", "Beta.pdf")
            .inOrder()

        viewModel.removeItem(initialIds[1])
        assertThat(viewModel.uiState.value.items.map { it.displayName })
            .containsExactly("Alpha.pdf", "Gamma.pdf")
            .inOrder()

        mutationEngine.mergeWarnings = listOf("Interactive form fields were flattened during merge.")
        viewModel.startMerge()
        advanceUntilIdle()

        assertThat(mutationEngine.mergeCalls).hasSize(1)
        assertThat(mutationEngine.mergeCalls.single().first).containsExactly(uriA, uriC).inOrder()
        assertThat(viewModel.uiState.value.pendingExport?.warnings)
            .contains("Interactive form fields were flattened during merge.")
    }

    @Test
    fun encryptedInput_promptsPasswordAndClearsPasswordImmediatelyAfterMerge() = runTest(mainDispatcherRule.dispatcher) {
        readEngine.requiredPasswordsByUri[uriB.toString()] = "secret123"
        val viewModel = createViewModel()
        viewModel.addDocuments(listOf(uriA, uriB))
        advanceUntilIdle()

        val betaItem = viewModel.uiState.value.items[1]
        assertThat(betaItem.status).isEqualTo(MergeItemStatus.PasswordRequired)

        // Starting merge prompts specifically for Beta.pdf
        viewModel.startMerge()
        advanceUntilIdle()

        val prompt = viewModel.uiState.value.passwordPrompt
        assertThat(prompt).isNotNull()
        assertThat(prompt?.documentName).isEqualTo("Beta.pdf")
        assertThat(prompt?.resumeMergeAfterUnlock).isTrue()

        // Invalid password keeps prompt open and clears wrong password immediately
        val wrongPwd = PdfPassword.from("wrong")
        viewModel.submitItemPassword(wrongPwd)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.passwordPrompt?.errorMessage).isNotNull()
        assertThat(wrongPwd.asCharArrayCopy().all { it == '\u0000' }).isTrue()

        // Valid password unlocks Beta.pdf, runs merge, and clears password immediately after merge
        val validPwd = PdfPassword.from("secret123")
        viewModel.submitItemPassword(validPwd)
        advanceUntilIdle()

        assertThat(mutationEngine.mergeCalls).hasSize(1)
        val (_, passwordsByIndex) = mutationEngine.mergeCalls.single()
        assertThat(passwordsByIndex).containsExactly(1, "secret123")
        assertThat(viewModel.uiState.value.pendingExport).isNotNull()

        // Security invariant: PdfPassword buffer MUST be zeroed immediately after merge
        assertThat(validPwd.asCharArrayCopy().all { it == '\u0000' }).isTrue()
    }

    @Test
    fun cancellationDuringMerge_clearsProgressAndPasswordsCleanly() = runTest(mainDispatcherRule.dispatcher) {
        readEngine.requiredPasswordsByUri[uriB.toString()] = "secret123"
        val started = CompletableDeferred<Unit>()
        mutationEngine.mergeInterceptor = { _, _, onProgress ->
            onProgress(
                PdfOperationProgress(
                    stage = PdfOperationStage.PROCESSING_PAGES,
                    completed = 1L,
                    total = 2L,
                    itemLabel = "Document 1 of 2",
                ),
            )
            started.complete(Unit)
            awaitCancellation()
        }

        val viewModel = createViewModel()
        viewModel.addDocuments(listOf(uriA, uriB))
        advanceUntilIdle()

        // Pre-unlock Beta.pdf and start merge
        viewModel.startMerge()
        advanceUntilIdle()

        val pwd = PdfPassword.from("secret123")
        viewModel.submitItemPassword(pwd)
        runCurrent()
        started.await()

        assertThat(viewModel.uiState.value.activeProgress).isNotNull()

        // Cancel active merge
        viewModel.cancelActiveOperation()
        advanceUntilIdle()

        val afterCancel = viewModel.uiState.value
        assertThat(afterCancel.activeProgress).isNull()
        assertThat(afterCancel.pendingExport).isNull()
        assertThat(afterCancel.snackbarMessage?.text).contains("cancelled")
        assertThat(pwd.asCharArrayCopy().all { it == '\u0000' }).isTrue()
    }

    @Test
    fun exportSaveCopy_surfacesWarningsAndRetainsPendingOnFailure() = runTest(mainDispatcherRule.dispatcher) {
        mutationEngine.mergeWarnings = listOf("Encryption was removed from one or more inputs.")
        val viewModel = createViewModel()
        viewModel.addDocuments(listOf(uriA, uriB))
        advanceUntilIdle()

        viewModel.startMerge()
        advanceUntilIdle()

        val pendingId = requireNotNull(viewModel.uiState.value.pendingExport).output.id
        stagingStore.exportFailureByPendingId[pendingId] = PdfError.DestinationWriteFailed

        val destUri = Uri.parse("content://com.quire.test/docs/Merged.pdf")
        safUriHelper.displayNames[destUri.toString()] = "Merged.pdf"
        viewModel.exportPendingToDestination(destUri)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.pendingExport?.exportError)
            .isEqualTo(PdfError.DestinationWriteFailed)
        assertThat(baseStagingStore.pending).containsKey(pendingId)

        // Retry succeeds and carries fidelity warnings into completion summary
        stagingStore.exportFailureByPendingId.remove(pendingId)
        viewModel.exportPendingToDestination(destUri)
        advanceUntilIdle()

        val success = viewModel.uiState.value.exportSuccess
        assertThat(success).isNotNull()
        assertThat(success?.fileName).isEqualTo("Merged.pdf")
        assertThat(success?.warnings).contains("Encryption was removed from one or more inputs.")
    }
}
