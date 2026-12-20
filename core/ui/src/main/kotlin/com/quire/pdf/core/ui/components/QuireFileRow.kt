package com.quire.pdf.core.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.RecentDocument
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.formatFileSize
import com.quire.pdf.core.ui.util.formatRelativeTime

/**
 * Maps [DocumentAccessState] to a concise status pill label when user awareness is useful,
 * or `null` for normal persistent read-write / unknown states to keep rows uncluttered.
 */
fun DocumentAccessState.toBadgeLabel(): String? = when (this) {
    DocumentAccessState.UNAVAILABLE -> "Unavailable"
    DocumentAccessState.TEMPORARY -> "Temporary"
    DocumentAccessState.PERSISTENT_READ_ONLY -> "Read-only"
    DocumentAccessState.PERSISTENT_READ_WRITE,
    DocumentAccessState.UNKNOWN,
    -> null
}

/**
 * Formats a compact tabular metadata string (size · pages · relative last-opened time)
 * with 1-based page numbers for UI display.
 */
fun buildFileMetadataSummary(
    document: RecentDocument,
    nowEpochMs: Long,
): String {
    val parts = buildList {
        document.fileSizeBytes?.let { add(formatFileSize(it)) }
        document.pageCount?.takeIf { it > 0 }?.let { total ->
            if (document.lastReadPageIndex > 0) {
                val oneBased = (document.lastReadPageIndex + 1).coerceIn(1, total)
                add("p. $oneBased/$total")
            } else {
                add(if (total == 1) "1 page" else "$total pages")
            }
        }
        add(formatRelativeTime(document.lastOpenedEpochMs, nowEpochMs))
    }
    return parts.joinToString(separator = " · ")
}

/**
 * Reusable accessible file list item for Recents, Favorites, and document pickers.
 * Features safe filename truncation, tabular monospace metadata, access-state badge,
 * a >=48dp favorite toggle, and an optional overflow menu slot.
 */
@Composable
fun QuireFileRow(
    document: RecentDocument,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
    thumbnailContent: (@Composable () -> Unit)? = null,
    overflowMenuContent: (@Composable () -> Unit)? = null,
    nowEpochMs: Long = remember { System.currentTimeMillis() },
) {
    val metadataText = remember(document, nowEpochMs) {
        buildFileMetadataSummary(document, nowEpochMs)
    }
    val badgeLabel = document.accessState.toBadgeLabel()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            modifier = Modifier
                .width(40.dp)
                .aspectRatio(A4_PAPER_ASPECT_RATIO),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.primary,
        ) {
            if (thumbnailContent != null) {
                Box(modifier = Modifier.fillMaxSize()) {
                    thumbnailContent()
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PictureAsPdf,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = document.displayName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Text(
                text = metadataText,
                style = QuireMonoTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (badgeLabel != null) {
                AccessStateBadge(
                    accessState = document.accessState,
                    label = badgeLabel,
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    imageVector = if (document.isFavorite) {
                        Icons.Filled.Star
                    } else {
                        Icons.Outlined.StarBorder
                    },
                    contentDescription = if (document.isFavorite) {
                        "Remove ${document.displayName} from favorites"
                    } else {
                        "Add ${document.displayName} to favorites"
                    },
                    tint = if (document.isFavorite) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            overflowMenuContent?.invoke()
        }
    }
}

@Composable
private fun AccessStateBadge(
    accessState: DocumentAccessState,
    label: String,
) {
    val containerColor = when (accessState) {
        DocumentAccessState.UNAVAILABLE -> MaterialTheme.colorScheme.errorContainer
        DocumentAccessState.TEMPORARY -> MaterialTheme.colorScheme.tertiaryContainer
        DocumentAccessState.PERSISTENT_READ_ONLY -> MaterialTheme.colorScheme.secondaryContainer
        DocumentAccessState.PERSISTENT_READ_WRITE,
        DocumentAccessState.UNKNOWN,
        -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when (accessState) {
        DocumentAccessState.UNAVAILABLE -> MaterialTheme.colorScheme.onErrorContainer
        DocumentAccessState.TEMPORARY -> MaterialTheme.colorScheme.onTertiaryContainer
        DocumentAccessState.PERSISTENT_READ_ONLY -> MaterialTheme.colorScheme.onSecondaryContainer
        DocumentAccessState.PERSISTENT_READ_WRITE,
        DocumentAccessState.UNKNOWN,
        -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
