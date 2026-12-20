package com.quire.pdf.core.pdfengine.mutation

import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.QuireResult
import org.junit.Test

class DefaultPageRangeParserTest {

    private val parser = DefaultPageRangeParser()

    @Test
    fun parse_singleRangesAndIndividualPages_returnsZeroBasedIndices() {
        val result = parser.parse("1-3, 5, 8-12", totalPages = 15)
        assertThat(result).isEqualTo(
            QuireResult.Success(listOf(0, 1, 2, 4, 7, 8, 9, 10, 11)),
        )
    }

    @Test
    fun parse_singlePageRangeAndWhitespace_succeeds() {
        val result = parser.parse("  4 - 4 ,  1  ", totalPages = 6)
        assertThat(result).isEqualTo(QuireResult.Success(listOf(3, 0)))
    }

    @Test
    fun parse_emptyOrBlankExpression_returnsInvalidPageRange() {
        for (expr in listOf("", "   ", "\t")) {
            val result = parser.parse(expr, totalPages = 5)
            assertThat(result).isInstanceOf(QuireResult.Failure::class.java)
            assertThat((result as QuireResult.Failure).error)
                .isEqualTo(PdfError.InvalidPageRange(expr, 5))
        }
    }

    @Test
    fun parse_zeroOrNegativeTotalPages_returnsInvalidPageRange() {
        assertThat(parser.parse("1", totalPages = 0))
            .isEqualTo(QuireResult.Failure(PdfError.InvalidPageRange("1", 0)))
        assertThat(parser.parse("1", totalPages = -3))
            .isEqualTo(QuireResult.Failure(PdfError.InvalidPageRange("1", -3)))
    }

    @Test
    fun parse_invertedRange_returnsInvalidPageRange() {
        val result = parser.parse("5-2", totalPages = 10)
        assertThat(result).isEqualTo(QuireResult.Failure(PdfError.InvalidPageRange("5-2", 10)))
    }

    @Test
    fun parse_outOfBoundsAndZeroOrNegativePages_returnsInvalidPageRange() {
        val invalidExpressions = listOf("0", "0-3", "-1", "1-11", "11", "1, 99")
        for (expr in invalidExpressions) {
            val result = parser.parse(expr, totalPages = 10)
            assertThat(result).isEqualTo(QuireResult.Failure(PdfError.InvalidPageRange(expr, 10)))
        }
    }

    @Test
    fun parse_nonNumericOrMalformedDelimiters_returnsInvalidPageRange() {
        val invalidExpressions = listOf("a-b", "1-abc", "1, two", "1,,3", ",1", "1,", "1-2-3", "1-")
        for (expr in invalidExpressions) {
            val result = parser.parse(expr, totalPages = 10)
            assertThat(result).isEqualTo(QuireResult.Failure(PdfError.InvalidPageRange(expr, 10)))
        }
    }

    @Test
    fun parse_overlappingAndDuplicatePages_returnsInvalidPageRange() {
        val duplicateExpressions = listOf("2, 2", "1-3, 2-4", "1-5, 3", "4, 2-5")
        for (expr in duplicateExpressions) {
            val result = parser.parse(expr, totalPages = 10)
            assertThat(result).isEqualTo(QuireResult.Failure(PdfError.InvalidPageRange(expr, 10)))
        }
    }

    @Test
    fun parseIntoGroups_commaSeparatedTokens_createsGroupPerToken() {
        val result = parser.parseIntoGroups("1-3, 5, 8-10", totalPages = 12)
        assertThat(result).isEqualTo(
            QuireResult.Success(
                listOf(
                    listOf(0, 1, 2),
                    listOf(4),
                    listOf(7, 8, 9),
                ),
            ),
        )
    }

    @Test
    fun parseIntoGroups_semicolonSeparatedGroups_allowsCompoundGroups() {
        val result = parser.parseIntoGroups("1-2, 5; 3-4; 6", totalPages = 6)
        assertThat(result).isEqualTo(
            QuireResult.Success(
                listOf(
                    listOf(0, 1, 4),
                    listOf(2, 3),
                    listOf(5),
                ),
            ),
        )
    }

    @Test
    fun parseIntoGroups_rejectsEmptyGroupAndCrossGroupOverlap() {
        assertThat(parser.parseIntoGroups("1-2;;3-4", totalPages = 5))
            .isEqualTo(QuireResult.Failure(PdfError.InvalidPageRange("1-2;;3-4", 5)))
        assertThat(parser.parseIntoGroups("1-3; 3-4", totalPages = 5))
            .isEqualTo(QuireResult.Failure(PdfError.InvalidPageRange("1-3; 3-4", 5)))
    }

    @Test
    fun splitEveryN_splitsEvenlyAndWithRemainder() {
        assertThat(parser.splitEveryN(totalPages = 6, chunkSize = 2))
            .isEqualTo(QuireResult.Success(listOf(listOf(0, 1), listOf(2, 3), listOf(4, 5))))

        assertThat(parser.splitEveryN(totalPages = 5, chunkSize = 2))
            .isEqualTo(QuireResult.Success(listOf(listOf(0, 1), listOf(2, 3), listOf(4))))

        assertThat(parser.splitEveryN(totalPages = 3, chunkSize = 10))
            .isEqualTo(QuireResult.Success(listOf(listOf(0, 1, 2))))
    }

    @Test
    fun splitEveryN_invalidArguments_returnsInvalidPageRange() {
        assertThat(parser.splitEveryN(totalPages = 0, chunkSize = 2))
            .isInstanceOf(QuireResult.Failure::class.java)
        assertThat(parser.splitEveryN(totalPages = 5, chunkSize = 0))
            .isInstanceOf(QuireResult.Failure::class.java)
        assertThat(parser.splitEveryN(totalPages = 5, chunkSize = -1))
            .isInstanceOf(QuireResult.Failure::class.java)
    }
}
