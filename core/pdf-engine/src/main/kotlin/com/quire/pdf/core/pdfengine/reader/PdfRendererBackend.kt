package com.quire.pdf.core.pdfengine.reader

import android.graphics.Bitmap
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.RenderParams
import android.os.ParcelFileDescriptor
import com.quire.pdf.core.model.PdfPassword
import java.io.Closeable

/**
 * Internal abstraction over a single open Android 15 `PdfRenderer.Page`.
 * Never exposed outside `:core:pdf-engine/reader`.
 */
internal interface PdfPageBackend : Closeable {
    val width: Int
    val height: Int
    fun render(bitmap: Bitmap)
    fun searchText(query: String): List<List<RawRectF>>
}

/**
 * Internal abstraction over Android 15 `PdfRenderer`.
 * Enables deterministic concurrency, error, and lifecycle unit testing while isolating
 * platform `PdfRenderer` handles inside the `reader` package.
 */
internal interface PdfRendererBackend : Closeable {
    val pageCount: Int
    val pdfFormType: Int
    fun openPage(pageIndex: Int): PdfPageBackend
}

internal fun interface PdfRendererBackendOpener {
    fun open(pfd: ParcelFileDescriptor, password: PdfPassword?): PdfRendererBackend
}

internal object AndroidPdfRendererBackendOpener : PdfRendererBackendOpener {

    private val displayRenderParams: RenderParams = RenderParams.Builder(
        RenderParams.RENDER_MODE_FOR_DISPLAY,
    ).setRenderFlags(
        RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS or
            RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS,
    ).build()

    override fun open(
        pfd: ParcelFileDescriptor,
        password: PdfPassword?,
    ): PdfRendererBackend {
        val builder = LoadParams.Builder()
        if (password != null && !password.isEmpty()) {
            builder.setPassword(password.asStringUnsafe())
        }
        val renderer = PdfRenderer(pfd, builder.build())
        return AndroidPdfRendererBackend(renderer, displayRenderParams)
    }
}

private class AndroidPdfRendererBackend(
    private val renderer: PdfRenderer,
    private val renderParams: RenderParams,
) : PdfRendererBackend {

    override val pageCount: Int
        get() = renderer.pageCount

    override val pdfFormType: Int
        get() = renderer.pdfFormType

    override fun openPage(pageIndex: Int): PdfPageBackend =
        AndroidPdfPageBackend(renderer.openPage(pageIndex), renderParams)

    override fun close() {
        renderer.close()
    }
}

private class AndroidPdfPageBackend(
    private val page: PdfRenderer.Page,
    private val renderParams: RenderParams,
) : PdfPageBackend {

    override val width: Int
        get() = page.width

    override val height: Int
        get() = page.height

    override fun render(bitmap: Bitmap) {
        // Passing null destClip and null transform tells PdfRenderer to map the visible
        // CropBox (already oriented by page /Rotate) onto the full bitmap dimensions.
        page.render(bitmap, null, null, renderParams)
    }

    override fun searchText(query: String): List<List<RawRectF>> {
        val matches = page.searchText(query).orEmpty()
        if (matches.isEmpty()) return emptyList()
        return matches.map { match ->
            match.bounds.orEmpty().map { rect ->
                RawRectF(
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom,
                )
            }
        }
    }

    override fun close() {
        page.close()
    }
}
