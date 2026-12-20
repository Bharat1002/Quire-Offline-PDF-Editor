package com.quire.pdf

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class QuireApplication : Application() {

    lateinit var appContainer: QuireAppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob())

    override fun onCreate() {
        super.onCreate()
        // Never initialize PDFBoxResourceLoader on startup (ADR-008 / lazy init).
        appContainer = QuireAppContainer(applicationContext)

        // Opportunistic startup cleanup of abandoned .part & stale disposable cache files (ADR-010).
        appScope.launch(appContainer.common.dispatchers.io) {
            runCatching { appContainer.common.stagingAndPendingStore.cleanupStartupOrphans() }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::appContainer.isInitialized) {
            appContainer.pageBitmapCache.onTrimMemory(level)
        }
    }
}
