package com.quire.pdf.feature.tools.scanner

import android.net.Uri
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.RotationDegrees
import com.quire.pdf.core.testing.FakePdfMutationEngine
import com.quire.pdf.core.testing.FakeStagingAndPendingStore
import com.quire.pdf.core.testing.MainDispatcherRule
import com.quire.pdf.core.testing.TestQuireDispatchers
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DocumentScannerViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun captureAdjustReorderCreateAndExportRetainsPendingOnFailure() = runTest {
        val dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher)
        val processor = FakeScanProcessor(tempFolder.root)
        val mutationEngine = FakePdfMutationEngine()
        val stagingStore = FakeStagingAndPendingStore(tempFolder.root)
        val vm = DocumentScannerViewModel(processor, mutationEngine, stagingStore, dispatchers)

        // Capture page 1
        val raw1 = tempFolder.newFile("raw1.jpg")
        vm.onPhotoCaptured(raw1)
        assertThat(vm.uiState.value.stage).isEqualTo(ScanSessionStage.ADJUST_CORNERS)
        vm.selectFilter(ScanFilter.BW_CRISP)
        vm.rotateActiveCaptureCw()
        assertThat(vm.uiState.value.activeCapture?.rotation).isEqualTo(RotationDegrees.DEG_90)
        vm.confirmActiveCapture()
        advanceUntilIdle()

        assertThat(vm.uiState.value.stage).isEqualTo(ScanSessionStage.REVIEW_TRAY)
        assertThat(vm.uiState.value.scannedPages).hasSize(1)

        // Capture page 2 via external photo picker
        vm.openCaptureForNextPage()
        vm.onExternalPhotoPicked(Uri.parse("content://picker/photo2"))
        vm.confirmActiveCapture()
        advanceUntilIdle()
        assertThat(vm.uiState.value.scannedPages).hasSize(2)

        // Reorder pages
        val firstId = vm.uiState.value.scannedPages[0].id
        val secondId = vm.uiState.value.scannedPages[1].id
        vm.movePageEarlier(1)
        assertThat(vm.uiState.value.scannedPages.map { it.id }).containsExactly(secondId, firstId).inOrder()

        // Create PDF
        vm.buildScannedPdf("Receipts.pdf")
        advanceUntilIdle()
        assertThat(vm.uiState.value.pendingOutput).isNotNull()

        // Failed export retains pending output for retry (ADR-004)
        stagingStore.exportResultOverride = QuireResult.Failure(PdfError.DestinationWriteFailed)
        vm.exportPendingToUri(Uri.parse("content://dest/receipts.pdf"))
        advanceUntilIdle()
        assertThat(vm.uiState.value.exportError).isEqualTo(PdfError.DestinationWriteFailed)
        assertThat(vm.uiState.value.pendingOutput).isNotNull()

        // Retry succeeds and clears pending output
        stagingStore.exportResultOverride = null
        vm.exportPendingToUri(Uri.parse("content://dest/receipts.pdf"))
        advanceUntilIdle()
        assertThat(vm.uiState.value.savedDestinationUri).isEqualTo("content://dest/receipts.pdf")
        assertThat(vm.uiState.value.pendingOutput).isNull()

        // Capture errors surface cleanly through UI state
        vm.onCaptureError("Capture failed. Please try again.")
        assertThat(vm.uiState.value.error).isEqualTo(PdfError.Unknown("Capture failed. Please try again."))
        vm.clearError()
        assertThat(vm.uiState.value.error).isNull()
    }

    private class FakeScanProcessor(private val dir: File) : DocumentScanImageProcessor {
        private var counter = 0
        val deletedFiles = mutableListOf<File>()

        override suspend fun processScanToFile(
            sourceUri: Uri,
            corners: QuadCorners,
            filter: ScanFilter,
            rotation: RotationDegrees,
        ): File {
            val f = File(dir, "processed_${counter++}.jpg")
            f.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
            return f
        }

        override fun deleteScratchFiles(files: Collection<File>) {
            deletedFiles += files
            files.forEach { it.delete() }
        }
    }
}
