package com.quire.pdf.core.pdfengine.reader

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SearchBoundsConverterTest {

    @Test
    fun normalizeRect_interiorCoordinates_normalizesAccurately() {
        val rect = SearchBoundsConverter.normalizeRect(
            left = 100f,
            top = 200f,
            right = 300f,
            bottom = 400f,
            pageWidth = 400f,
            pageHeight = 800f,
        )

        assertThat(rect).isNotNull()
        assertThat(rect!!.left).isWithin(0.0001f).of(0.25f)
        assertThat(rect.top).isWithin(0.0001f).of(0.25f)
        assertThat(rect.right).isWithin(0.0001f).of(0.75f)
        assertThat(rect.bottom).isWithin(0.0001f).of(0.50f)
    }

    @Test
    fun normalizeRect_outOfRangeCoordinates_clampsToUnitSquare() {
        val rect = SearchBoundsConverter.normalizeRect(
            left = -50f,
            top = -20f,
            right = 700f,
            bottom = 1200f,
            pageWidth = 595f,
            pageHeight = 842f,
        )

        assertThat(rect).isNotNull()
        assertThat(rect!!.left).isEqualTo(0f)
        assertThat(rect.top).isEqualTo(0f)
        assertThat(rect.right).isEqualTo(1f)
        assertThat(rect.bottom).isEqualTo(1f)
    }

    @Test
    fun normalizeRect_invertedCoordinates_ordersMinAndMaxBeforeNormalizing() {
        val rect = SearchBoundsConverter.normalizeRect(
            left = 300f,
            top = 500f,
            right = 100f,
            bottom = 100f,
            pageWidth = 400f,
            pageHeight = 1000f,
        )

        assertThat(rect).isNotNull()
        assertThat(rect!!.left).isWithin(0.0001f).of(0.25f)
        assertThat(rect.right).isWithin(0.0001f).of(0.75f)
        assertThat(rect.top).isWithin(0.0001f).of(0.10f)
        assertThat(rect.bottom).isWithin(0.0001f).of(0.50f)
    }

    @Test
    fun normalizeRect_invalidPageSizeOrNonFiniteCoords_returnsNull() {
        assertThat(SearchBoundsConverter.normalizeRect(0f, 0f, 10f, 10f, 0f, 100f)).isNull()
        assertThat(SearchBoundsConverter.normalizeRect(0f, 0f, 10f, 10f, 100f, -5f)).isNull()
        assertThat(SearchBoundsConverter.normalizeRect(0f, 0f, 10f, 10f, Float.NaN, 100f)).isNull()
        assertThat(SearchBoundsConverter.normalizeRect(Float.NaN, 0f, 10f, 10f, 100f, 100f)).isNull()
        assertThat(SearchBoundsConverter.normalizeRect(0f, Float.POSITIVE_INFINITY, 10f, 10f, 100f, 100f)).isNull()
    }

    @Test
    fun fromRawRects_skipsNonFiniteEntriesAndPreservesValidOrder() {
        val rects = listOf(
            RawRectF(0f, 0f, 50f, 100f),
            RawRectF(Float.NaN, 0f, 50f, 100f),
            RawRectF(100f, 200f, 250f, 450f),
        )

        val normalized = SearchBoundsConverter.fromRawRects(rects, pageWidth = 200, pageHeight = 400)

        assertThat(normalized).hasSize(2)
        assertThat(normalized[0].left).isEqualTo(0f)
        assertThat(normalized[0].right).isWithin(0.0001f).of(0.25f)
        assertThat(normalized[0].bottom).isWithin(0.0001f).of(0.25f)
        assertThat(normalized[1].left).isWithin(0.0001f).of(0.5f)
        assertThat(normalized[1].top).isWithin(0.0001f).of(0.5f)
        assertThat(normalized[1].right).isEqualTo(1f)
        assertThat(normalized[1].bottom).isEqualTo(1f)
    }

    @Test
    fun fromRawRects_invalidPageDimensions_returnsEmpty() {
        val rects = listOf(RawRectF(0f, 0f, 10f, 10f))
        assertThat(SearchBoundsConverter.fromRawRects(rects, pageWidth = 0, pageHeight = 100)).isEmpty()
        assertThat(SearchBoundsConverter.fromRawRects(rects, pageWidth = 100, pageHeight = -1)).isEmpty()
    }
}
