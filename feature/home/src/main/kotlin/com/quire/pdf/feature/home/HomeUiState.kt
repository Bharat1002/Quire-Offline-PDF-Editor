package com.quire.pdf.feature.home

import com.quire.pdf.core.common.UriAccess
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireRoute
import com.quire.pdf.core.model.RecentDocument

/**
 * Immutable UI state for [HomeScreen].
 */
data class HomeUiState(
    val searchQuery: String = "",
    val isSearchExpanded: Boolean = false,
    val favoritesOnly: Boolean = false,
    val recents: List<RecentDocument> = emptyList(),
    val isLoadingRecents: Boolean = true,
    val pendingOutputs: List<PendingPdfOutput> = emptyList(),
    val exportingPendingId: String? = null,
    val exportProgress: PdfOperationProgress? = null,
    val unavailableDocumentDialog: RecentDocument? = null,
)

/**
 * One-shot UI events emitted by [HomeViewModel].
 */
sealed interface HomeEvent {
    data class OpenViewer(
        val uriString: String,
        val initialPageIndex: Int,
    ) : HomeEvent

    data class ShowSnackbar(
        val message: String,
        val actionLabel: String? = null,
        val undoRemoveUri: String? = null,
    ) : HomeEvent
}

/**
 * Compact Quick Tools tile descriptor for the Home screen launcher strip.
 */
data class HomeQuickTool(
    val id: String,
    val label: String,
    val route: QuireRoute,
)

val DefaultHomeQuickTools: List<HomeQuickTool> = listOf(
    HomeQuickTool(id = "scan", label = "Scan Document", route = QuireRoute.DocumentScanner),
    HomeQuickTool(id = "images_to_pdf", label = "Images to PDF", route = QuireRoute.ImagesToPdf()),
    HomeQuickTool(id = "notes_to_pdf", label = "Notes to PDF", route = QuireRoute.TextToPdf),
    HomeQuickTool(id = "merge", label = "Merge", route = QuireRoute.MergePdfs),
    HomeQuickTool(id = "split", label = "Split", route = QuireRoute.SplitPdf()),
    HomeQuickTool(id = "compress", label = "Compress", route = QuireRoute.CompressPdf()),
    HomeQuickTool(id = "security", label = "Security", route = QuireRoute.SecurityTools()),
    HomeQuickTool(id = "watermark", label = "Watermark", route = QuireRoute.WatermarkTool()),
)

/**
 * Maps a live SAF [UriAccess] inspection result into a persisted [DocumentAccessState].
 */
fun UriAccess.toDocumentAccessState(): DocumentAccessState = when {
    !canRead -> DocumentAccessState.UNAVAILABLE
    hasPersistedReadGrant && hasPersistedWriteGrant && canWrite -> DocumentAccessState.PERSISTENT_READ_WRITE
    hasPersistedReadGrant -> DocumentAccessState.PERSISTENT_READ_ONLY
    isTemporaryGrant || canRead -> DocumentAccessState.TEMPORARY
    else -> DocumentAccessState.UNKNOWN
}
