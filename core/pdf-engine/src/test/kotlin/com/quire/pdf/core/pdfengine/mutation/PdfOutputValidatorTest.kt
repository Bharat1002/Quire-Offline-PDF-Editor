package com.quire.pdf.core.pdfengine.mutation

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.QuireResult
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.File
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfOutputValidatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var scratchDir: File
    private lateinit var validator: PdfOutputValidator

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PdfBoxInitializer.ensureInitialized(context)
        scratchDir = tempFolder.newFolder("scratch")
        validator = PdfOutputValidator { scratchDir }
    }

    @Test
    fun validate_validMultiPagePdf_returnsSuccessWithPageCount() {
        val file = createSyntheticPdf("valid.part", pages = 3)
        val result = validator.validate(file, expectedMinPages = 3)
        assertThat(result).isInstanceOf(QuireResult.Success::class.java)
        val meta = (result as QuireResult.Success).data
        assertThat(meta.pageCount).isEqualTo(3)
        assertThat(meta.byteSize).isEqualTo(file.length())
        assertThat(meta.isEncrypted).isFalse()
    }

    @Test
    fun validate_missingOrEmptyOrNonPdfFile_returnsOutputValidationFailed() {
        val missing = File(tempFolder.root, "does-not-exist.part")
        assertValidationFailed(validator.validate(missing))

        val empty = tempFolder.newFile("empty.part")
        assertValidationFailed(validator.validate(empty))

        val notPdf = tempFolder.newFile("text.part").apply { writeText("Hello, world!") }
        assertValidationFailed(validator.validate(notPdf))

        val corrupt = tempFolder.newFile("corrupt.part").apply {
            writeText("%PDF-1.7\nThis is truncated garbage without xref or trailer")
        }
        assertValidationFailed(validator.validate(corrupt))
    }

    @Test
    fun validate_fewerPagesThanExpected_returnsOutputValidationFailed() {
        val file = createSyntheticPdf("one-page.part", pages = 1)
        assertValidationFailed(validator.validate(file, expectedMinPages = 2))
    }

    @Test
    fun validate_encryptedPdf_requiresMatchingPassword() {
        val file = tempFolder.newFile("enc.part")
        PDDocument(PdfBoxInitializer.createScratchMemorySetting(scratchDir)).use { doc ->
            doc.addPage(PDPage(PDRectangle.A4))
            val policy = StandardProtectionPolicy("owner123", "user123", AccessPermission()).apply {
                encryptionKeyLength = 256
                isPreferAES = true
            }
            doc.protect(policy)
            doc.save(file)
        }

        val ok = validator.validate(
            partFile = file,
            expectedMinPages = 1,
            openPassword = "user123",
            expectedEncrypted = true,
        )
        assertThat(ok).isInstanceOf(QuireResult.Success::class.java)
        assertThat((ok as QuireResult.Success).data.isEncrypted).isTrue()

        assertValidationFailed(validator.validate(file, expectedMinPages = 1, openPassword = "wrong"))
        assertValidationFailed(validator.validate(file, expectedMinPages = 1, openPassword = null))
    }

    private fun createSyntheticPdf(name: String, pages: Int): File {
        val file = tempFolder.newFile(name)
        PDDocument(PdfBoxInitializer.createScratchMemorySetting(scratchDir)).use { doc ->
            repeat(pages) {
                doc.addPage(PDPage(PDRectangle.A4))
            }
            doc.save(file)
        }
        return file
    }

    private fun assertValidationFailed(result: QuireResult<ValidatedPdfMetadata>) {
        assertThat(result).isInstanceOf(QuireResult.Failure::class.java)
        assertThat((result as QuireResult.Failure).error)
            .isInstanceOf(PdfError.OutputValidationFailed::class.java)
    }
}
