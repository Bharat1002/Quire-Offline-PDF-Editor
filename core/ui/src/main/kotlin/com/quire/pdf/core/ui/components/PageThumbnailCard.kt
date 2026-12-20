package com.quire.pdf.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle

/** Standard ISO A-series paper aspect ratio (1 : sqrt(2) ~= 1 : 1.414). */
const val A4_PAPER_ASPECT_RATIO: Float = 1f / 1.4142135f

/** Normalizes any signed degree offset into `[0, 360)`. */
fun normalizeRotationDegrees(rotationDegrees: Int): Int = ((rotationDegrees % 360) + 360) % 360

/** Builds a single concise TalkBack description for a page thumbnail card (1-based page number). */
fun buildPageThumbnailContentDescription(
    pageIndexZeroBased: Int,
    isSelected: Boolean,
    rotationDegrees: Int,
): String {
    val pageNumber = (pageIndexZeroBased + 1).coerceAtLeast(1)
    val normalizedRotation = normalizeRotationDegrees(rotationDegrees)
    return buildString {
        append("Page ")
        append(pageNumber)
        if (normalizedRotation != 0) {
            append(", rotated ")
            append(normalizedRotation)
            append(" degrees")
        }
        if (isSelected) {
            append(", selected")
        }
    }
}

/**
 * Paper-ratio (`1 : 1.414`) PDF page thumbnail card for Page Organizer and navigation sheets.
 * Displays a 1-based tabular page pill, optional selection overlay, and optional rotation badge.
 */
@Composable
fun PageThumbnailCard(
    pageIndexZeroBased: Int,
    modifier: Modifier = Modifier,
    thumbnail: ImageBitmap? = null,
    isSelected: Boolean = false,
    rotationDegrees: Int = 0,
    onClick: (() -> Unit)? = null,
    contentDescription: String? = null,
) {
    val normalizedRotation = normalizeRotationDegrees(rotationDegrees)
    val oneBasedPage = (pageIndexZeroBased + 1).coerceAtLeast(1)
    val resolvedDescription = contentDescription ?: buildPageThumbnailContentDescription(
        pageIndexZeroBased = pageIndexZeroBased,
        isSelected = isSelected,
        rotationDegrees = normalizedRotation,
    )

    val border = if (isSelected) {
        BorderStroke(2.dp, MaterialTheme.colorScheme.tertiary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }

    val cardModifier = modifier
        .semantics(mergeDescendants = true) {
            this.contentDescription = resolvedDescription
            this.selected = isSelected
        }
        .let { base ->
            if (onClick != null) {
                base.clickable(role = Role.Button, onClick = onClick)
            } else {
                base
            }
        }

    Surface(
        modifier = cardModifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = border,
        tonalElevation = if (isSelected) 2.dp else 0.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(A4_PAPER_ASPECT_RATIO),
        ) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(6.dp)
                        .graphicsLayer {
                            rotationZ = normalizedRotation.toFloat()
                        },
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.size(28.dp),
                    )
                }
            }

            if (isSelected) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f)),
                )
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            if (normalizedRotation != 0) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = "${normalizedRotation}°",
                        style = QuireMonoTextStyle,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp),
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.88f),
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            ) {
                Text(
                    text = oneBasedPage.toString(),
                    style = QuireMonoTextStyle,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
        }
    }
}
