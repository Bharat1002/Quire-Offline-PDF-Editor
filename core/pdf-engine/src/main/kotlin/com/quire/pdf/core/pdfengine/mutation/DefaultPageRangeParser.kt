package com.quire.pdf.core.pdfengine.mutation

import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.pdfengine.PageRangeParser

/**
 * Pure-Kotlin 1-based page range parser producing 0-based page indices.
 *
 * Examples:
 * - `parse("1-3, 5, 8-12", totalPages = 15)` -> `[0, 1, 2, 4, 7, 8, 9, 10, 11]`
 * - `parseIntoGroups("1-3, 5, 8-10", totalPages = 12)` -> `[[0, 1, 2], [4], [7, 8, 9]]`
 * - `parseIntoGroups("1-2, 5; 3-4", totalPages = 6)` -> `[[0, 1, 4], [2, 3]]`
 * - `splitEveryN(totalPages = 5, chunkSize = 2)` -> `[[0, 1], [2, 3], [4]]`
 */
class DefaultPageRangeParser : PageRangeParser {

    override fun parse(expression: String, totalPages: Int): QuireResult<List<Int>> {
        if (totalPages <= 0 || expression.isBlank()) {
            return invalid(expression, totalPages)
        }
        val seen = HashSet<Int>()
        val result = ArrayList<Int>()
        val tokens = expression.split(',')
        for (rawToken in tokens) {
            val parsed = parseToken(rawToken, totalPages, seen)
                ?: return invalid(expression, totalPages)
            result.addAll(parsed)
        }
        if (result.isEmpty()) {
            return invalid(expression, totalPages)
        }
        return QuireResult.Success(result)
    }

    override fun parseIntoGroups(
        expression: String,
        totalPages: Int,
    ): QuireResult<List<List<Int>>> {
        if (totalPages <= 0 || expression.isBlank()) {
            return invalid(expression, totalPages)
        }
        val seen = HashSet<Int>()
        val groups = ArrayList<List<Int>>()

        if (expression.contains(';')) {
            val rawGroups = expression.split(';')
            for (rawGroup in rawGroups) {
                if (rawGroup.isBlank()) {
                    return invalid(expression, totalPages)
                }
                val groupPages = ArrayList<Int>()
                for (rawToken in rawGroup.split(',')) {
                    val parsed = parseToken(rawToken, totalPages, seen)
                        ?: return invalid(expression, totalPages)
                    groupPages.addAll(parsed)
                }
                if (groupPages.isEmpty()) {
                    return invalid(expression, totalPages)
                }
                groups.add(groupPages)
            }
        } else {
            for (rawToken in expression.split(',')) {
                val parsed = parseToken(rawToken, totalPages, seen)
                    ?: return invalid(expression, totalPages)
                groups.add(parsed)
            }
        }

        if (groups.isEmpty()) {
            return invalid(expression, totalPages)
        }
        return QuireResult.Success(groups)
    }

    override fun splitEveryN(
        totalPages: Int,
        chunkSize: Int,
    ): QuireResult<List<List<Int>>> {
        if (totalPages <= 0 || chunkSize <= 0) {
            return invalid("every $chunkSize", totalPages)
        }
        val groups = (0 until totalPages).chunked(chunkSize)
        return QuireResult.Success(groups)
    }

    private fun parseToken(
        rawToken: String,
        totalPages: Int,
        seen: MutableSet<Int>,
    ): List<Int>? {
        val token = rawToken.trim()
        if (token.isEmpty()) return null

        if (token.contains('-')) {
            val bounds = token.split('-')
            if (bounds.size != 2) return null
            val startStr = bounds[0].trim()
            val endStr = bounds[1].trim()
            if (startStr.isEmpty() || endStr.isEmpty()) return null
            val start = startStr.toIntOrNull() ?: return null
            val end = endStr.toIntOrNull() ?: return null
            if (start < 1 || end < 1 || start > totalPages || end > totalPages || start > end) {
                return null
            }
            val indices = ArrayList<Int>(end - start + 1)
            for (pageOneBased in start..end) {
                val zeroBased = pageOneBased - 1
                if (!seen.add(zeroBased)) {
                    return null
                }
                indices.add(zeroBased)
            }
            return indices
        }

        val pageOneBased = token.toIntOrNull() ?: return null
        if (pageOneBased < 1 || pageOneBased > totalPages) return null
        val zeroBased = pageOneBased - 1
        if (!seen.add(zeroBased)) return null
        return listOf(zeroBased)
    }

    private fun invalid(expression: String, totalPages: Int): QuireResult.Failure =
        QuireResult.Failure(PdfError.InvalidPageRange(expression = expression, pageCount = totalPages))
}
