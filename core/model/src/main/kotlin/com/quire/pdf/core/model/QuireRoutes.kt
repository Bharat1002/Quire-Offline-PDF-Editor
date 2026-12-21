package com.quire.pdf.core.model

import kotlinx.serialization.Serializable

/** Type-safe navigation routes wired exclusively in :app. */
sealed interface QuireRoute {
    @Serializable data object Home : QuireRoute
    @Serializable data object Settings : QuireRoute
    @Serializable data class Viewer(
        val uriString: String,
        val initialPageIndex: Int = 0,
    ) : QuireRoute
    @Serializable data class ImagesToPdf(
        val initialImageUris: List<String> = emptyList(),
    ) : QuireRoute
    @Serializable data object TextToPdf : QuireRoute
    @Serializable data class PageOrganizer(val uriString: String) : QuireRoute
    @Serializable data object MergePdfs : QuireRoute
    @Serializable data class SplitPdf(val uriString: String? = null) : QuireRoute
    @Serializable data class CompressPdf(val uriString: String? = null) : QuireRoute
    @Serializable data class SecurityTools(val uriString: String? = null) : QuireRoute
    @Serializable data class WatermarkTool(val uriString: String? = null) : QuireRoute
    @Serializable data object DocumentScanner : QuireRoute
}
