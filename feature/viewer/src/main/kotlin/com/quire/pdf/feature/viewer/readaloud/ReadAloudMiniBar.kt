package com.quire.pdf.feature.viewer.readaloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import java.util.Locale

@Composable
fun ReadAloudMiniBar(
    state: ReadAloudUiState,
    onTogglePlayPause: () -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onCycleSpeed: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Read Aloud (Offline)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildSubtitle(state),
                        style = QuireMonoTextStyle.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(
                        onClick = onCycleSpeed,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        val speedLabel = String.format(Locale.US, "%.2gx", state.speechRate)
                        Text(text = speedLabel, style = QuireMonoTextStyle)
                    }

                    IconButton(
                        onClick = onPreviousPage,
                        enabled = state.currentPageIndex > 0,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SkipPrevious,
                            contentDescription = "Previous page",
                        )
                    }

                    if (state.status == ReadAloudStatus.INITIALIZING || state.status == ReadAloudStatus.EXTRACTING_TEXT) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(horizontal = 12.dp)
                                .size(24.dp),
                            strokeWidth = 2.5.dp,
                        )
                    } else {
                        IconButton(
                            onClick = onTogglePlayPause,
                            enabled = state.status != ReadAloudStatus.NO_OFFLINE_VOICE &&
                                state.status != ReadAloudStatus.UNAVAILABLE,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = if (state.isPlaying) {
                                    Icons.Outlined.Pause
                                } else {
                                    Icons.Outlined.PlayArrow
                                },
                                contentDescription = if (state.isPlaying) "Pause read aloud" else "Play read aloud",
                            )
                        }
                    }

                    IconButton(
                        onClick = onNextPage,
                        enabled = state.currentPageIndex + 1 < state.totalPages,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SkipNext,
                            contentDescription = "Next page",
                        )
                    }

                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Close read aloud",
                        )
                    }
                }
            }

            if (!state.message.isNullOrBlank()) {
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }
        }
    }
}

private fun buildSubtitle(state: ReadAloudUiState): String {
    val pageText = if (state.totalPages > 0) {
        "Page ${state.currentPageIndex + 1} / ${state.totalPages}"
    } else {
        "Preparing…"
    }
    val voice = state.voiceLabel?.takeIf { it.isNotBlank() }
    return if (voice != null) "$pageText • $voice" else pageText
}
