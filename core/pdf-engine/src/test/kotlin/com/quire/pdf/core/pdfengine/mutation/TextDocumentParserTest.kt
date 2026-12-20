package com.quire.pdf.core.pdfengine.mutation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TextDocumentParserTest {

    @Test
    fun parse_supportsHeadingsListsDividersInlineStylesAndIndicUnicode() {
        val body = """
            # Section One
            ## Subsection
            Hello **bold** and *italic* and ***both***.

            - First **bullet**
            * Second bullet
            1. Step one
            2) Step two
            ---
            નમસ્તે ગુજરાતી · नमस्ते देवनागरी
        """.trimIndent()

        val blocks = TextDocumentParser.parse(title = "Quire Note", bodyText = body)

        assertThat(blocks).containsExactly(
            TextBlock.Title("Quire Note"),
            TextBlock.Heading1("Section One"),
            TextBlock.Heading2("Subsection"),
            TextBlock.Paragraph(
                listOf(
                    InlineRun("Hello "),
                    InlineRun("bold", isBold = true),
                    InlineRun(" and "),
                    InlineRun("italic", isItalic = true),
                    InlineRun(" and "),
                    InlineRun("both", isBold = true, isItalic = true),
                    InlineRun("."),
                ),
            ),
            TextBlock.Spacer,
            TextBlock.BulletItem(
                listOf(
                    InlineRun("First "),
                    InlineRun("bullet", isBold = true),
                ),
            ),
            TextBlock.BulletItem(listOf(InlineRun("Second bullet"))),
            TextBlock.NumberedItem("1.", listOf(InlineRun("Step one"))),
            TextBlock.NumberedItem("2)", listOf(InlineRun("Step two"))),
            TextBlock.Divider,
            TextBlock.Paragraph(listOf(InlineRun("નમસ્તે ગુજરાતી · नमस्ते देवनागरी"))),
        ).inOrder()
    }

    @Test
    fun parse_emptyTitleAndBody_returnsEmptyList() {
        assertThat(TextDocumentParser.parse("   ", "\n  \n")).isEmpty()
    }
}
