package com.quire.pdf.core.pdfengine.mutation

import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.QuireResult
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.CancellationException

data class ValidatedPdfMetadata(
    val byteSize: Long,
    val pageCount: Int,
    val isEncrypted: Boolean,
)

/**
 * Validates every `.part` PDF output before promotion to durable pending storage:
 * 1. File exists and `length() > 0`.
 * 2. Header starts with `%PDF-` (reads only 5 bytes, never buffers full PDF).
 * 3. Reopens cleanly via disk-backed `PDDocument.load(partFile, password, scratch)`.
 * 4. Confirms `numberOfPages >= expectedMinPages` and optional encryption expectation.
 */
class PdfOutputValidator(
    private val scratchDirProvider: () -> File,
) {
    fun validate(
        partFile: File,
        expectedMinPages: Int = 1,
        openPassword: String? = null,
        expectedEncrypted: Boolean? = null,
    ): QuireResult<ValidatedPdfMetadata> {
        if (!partFile.exists() || !partFile.isFile) {
            return fail("Output file was not created.")
        }
        val length = partFile.length()
        if (length <= 0L) {
            return fail("Output file is empty.")
        }

        val headerOk = try {
            FileInputStream(partFile).use { stream ->
                val header = ByteArray(PDF_HEADER.size)
                var readTotal = 0
                while (readTotal < header.size) {
                    val count = stream.read(header, readTotal, header.size - readTotal)
                    if (count <= 0) break
                    readTotal += count
                }
                readTotal == PDF_HEADER.size && header.contentEquals(PDF_HEADER)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            false
        }

        if (!headerOk) {
            return fail("Output file does not start with a valid %PDF- header.")
        }

        val scratchSetting = PdfBoxInitializer.createScratchMemorySetting(scratchDirProvider())
        return try {
            val pwd = openPassword ?: ""
            PDDocument.load(partFile, pwd, scratchSetting).use { doc ->
                val pageCount = doc.numberOfPages
                if (pageCount < expectedMinPages) {
                    return fail("Output PDF has $pageCount pages; expected at least $expectedMinPages.")
                }
                if (expectedEncrypted != null && doc.isEncrypted != expectedEncrypted) {
                    return fail("Output PDF encryption state did not match expected configuration.")
                }
                QuireResult.Success(
                    ValidatedPdfMetadata(
                        byteSize = length,
                        pageCount = pageCount,
                        isEncrypted = doc.isEncrypted,
                    ),
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            fail("Output PDF failed structural reopen check (${t::class.java.simpleName}).")
        }
    }

    private fun fail(reason: String): QuireResult.Failure =
        QuireResult.Failure(PdfError.OutputValidationFailed(reason))

    private companion object {
        val PDF_HEADER: ByteArray = "%PDF-".encodeToByteArray()
    }
}
