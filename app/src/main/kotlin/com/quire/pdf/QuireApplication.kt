package com.quire.pdf

import android.app.Application

class QuireApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Never initialize PDFBoxResourceLoader on startup (ADR-008 / lazy init).
    }
}
