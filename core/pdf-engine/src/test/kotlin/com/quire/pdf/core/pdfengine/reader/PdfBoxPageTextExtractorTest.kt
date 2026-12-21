package com.quire.pdf.core.pdfengine.reader

import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.common.QuireDispatchers
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfBoxPageTextExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractFromFile_readsRequestedPageOnlyAndReturnsEmptyForBlankPage() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val dispatchers = object : QuireDispatchers {
            override val io: CoroutineDispatcher = dispatcher
            override val default: CoroutineDispatcher = dispatcher
            override val main: CoroutineDispatcher = dispatcher
        }
        val pdfFile = File(tempFolder.root, "multipage_text.pdf")
        PDDocument().use { doc ->
            val p1 = PDPage()
            doc.addPage(p1)
            PDPageContentStream(doc, p1).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA, 14f)
                cs.newLineAtOffset(72f, 700f)
                cs.showText("Hello from page one.")
                cs.endText()
            }

            // Page 2 is intentionally blank (simulating image-only/scanned PDF)
            doc.addPage(PDPage())

            val p3 = PDPage()
            doc.addPage(p3)
            PDPageContentStream(doc, p3).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA, 14f)
                cs.newLineAtOffset(72f, 700f)
                cs.showText("Third page content.")
                cs.endText()
            }
            doc.save(pdfFile)
        }

        val extractor = PdfBoxPageTextExtractor(
            appContext = null,
            dispatchers = dispatchers,
            scratchDirProvider = { tempFolder.root },
        )

        val page0 = extractor.extractFromFile(pdfFile, pageIndex = 0)
        val page1 = extractor.extractFromFile(pdfFile, pageIndex = 1)
        val page2 = extractor.extractFromFile(pdfFile, pageIndex = 2)
        val outOfBounds = extractor.extractFromFile(pdfFile, pageIndex = 99)

        assertThat(page0).contains("Hello from page one.")
        assertThat(page0).doesNotContain("Third page")
        assertThat(page1).isEmpty()
        assertThat(page2).contains("Third page content.")
        assertThat(outOfBounds).isEmpty()
    }
}
