package com.quire.pdf.feature.viewer.reader

import android.graphics.Bitmap
import com.quire.pdf.core.model.PdfBookmark
import com.quire.pdf.core.model.PdfDocumentInfo
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOutlineItem
import com.quire.pdf.core.model.PdfPageInfo
import com.quire.pdf.core.model.PdfSearchMatch
import com.quire.pdf.core.model.ReadingMode

/**
 * Load lifecycle state for a single PDF document open in the reader.
 */
sealed interface DocumentLoadState {
    data class Loading(
        val progress: PdfOperationProgress? = null,
    ) : DocumentLoadState

    data class PasswordPrompt(
        val documentName: String? = null,
        val errorMessage: String? = null,
        val isSubmitting: Boolean = false,
    ) : DocumentLoadState

    data class Ready(
        val info: PdfDocumentInfo,
    ) : DocumentLoadState

    data class Error(
        val error: PdfError,
        val canRetry: Boolean = true,
    ) : DocumentLoadState
}

/**
 * A search match paired with its 0-based index across the full document match list so pages can
 * distinguish the active match from secondary matches on the same page.
 */
data class IndexedSearchMatch(
    val globalIndex: Int,
    val match: PdfSearchMatch,
)

/**
 * Local in-document text search state.
 */
data class SearchUiState(
    val isOpen: Boolean = false,
    val query: String = "",
    val isSearching: Boolean = false,
    val isSearchSupported: Boolean = true,
    val matches: List<PdfSearchMatch> = emptyList(),
    val matchesByPage: Map<Int, List<IndexedSearchMatch>> = emptyMap(),
    /** 0-based index into [matches], or `-1` when there are no matches. */
    val activeMatchIndex: Int = -1,
    val errorMessage: String? = null,
) {
    val totalMatches: Int
        get() = matches.size

    val activeMatch: PdfSearchMatch?
        get() = matches.getOrNull(activeMatchIndex)

    /** 1-based tabular counter (`3 / 14`) for UI display. */
    val matchCounterLabel: String
        get() = if (matches.isEmpty() || activeMatchIndex !in matches.indices) {
            "0 / 0"
        } else {
            "${activeMatchIndex + 1} / ${matches.size}"
        }
}

enum class OutlineSheetTab {
    OUTLINE,
    BOOKMARKS,
}

/**
 * Outline (Table of Contents) and Bookmarks modal bottom sheet state.
 */
data class OutlineUiState(
    val isSheetVisible: Boolean = false,
    val selectedTab: OutlineSheetTab = OutlineSheetTab.OUTLINE,
    val isLoadingOutline: Boolean = false,
    val outlineLoaded: Boolean = false,
    val outlineItems: List<PdfOutlineItem> = emptyList(),
    val outlineError: PdfError? = null,
)

/**
 * One-shot navigation request instructing the reader viewport to scroll directly to [pageIndex].
 */
data class JumpNavigationEvent(
    val pageIndex: Int,
    val token: Long,
)

/**
 * Complete UI state for [ViewerReaderPane] and the enclosing `ViewerScreen` shell.
 *
 * Page indices are 0-based throughout this state; convert to 1-based strictly at UI display boundaries.
 */
data class ViewerReaderUiState(
    val uriString: String,
    val displayName: String = "",
    val loadState: DocumentLoadState = DocumentLoadState.Loading(),
    val pageCount: Int = 0,
    /** 0-based active reading page index. */
    val currentPageIndex: Int = 0,
    val pageInfos: Map<Int, PdfPageInfo> = emptyMap(),
    /** Active visible/prefetch page bitmaps backed by [PageBitmapCache]. */
    val renderedPages: Map<Int, Bitmap> = emptyMap(),
    val loadingPageIndices: Set<Int> = emptySet(),
    val readingMode: ReadingMode = ReadingMode.STANDARD,
    val isImmersive: Boolean = false,
    val keepScreenOn: Boolean = false,
    val zoomScale: Float = 1f,
    val isJumpToPageDialogVisible: Boolean = false,
    val bookmarks: List<PdfBookmark> = emptyList(),
    val search: SearchUiState = SearchUiState(),
    val outline: OutlineUiState = OutlineUiState(),
    val jumpNavigation: JumpNavigationEvent? = null,
) {
    val isReady: Boolean
        get() = loadState is DocumentLoadState.Ready

    val documentInfo: PdfDocumentInfo?
        get() = (loadState as? DocumentLoadState.Ready)?.info

    val isCurrentPageBookmarked: Boolean
        get() = bookmarks.any { it.pageIndex == currentPageIndex }
}
