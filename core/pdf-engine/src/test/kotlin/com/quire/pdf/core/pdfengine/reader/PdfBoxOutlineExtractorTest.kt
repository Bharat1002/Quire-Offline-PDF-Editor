package com.quire.pdf.core.pdfengine.reader

import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.model.PdfOutlineItem
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfBoxOutlineExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractFromFile_documentWithoutOutline_returnsEmptyList() = runTest {
        val pdfFile = tempFolder.newFile("no_outline.pdf")
        PDDocument().use { doc ->
            doc.addPage(PDPage())
            doc.save(pdfFile)
        }

        val extractor = createExtractor(UnconfinedTestDispatcher(testScheduler))
        val outline = extractor.extractFromFile(pdfFile)

        assertThat(outline).isEmpty()
    }

    @Test
    fun extractFromFile_nestedOutline_extractsHierarchyAndZeroBasedPageIndices() = runTest {
        val pdfFile = tempFolder.newFile("nested_outline.pdf")
        PDDocument().use { doc ->
            val page0 = PDPage()
            val page1 = PDPage()
            val page2 = PDPage()
            doc.addPage(page0)
            doc.addPage(page1)
            doc.addPage(page2)

            val root = PDDocumentOutline()
            doc.documentCatalog.documentOutline = root

            val chapter1 = PDOutlineItem().apply {
                title = "Chapter 1"
                setDestination(page0)
            }
            val section11 = PDOutlineItem().apply {
                title = "Section 1.1"
                setDestination(page1)
            }
            chapter1.addLast(section11)

            val chapter2 = PDOutlineItem().apply {
                title = "Chapter 2"
                setDestination(page2)
            }

            root.addLast(chapter1)
            root.addLast(chapter2)
            doc.save(pdfFile)
        }

        val extractor = createExtractor(UnconfinedTestDispatcher(testScheduler))
        val outline = extractor.extractFromFile(pdfFile)

        assertThat(outline).containsExactly(
            PdfOutlineItem(
                title = "Chapter 1",
                pageIndex = 0,
                children = listOf(
                    PdfOutlineItem(
                        title = "Section 1.1",
                        pageIndex = 1,
                        children = emptyList(),
                    ),
                ),
            ),
            PdfOutlineItem(
                title = "Chapter 2",
                pageIndex = 2,
                children = emptyList(),
            ),
        ).inOrder()
    }

    @Test
    fun extractFromDocument_deepOutline_capsAtMaxDepthEight() = runTest {
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)

            val root = PDDocumentOutline()
            doc.documentCatalog.documentOutline = root

            var parent: com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode = root
            for (level in 1..12) {
                val item = PDOutlineItem().apply {
                    title = "Level $level"
                    setDestination(page)
                }
                parent.addLast(item)
                parent = item
            }

            val extractor = createExtractor(UnconfinedTestDispatcher(testScheduler))
            val outline = extractor.extractFromDocument(doc)

            assertThat(maxDepth(outline)).isEqualTo(PdfBoxOutlineExtractor.MAX_OUTLINE_DEPTH)
        }
    }

    @Test
    fun extractFromDocument_cyclicSiblingAndDescendantReferences_terminatesSafely() = runTest {
        PDDocument().use { doc ->
            val page0 = PDPage()
            val page1 = PDPage()
            doc.addPage(page0)
            doc.addPage(page1)

            val root = PDDocumentOutline()
            doc.documentCatalog.documentOutline = root

            val itemA = PDOutlineItem().apply {
                title = "Node A"
                setDestination(page0)
            }
            val itemB = PDOutlineItem().apply {
                title = "Node B"
                setDestination(page1)
            }
            root.addLast(itemA)
            itemA.addLast(itemB)

            // Inject malicious COS cycles: sibling cycle + descendant-to-ancestor cycle.
            itemB.cosObject.setItem(COSName.NEXT, itemA.cosObject)
            itemB.cosObject.setItem(COSName.FIRST, itemA.cosObject)

            val extractor = createExtractor(UnconfinedTestDispatcher(testScheduler))
            val outline = extractor.extractFromDocument(doc)

            assertThat(outline).containsExactly(
                PdfOutlineItem(
                    title = "Node A",
                    pageIndex = 0,
                    children = listOf(
                        PdfOutlineItem(title = "Node B", pageIndex = 1),
                    ),
                ),
            )
        }
    }

    @Test
    fun extractFromFile_corruptFile_fallsBackGracefullyToEmptyList() = runTest {
        val corruptFile = tempFolder.newFile("corrupt.pdf").apply {
            writeText("NOT A VALID PDF HEADER")
        }

        val extractor = createExtractor(UnconfinedTestDispatcher(testScheduler))
        val outline = extractor.extractFromFile(corruptFile)

        assertThat(outline).isEmpty()
    }

    private fun createExtractor(dispatcher: CoroutineDispatcher): PdfBoxOutlineExtractor {
        val scratchDir = tempFolder.newFolder("scratch_${System.nanoTime()}")
        val dispatchers = object : QuireDispatchers {
            override val io: CoroutineDispatcher = dispatcher
            override val default: CoroutineDispatcher = dispatcher
            override val main: CoroutineDispatcher = dispatcher
        }
        return PdfBoxOutlineExtractor(
            appContext = null,
            dispatchers = dispatchers,
            scratchDirProvider = { scratchDir },
        )
    }

    private fun maxDepth(items: List<PdfOutlineItem>): Int {
        if (items.isEmpty()) return 0
        return 1 + items.maxOf { maxDepth(it.children) }
    }
}
