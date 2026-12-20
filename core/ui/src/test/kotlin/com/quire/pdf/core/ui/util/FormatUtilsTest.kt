package com.quire.pdf.core.ui.util

import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.DocumentAccessState
import com.quire.pdf.core.model.RecentDocument
import com.quire.pdf.core.ui.components.buildFileMetadataSummary
import com.quire.pdf.core.ui.components.buildPageThumbnailContentDescription
import com.quire.pdf.core.ui.components.normalizeRotationDegrees
import org.junit.Test

class FormatUtilsTest {

    @Test
    fun formatFileSize_handlesAllByteRangesDeterministically() {
        assertThat(formatFileSize(-10L)).isEqualTo("0 B")
        assertThat(formatFileSize(0L)).isEqualTo("0 B")
        assertThat(formatFileSize(512L)).isEqualTo("512 B")
        assertThat(formatFileSize(1_024L)).isEqualTo("1.0 KB")
        assertThat(formatFileSize(1_536L)).isEqualTo("1.5 KB")
        assertThat(formatFileSize(1_048_576L)).isEqualTo("1.0 MB")
        assertThat(formatFileSize(3_565_158L)).isEqualTo("3.4 MB")
        assertThat(formatFileSize(1_073_741_824L)).isEqualTo("1.0 GB")
        assertThat(formatFileSize(1_099_511_627_776L)).isEqualTo("1.0 TB")
    }

    @Test
    fun formatRelativeTime_handlesPastPresentAndFutureTimestamps() {
        val now = 1_760_000_000_000L
        val min = 60_000L
        val hr = 60L * min
        val day = 24L * hr

        assertThat(formatRelativeTime(now + 10_000L, now)).isEqualTo("Just now")
        assertThat(formatRelativeTime(now, now)).isEqualTo("Just now")
        assertThat(formatRelativeTime(now - 30_000L, now)).isEqualTo("Just now")
        assertThat(formatRelativeTime(now - min, now)).isEqualTo("1 min ago")
        assertThat(formatRelativeTime(now - 15 * min, now)).isEqualTo("15 mins ago")
        assertThat(formatRelativeTime(now - hr, now)).isEqualTo("1 hr ago")
        assertThat(formatRelativeTime(now - 5 * hr, now)).isEqualTo("5 hrs ago")
        assertThat(formatRelativeTime(now - day, now)).isEqualTo("Yesterday")
        assertThat(formatRelativeTime(now - 3 * day, now)).isEqualTo("3 days ago")
        assertThat(formatRelativeTime(now - 7 * day, now)).isEqualTo("1 wk ago")
        assertThat(formatRelativeTime(now - 21 * day, now)).isEqualTo("3 wks ago")
        assertThat(formatRelativeTime(now - 35 * day, now)).isEqualTo("1 mo ago")
        assertThat(formatRelativeTime(now - 120 * day, now)).isEqualTo("4 mos ago")
        assertThat(formatRelativeTime(now - 365 * day, now)).isEqualTo("1 yr ago")
        assertThat(formatRelativeTime(now - 800 * day, now)).isEqualTo("2 yrs ago")
    }

    @Test
    fun formatPageCounter_convertsZeroBasedIndexToOneBasedDisplay() {
        assertThat(formatPageCounter(0, 48)).isEqualTo("1 / 48")
        assertThat(formatPageCounter(11, 48)).isEqualTo("12 / 48")
        assertThat(formatPageCounter(99, 48)).isEqualTo("48 / 48")
        assertThat(formatPageCounter(-5, 48)).isEqualTo("1 / 48")
        assertThat(formatPageCounter(0, 0)).isEqualTo("0 / 0")
    }

    @Test
    fun fileRowAndThumbnailHelpers_convertZeroBasedPagesToOneBased() {
        val now = 1_760_000_000_000L
        val doc = RecentDocument(
            uriString = "content://example/1",
            displayName = "Manual.pdf",
            fileSizeBytes = 2L * 1024L * 1024L,
            pageCount = 24,
            lastReadPageIndex = 4,
            lastOpenedEpochMs = now - 2 * 60 * 60 * 1000L,
            isFavorite = false,
            accessState = DocumentAccessState.PERSISTENT_READ_WRITE,
        )

        assertThat(buildFileMetadataSummary(doc, now)).isEqualTo("2.0 MB · p. 5/24 · 2 hrs ago")
        assertThat(normalizeRotationDegrees(-90)).isEqualTo(270)
        assertThat(normalizeRotationDegrees(450)).isEqualTo(90)
        assertThat(
            buildPageThumbnailContentDescription(
                pageIndexZeroBased = 0,
                isSelected = true,
                rotationDegrees = 90,
            ),
        ).isEqualTo("Page 1, rotated 90 degrees, selected")
    }
}
