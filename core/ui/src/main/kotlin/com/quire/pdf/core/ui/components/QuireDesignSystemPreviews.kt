package com.quire.pdf.core.ui.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.RecentDocument
import com.quire.pdf.core.model.ThemeMode
import com.quire.pdf.core.ui.theme.QuireTheme

private val sampleNowMs = 1_760_000_000_000L

private val sampleDocument = RecentDocument(
    uriString = "content://sample/document/1",
    displayName = "Q4_Field_Notes_and_Architecture_Specification_Final.pdf",
    fileSizeBytes = 3_565_158L,
    pageCount = 48,
    lastReadPageIndex = 11,
    lastOpenedEpochMs = sampleNowMs - 2 * 60 * 60 * 1000L,
    isFavorite = true,
    accessState = DocumentAccessState.PERSISTENT_READ_ONLY,
)

@Composable
private fun DesignSystemGalleryContent() {
    Surface {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            QuireFileRow(
                document = sampleDocument,
                onClick = {},
                onToggleFavorite = {},
                nowEpochMs = sampleNowMs,
            )
            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PageThumbnailCard(
                    pageIndexZeroBased = 0,
                    isSelected = true,
                    rotationDegrees = 90,
                    onClick = {},
                    modifier = Modifier.width(120.dp),
                )
                PageThumbnailCard(
                    pageIndexZeroBased = 11,
                    isSelected = false,
                    rotationDegrees = 0,
                    onClick = {},
                    modifier = Modifier.width(120.dp),
                )
            }
            OperationProgressPanel(
                progress = PdfOperationProgress(
                    stage = PdfOperationStage.PROCESSING_PAGES,
                    completed = 12,
                    total = 48,
                    itemLabel = "Page 12 of 48",
                ),
                title = "Merging PDFs",
                onCancel = {},
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            RecoverableErrorPanel(
                error = PdfError.DestinationWriteFailed,
                onPrimaryAction = {},
                secondaryActionLabel = "Discard",
                onSecondaryAction = {},
            )
            QuireEmptyState(
                icon = Icons.Outlined.FolderOpen,
                title = "No recent PDFs yet",
                description = "Open a PDF from your device to read, annotate, or organize completely offline.",
                primaryActionLabel = "Open PDF",
                onPrimaryAction = {},
            )
        }
    }
}

@Preview(name = "Light — Brand Palette", showBackground = true)
@Composable
private fun QuireGalleryLightPreview() {
    QuireTheme(themeMode = ThemeMode.LIGHT, useDynamicColor = false) {
        DesignSystemGalleryContent()
    }
}

@Preview(
    name = "Dark — Brand Palette",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun QuireGalleryDarkPreview() {
    QuireTheme(themeMode = ThemeMode.DARK, useDynamicColor = false) {
        DesignSystemGalleryContent()
    }
}

@Preview(name = "Large Font (1.5x)", showBackground = true, fontScale = 1.5f)
@Composable
private fun QuireGalleryLargeFontPreview() {
    QuireTheme(themeMode = ThemeMode.LIGHT, useDynamicColor = false) {
        DesignSystemGalleryContent()
    }
}

@Preview(name = "Tablet Width (840dp)", showBackground = true, widthDp = 840)
@Composable
private fun QuireGalleryTabletPreview() {
    QuireTheme(themeMode = ThemeMode.LIGHT, useDynamicColor = false) {
        DesignSystemGalleryContent()
    }
}
