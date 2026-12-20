package com.quire.pdf.core.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.ui.util.toUserMessage

/**
 * Recoverable error card that presents honest, privacy-safe failure copy alongside explicit
 * retry or alternate actions. Uses wrapping [FlowRow] buttons so 200% font scaling never clips.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecoverableErrorPanel(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Outlined.ErrorOutline,
    primaryActionLabel: String? = "Try again",
    onPrimaryAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 480.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 1.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    modifier = Modifier.size(56.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )

                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                val hasPrimary = !primaryActionLabel.isNullOrBlank() && onPrimaryAction != null
                val hasSecondary = !secondaryActionLabel.isNullOrBlank() && onSecondaryAction != null
                if (hasPrimary || hasSecondary) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                    ) {
                        if (hasSecondary) {
                            OutlinedButton(
                                onClick = onSecondaryAction!!,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(text = secondaryActionLabel!!)
                            }
                        }
                        if (hasPrimary) {
                            Button(
                                onClick = onPrimaryAction!!,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(text = primaryActionLabel!!)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Convenience overload mapping a typed [PdfError] directly via [PdfError.toUserMessage].
 */
@Composable
fun RecoverableErrorPanel(
    error: PdfError,
    modifier: Modifier = Modifier,
    title: String = "Couldn't complete action",
    icon: ImageVector = Icons.Outlined.ErrorOutline,
    primaryActionLabel: String? = "Try again",
    onPrimaryAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    RecoverableErrorPanel(
        title = title,
        message = error.toUserMessage(),
        modifier = modifier,
        icon = icon,
        primaryActionLabel = primaryActionLabel,
        onPrimaryAction = onPrimaryAction,
        secondaryActionLabel = secondaryActionLabel,
        onSecondaryAction = onSecondaryAction,
    )
}
