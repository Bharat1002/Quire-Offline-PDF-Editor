package com.quire.pdf.core.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.toStageLabel
import kotlin.math.roundToInt

/**
 * Reusable inline progress panel reflecting an honest [PdfOperationProgress] snapshot:
 * renders a determinate [LinearProgressIndicator] when [PdfOperationProgress.fraction] is known,
 * and an honest indeterminate indicator when it is `null`.
 */
@Composable
fun OperationProgressPanel(
    progress: PdfOperationProgress,
    title: String,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
) {
    val stageLabel = progress.stage.toStageLabel()
    val fraction = progress.fraction

    Surface(
        modifier = modifier.widthIn(max = 480.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            OperationProgressBody(
                stageLabel = stageLabel,
                itemLabel = progress.itemLabel,
                fraction = fraction,
            )

            if (onCancel != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(text = "Cancel")
                    }
                }
            }
        }
    }
}

/**
 * Modal progress dialog for blocking PDF operations (spooling, merging, splitting, exporting).
 * Prevents accidental dismissal outside the dialog so long operations are cancelled explicitly.
 */
@Composable
fun OperationProgressDialog(
    progress: PdfOperationProgress,
    title: String,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
) {
    val stageLabel = progress.stage.toStageLabel()
    val fraction = progress.fraction

    AlertDialog(
        onDismissRequest = { /* Explicit cancel only to prevent orphaned work */ },
        modifier = modifier,
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            OperationProgressBody(
                stageLabel = stageLabel,
                itemLabel = progress.itemLabel,
                fraction = fraction,
            )
        },
        confirmButton = {
            if (onCancel != null) {
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = "Cancel")
                }
            }
        },
    )
}

@Composable
private fun OperationProgressBody(
    stageLabel: String,
    itemLabel: String?,
    fraction: Float?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
            },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stageLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (fraction != null) {
                Text(
                    text = "${(fraction * 100f).roundToInt()}%",
                    style = QuireMonoTextStyle,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (!itemLabel.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = itemLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
