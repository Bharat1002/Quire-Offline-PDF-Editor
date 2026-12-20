package com.quire.pdf.core.ui.util

import java.util.Locale

private const val BYTES_PER_KB = 1_024L
private const val BYTES_PER_MB = BYTES_PER_KB * 1_024L
private const val BYTES_PER_GB = BYTES_PER_MB * 1_024L
private const val BYTES_PER_TB = BYTES_PER_GB * 1_024L

private const val MILLIS_PER_MINUTE = 60_000L
private const val MILLIS_PER_HOUR = 60L * MILLIS_PER_MINUTE
private const val MILLIS_PER_DAY = 24L * MILLIS_PER_HOUR
private const val MILLIS_PER_WEEK = 7L * MILLIS_PER_DAY
private const val MILLIS_PER_MONTH = 30L * MILLIS_PER_DAY
private const val MILLIS_PER_YEAR = 365L * MILLIS_PER_DAY

/**
 * Formats a byte size deterministically using binary (1024-based) units with
 * consistent one-decimal precision for kilobytes and larger.
 */
fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    return when {
        bytes < BYTES_PER_KB -> "$bytes B"
        bytes < BYTES_PER_MB -> String.format(Locale.US, "%.1f KB", bytes.toDouble() / BYTES_PER_KB)
        bytes < BYTES_PER_GB -> String.format(Locale.US, "%.1f MB", bytes.toDouble() / BYTES_PER_MB)
        bytes < BYTES_PER_TB -> String.format(Locale.US, "%.1f GB", bytes.toDouble() / BYTES_PER_GB)
        else -> String.format(Locale.US, "%.1f TB", bytes.toDouble() / BYTES_PER_TB)
    }
}

/**
 * Formats an epoch timestamp relative to [nowMs] into compact, deterministic human-readable text.
 */
fun formatRelativeTime(
    epochMs: Long,
    nowMs: Long = System.currentTimeMillis(),
): String {
    val diffMs = nowMs - epochMs
    if (diffMs < MILLIS_PER_MINUTE) {
        return "Just now"
    }
    return when {
        diffMs < MILLIS_PER_HOUR -> {
            val minutes = diffMs / MILLIS_PER_MINUTE
            if (minutes == 1L) "1 min ago" else "$minutes mins ago"
        }
        diffMs < MILLIS_PER_DAY -> {
            val hours = diffMs / MILLIS_PER_HOUR
            if (hours == 1L) "1 hr ago" else "$hours hrs ago"
        }
        diffMs < 2L * MILLIS_PER_DAY -> "Yesterday"
        diffMs < MILLIS_PER_WEEK -> {
            val days = diffMs / MILLIS_PER_DAY
            "$days days ago"
        }
        diffMs < MILLIS_PER_MONTH -> {
            val weeks = diffMs / MILLIS_PER_WEEK
            if (weeks == 1L) "1 wk ago" else "$weeks wks ago"
        }
        diffMs < MILLIS_PER_YEAR -> {
            val months = diffMs / MILLIS_PER_MONTH
            if (months == 1L) "1 mo ago" else "$months mos ago"
        }
        else -> {
            val years = diffMs / MILLIS_PER_YEAR
            if (years == 1L) "1 yr ago" else "$years yrs ago"
        }
    }
}

/**
 * Converts a 0-based internal page index into a 1-based UI page indicator (`12 / 48`).
 */
fun formatPageCounter(currentPageIndexZeroBased: Int, totalPages: Int): String {
    if (totalPages <= 0) return "0 / 0"
    val oneBased = (currentPageIndexZeroBased + 1).coerceIn(1, totalPages)
    return "$oneBased / $totalPages"
}
