package com.quire.pdf.core.pdfengine.mutation

internal data class InlineRun(
    val text: String,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
)

internal sealed interface TextBlock {
    data class Title(val text: String) : TextBlock
    data class Heading1(val text: String) : TextBlock
    data class Heading2(val text: String) : TextBlock
    data object Divider : TextBlock
    data class BulletItem(val runs: List<InlineRun>) : TextBlock
    data class NumberedItem(val numberLabel: String, val runs: List<InlineRun>) : TextBlock
    data class Paragraph(val runs: List<InlineRun>) : TextBlock
    data object Spacer : TextBlock
}

/**
 * Lightweight Markdown-subset parser for Notes/Text-to-PDF supporting:
 * - Document title
 * - `#` and `##` headings
 * - `**bold**`, `*italic*`, and `***bold italic***` inline emphasis
 * - Bullet (`- `, `* `, `• `) and numbered (`1. `, `1) `) lists
 * - `---` / `***` / `___` horizontal dividers
 * - Full preservation of Unicode and Indic scripts (Gujarati, Devanagari, etc.)
 */
internal object TextDocumentParser {
    private val NUMBERED_ITEM_REGEX = Regex("""^(\d+[.)])\s+(.+)$""")
    private val DIVIDER_REGEX = Regex("""^([-*_])\1{2,}\s*$""")

    fun parse(title: String, bodyText: String): List<TextBlock> {
        val blocks = ArrayList<TextBlock>()
        val trimmedTitle = title.trim()
        if (trimmedTitle.isNotEmpty()) {
            blocks.add(TextBlock.Title(trimmedTitle))
        }

        val normalizedBody = bodyText.replace("\r\n", "\n").replace('\r', '\n')
        if (normalizedBody.isEmpty()) {
            return blocks
        }

        val lines = normalizedBody.split('\n')
        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            when {
                trimmed.isEmpty() -> {
                    if (blocks.isNotEmpty() && blocks.last() !is TextBlock.Spacer) {
                        blocks.add(TextBlock.Spacer)
                    }
                }
                DIVIDER_REGEX.matches(trimmed) -> {
                    blocks.add(TextBlock.Divider)
                }
                trimmed.startsWith("## ") -> {
                    blocks.add(TextBlock.Heading2(trimmed.removePrefix("## ").trim()))
                }
                trimmed.startsWith("# ") -> {
                    blocks.add(TextBlock.Heading1(trimmed.removePrefix("# ").trim()))
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                    blocks.add(TextBlock.BulletItem(parseInlineRuns(trimmed.substring(2).trim())))
                }
                else -> {
                    val numbered = NUMBERED_ITEM_REGEX.matchEntire(trimmed)
                    if (numbered != null) {
                        blocks.add(
                            TextBlock.NumberedItem(
                                numberLabel = numbered.groupValues[1],
                                runs = parseInlineRuns(numbered.groupValues[2].trim()),
                            ),
                        )
                    } else {
                        blocks.add(TextBlock.Paragraph(parseInlineRuns(rawLine.trimEnd())))
                    }
                }
            }
        }

        while (blocks.lastOrNull() is TextBlock.Spacer) {
            blocks.removeAt(blocks.lastIndex)
        }
        return blocks
    }

    fun parseInlineRuns(line: String): List<InlineRun> {
        if (line.isEmpty()) return emptyList()
        val runs = ArrayList<InlineRun>()
        val buffer = StringBuilder()
        var index = 0
        val length = line.length

        fun flushPlain() {
            if (buffer.isNotEmpty()) {
                runs.add(InlineRun(buffer.toString()))
                buffer.clear()
            }
        }

        while (index < length) {
            when {
                line.startsWith("***", index) -> {
                    val end = line.indexOf("***", index + 3)
                    if (end > index + 3) {
                        flushPlain()
                        runs.add(
                            InlineRun(
                                text = line.substring(index + 3, end),
                                isBold = true,
                                isItalic = true,
                            ),
                        )
                        index = end + 3
                    } else {
                        buffer.append(line[index])
                        index++
                    }
                }
                line.startsWith("**", index) -> {
                    val end = line.indexOf("**", index + 2)
                    if (end > index + 2) {
                        flushPlain()
                        runs.add(
                            InlineRun(
                                text = line.substring(index + 2, end),
                                isBold = true,
                            ),
                        )
                        index = end + 2
                    } else {
                        buffer.append(line[index])
                        index++
                    }
                }
                line[index] == '*' -> {
                    val end = line.indexOf('*', index + 1)
                    if (end > index + 1 && !line.startsWith("**", index)) {
                        flushPlain()
                        runs.add(
                            InlineRun(
                                text = line.substring(index + 1, end),
                                isItalic = true,
                            ),
                        )
                        index = end + 1
                    } else {
                        buffer.append(line[index])
                        index++
                    }
                }
                else -> {
                    buffer.append(line[index])
                    index++
                }
            }
        }
        flushPlain()
        return runs
    }
}
