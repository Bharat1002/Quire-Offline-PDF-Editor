package com.quire.pdf.feature.tools.utilities

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PdfDocumentInfo
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfFormSupport
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.testing.FakePdfReadEngine
import com.quire.pdf.core.testing.FakePdfReadSession
import com.quire.pdf.core.testing.FakeSafUriHelper
import com.quire.pdf.core.testing.FakeStagingAndPendingStore
import com.quire.pdf.core.testing.MainDispatcherRule
import com.quire.pdf.core.testing.TestQuireDispatchers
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
class SecurityToolsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var sourceResolver: TestPdfSourceResolver
    private lateinit var readEngine: FakePdfReadEngine
    private lateinit var mutationEngine: RecordingPdfMutationEngine
    private lateinit var stagingStore: FakeStagingAndPendingStore
    private lateinit var safUriHelper: FakeSafUriHelper
    private lateinit var dispatchers: TestQuireDispatchers

    private val sourceUri = "content://com.quire.test/documents/contract.pdf"
    private val exportUri = "content://com.quire.test/documents/contract_out.pdf"

    @Before
    fun setUp() {
        sourceResolver = TestPdfSourceResolver()
        readEngine = FakePdfReadEngine()
        mutationEngine = RecordingPdfMutationEngine()
        stagingStore = FakeStagingAndPendingStore(tempFolder.newFolder("staging"))
        safUriHelper = FakeSafUriHelper().apply {
            displayNames[sourceUri] = "Contract.pdf"
            fileSizes[sourceUri] = 250_000L
        }
        dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher)
    }

    private fun createViewModel(initialUri: String? = sourceUri): SecurityToolsViewModel =
        SecurityToolsViewModel(
            sourceResolver = sourceResolver,
            readEngine = readEngine,
            mutationEngine = mutationEngine,
            stagingStore = stagingStore,
            safUriHelper = safUriHelper,
            dispatchers = dispatchers,
            initialUriString = initialUri,
        )

    @Test
    fun sourceInspection_populatesMetadataFieldsAndClosesHandles() =
        runTest(mainDispatcherRule.dispatcher) {
            val session = FakePdfReadSession(
                info = PdfDocumentInfo(
                    pageCount = 8,
                    isPasswordProtected = false,
                    supportsTextSearch = true,
                    supportsTextSelection = true,
                    formSupport = PdfFormSupport.NONE,
                    title = "Q4 Board Deck",
                    author = "Ada Lovelace",
                    subject = "Financial Summary",
                    keywords = "board, q4",
                    creator = "Quire Writer",
                    producer = "PDFBox 2.0",
                ),
            )
            readEngine.nextOpenResult = QuireResult.Success(session)

            val viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                val state = expectMostRecentItem()
                assertThat(state.pageCount).isEqualTo(8)
                assertThat(state.isPasswordProtected).isFalse()
                assertThat(state.metadata.title).isEqualTo("Q4 Board Deck")
                assertThat(state.metadata.author).isEqualTo("Ada Lovelace")
                assertThat(state.metadata.creator).isEqualTo("Quire Writer")
                assertThat(state.metadata.producer).isEqualTo("PDFBox 2.0")
                assertThat(state.metadata.hasAnyField).isTrue()
                assertThat(session.closed).isTrue()
                assertThat(sourceResolver.createdSources.all { it.closed }).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun encryptedSourceInspection_autoSelectsUnlockTabAndFlagsLockedMetadata() =
        runTest(mainDispatcherRule.dispatcher) {
            readEngine.requiredPassword = "vault"

            val viewModel = createViewModel()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.isPasswordProtected).isTrue()
            assertThat(state.isMetadataLocked).isTrue()
            assertThat(state.selectedTab).isEqualTo(SecurityToolTab.UNLOCK)
            assertThat(state.error).isNull()
            assertThat(sourceResolver.createdSources.all { it.closed }).isTrue()
        }

    @Test
    fun protectPdf_passwordMismatch_setsValidationErrorAndClearsSecretsWithoutCallingEngine() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = createViewModel()
            advanceUntilIdle()

            val userPwd = PdfPassword.from("Secret123!")
            val confirmPwd = PdfPassword.from("Different456!")

            viewModel.protectPdf(userPassword = userPwd, confirmPassword = confirmPwd)
            advanceUntilIdle()

            assertThat(mutationEngine.encryptCallCount).isEqualTo(0)
            assertThat(viewModel.uiState.value.validationError).isEqualTo("Passwords do not match.")
            assertThat(userPwd.isZeroed()).isTrue()
            assertThat(confirmPwd.isZeroed()).isTrue()
        }

    @Test
    fun protectPdf_success_passesAdvisoryFlagsAndClearsAllSecrets() =
        runTest(mainDispatcherRule.dispatcher) {
            val staged = PendingPdfOutput(
                id = "pending-enc-1",
                suggestedFileName = "Contract_protected.pdf",
                byteSize = 260_000L,
                pageCount = 5,
                createdEpochMs = 1_700_000_000_000L,
                operationLabel = "Encrypt PDF (AES-256)",
            )
            mutationEngine.encryptHandler = { _, _, _, _ ->
                stagingStore.pending[staged.id] = staged
                QuireResult.Success(staged)
            }

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.setAllowPrinting(false)
            viewModel.setAllowCopyingText(false)

            val userPwd = PdfPassword.from("StrongPass#2026")
            val confirmPwd = PdfPassword.from("StrongPass#2026")
            val existingPwd = PdfPassword.from("OldPass")

            viewModel.protectPdf(
                userPassword = userPwd,
                confirmPassword = confirmPwd,
                existingPassword = existingPwd,
            )
            advanceUntilIdle()

            assertThat(mutationEngine.encryptCallCount).isEqualTo(1)
            assertThat(mutationEngine.lastCapturedUserPassword).isEqualTo("StrongPass#2026")
            assertThat(mutationEngine.lastCapturedOwnerPassword).isEqualTo("StrongPass#2026")
            assertThat(mutationEngine.lastEncryptionConfig?.allowPrinting).isFalse()
            assertThat(mutationEngine.lastEncryptionConfig?.allowCopyingText).isFalse()

            // Every secret wrapper MUST be zeroed after completion
            assertThat(userPwd.isZeroed()).isTrue()
            assertThat(confirmPwd.isZeroed()).isTrue()
            assertThat(existingPwd.isZeroed()).isTrue()
            assertThat(mutationEngine.lastEncryptionConfig?.ownerPassword?.isZeroed()).isTrue()

            assertThat(viewModel.uiState.value.pendingOutput?.id).isEqualTo(staged.id)
        }

    @Test
    fun protectPdf_engineFailure_stillClearsAllSecrets() =
        runTest(mainDispatcherRule.dispatcher) {
            mutationEngine.encryptHandler = { _, _, _, _ ->
                QuireResult.Failure(PdfError.CorruptedDocument("damaged xref"))
            }

            val viewModel = createViewModel()
            advanceUntilIdle()

            val userPwd = PdfPassword.from("TopSecret#99")
            val confirmPwd = PdfPassword.from("TopSecret#99")

            viewModel.protectPdf(userPassword = userPwd, confirmPassword = confirmPwd)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.error).isInstanceOf(PdfError.CorruptedDocument::class.java)
            assertThat(userPwd.isZeroed()).isTrue()
            assertThat(confirmPwd.isZeroed()).isTrue()
            assertThat(mutationEngine.lastEncryptionConfig?.ownerPassword?.isZeroed()).isTrue()
        }

    @Test
    fun unlockPdf_wrongPasswordRetryThenCorrectPassword_clearsSecretsAndStagesUnlockedCopy() =
        runTest(mainDispatcherRule.dispatcher) {
            val unlocked = PendingPdfOutput(
                id = "pending-unlock-1",
                suggestedFileName = "Contract_unlocked.pdf",
                byteSize = 240_000L,
                pageCount = 5,
                createdEpochMs = 1_700_000_000_000L,
                operationLabel = "Decrypt PDF",
            )
            mutationEngine.decryptHandler = { _, pwd, _ ->
                if (pwd.asStringUnsafe() != "correct-pass") {
                    QuireResult.Failure(PdfError.InvalidPassword)
                } else {
                    stagingStore.pending[unlocked.id] = unlocked
                    QuireResult.Success(unlocked)
                }
            }

            val viewModel = createViewModel()
            advanceUntilIdle()

            // First attempt with wrong password
            val wrongPwd = PdfPassword.from("wrong-pass")
            viewModel.unlockPdf(wrongPwd)
            advanceUntilIdle()

            assertThat(wrongPwd.isZeroed()).isTrue()
            assertThat(viewModel.uiState.value.unlockError).isEqualTo(PdfError.InvalidPassword)
            assertThat(viewModel.uiState.value.pendingOutput).isNull()

            // Retry with correct password
            val rightPwd = PdfPassword.from("correct-pass")
            viewModel.unlockPdf(rightPwd)
            advanceUntilIdle()

            assertThat(rightPwd.isZeroed()).isTrue()
            assertThat(viewModel.uiState.value.unlockError).isNull()
            assertThat(viewModel.uiState.value.pendingOutput?.id).isEqualTo(unlocked.id)
        }

    @Test
    fun stripMetadata_stagesExportsAndDiscardsCleanly() =
        runTest(mainDispatcherRule.dispatcher) {
            val cleaned = PendingPdfOutput(
                id = "pending-clean-1",
                suggestedFileName = "Contract_cleaned.pdf",
                byteSize = 245_000L,
                pageCount = 5,
                createdEpochMs = 1_700_000_000_000L,
                operationLabel = "Strip Metadata",
                warnings = listOf("Clears Info and XMP metadata; does not guarantee removal of comments or attachments."),
            )
            mutationEngine.stripMetadataHandler = { _, _, _ ->
                stagingStore.pending[cleaned.id] = cleaned
                QuireResult.Success(cleaned, warnings = cleaned.warnings)
            }

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.stripMetadata()
            advanceUntilIdle()

            assertThat(mutationEngine.stripMetadataCallCount).isEqualTo(1)
            assertThat(viewModel.uiState.value.pendingOutput?.id).isEqualTo(cleaned.id)
            assertThat(viewModel.uiState.value.pendingWarnings).isNotEmpty()

            // Export copy
            viewModel.exportPendingToUri(exportUri)
            advanceUntilIdle()

            assertThat(stagingStore.pending).doesNotContainKey(cleaned.id)
            assertThat(viewModel.uiState.value.exportedBytes).isEqualTo(245_000L)
            assertThat(viewModel.uiState.value.pendingOutput).isNull()
        }

    @Test
    fun passwordStrengthEvaluator_classifiesEmptyWeakFairAndStrong() {
        assertThat(evaluatePasswordStrength("")).isEqualTo(PasswordStrength.EMPTY)
        assertThat(evaluatePasswordStrength("12345")).isEqualTo(PasswordStrength.WEAK)
        assertThat(evaluatePasswordStrength("password123")).isEqualTo(PasswordStrength.FAIR)
        assertThat(evaluatePasswordStrength("C0mpl3x!Passphrase")).isEqualTo(PasswordStrength.STRONG)
    }
}
