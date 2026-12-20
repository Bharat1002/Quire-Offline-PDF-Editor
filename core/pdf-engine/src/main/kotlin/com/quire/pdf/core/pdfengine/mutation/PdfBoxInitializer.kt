package com.quire.pdf.core.pdfengine.mutation

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import java.io.File

/**
 * Thread-safe, on-demand initializer for PDFBox-Android.
 *
 * Strictly invoked lazily on the I/O dispatcher when a mutation or validation
 * call executes — never at `Application.onCreate()`.
 */
object PdfBoxInitializer {
    @Volatile
    private var initialized: Boolean = false
    private val lock = Any()

    fun ensureInitialized(appContext: Context) {
        if (initialized && PDFBoxResourceLoader.isReady()) return
        synchronized(lock) {
            if (!initialized || !PDFBoxResourceLoader.isReady()) {
                PDFBoxResourceLoader.init(appContext.applicationContext)
                initialized = true
            }
        }
    }

    /**
     * Returns a disk-backed [MemoryUsageSetting] rooted in Quire's managed
     * disposable scratch directory so large PDFs are never buffered in RAM.
     */
    fun createScratchMemorySetting(scratchDir: File): MemoryUsageSetting {
        if (!scratchDir.exists()) {
            scratchDir.mkdirs()
        }
        return MemoryUsageSetting.setupTempFileOnly().setTempDir(scratchDir)
    }
}
