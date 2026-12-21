package com.quire.pdf

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.rememberNavController
import com.quire.pdf.core.model.QuireRoute
import com.quire.pdf.core.model.UserPreferences
import com.quire.pdf.core.ui.theme.QuireTheme
import com.quire.pdf.feature.home.QuireAppLockGate
import com.quire.pdf.feature.home.toDocumentAccessState
import com.quire.pdf.navigation.QuireNavHost
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var pendingExternalRoute by mutableStateOf<QuireRoute?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as QuireApplication).appContainer
        if (savedInstanceState == null) {
            handleIncomingIntent(intent, container)
        }

        setContent {
            val preferences by container.database.preferencesRepository.preferences
                .collectAsStateWithLifecycle(initialValue = UserPreferences())

            LaunchedEffect(preferences.hideFromRecentsScreenshot) {
                if (preferences.hideFromRecentsScreenshot) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            QuireTheme(
                themeMode = preferences.themeMode,
                useDynamicColor = preferences.useDynamicColor,
            ) {
                @OptIn(ExperimentalComposeUiApi::class)
                QuireAppLockGate(
                    appLockEnabled = preferences.appLockEnabled,
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { testTagsAsResourceId = true },
                ) {
                    val navController = rememberNavController()
                    QuireNavHost(
                        navController = navController,
                        container = container,
                        pendingExternalRoute = pendingExternalRoute,
                        onExternalRouteConsumed = { pendingExternalRoute = null },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val container = (application as QuireApplication).appContainer
        handleIncomingIntent(intent, container)
    }

    private fun handleIncomingIntent(intent: Intent?, container: QuireAppContainer) {
        if (intent == null) return
        val action = intent.action ?: return
        val mime = intent.type.orEmpty()

        when (action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                openIncomingPdf(uri, intent.flags, container)
            }
            Intent.ACTION_SEND -> {
                val streamUri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                    ?: return
                if (mime.startsWith("image/")) {
                    pendingExternalRoute = QuireRoute.ImagesToPdf(listOf(streamUri.toString()))
                } else {
                    openIncomingPdf(streamUri, intent.flags, container)
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = buildList {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                        ?.forEach { add(it.toString()) }
                    if (isEmpty()) {
                        val clip = intent.clipData
                        if (clip != null) {
                            for (i in 0 until clip.itemCount) {
                                clip.getItemAt(i).uri?.let { add(it.toString()) }
                            }
                        }
                    }
                }
                if (uris.isNotEmpty() && mime.startsWith("image/")) {
                    pendingExternalRoute = QuireRoute.ImagesToPdf(uris)
                }
            }
        }
    }

    private fun openIncomingPdf(uri: Uri, intentFlags: Int, container: QuireAppContainer) {
        lifecycleScope.launch(container.common.dispatchers.io) {
            val access = container.common.safUriHelper.inspectAndPersistIfGranted(uri, intentFlags)
            val displayName = container.common.safUriHelper.queryDisplayName(uri)
            val size = container.common.safUriHelper.queryFileSizeBytes(uri)
            val versionHint = container.common.safUriHelper.queryVersionHint(uri)
            val existing = container.database.recentDocumentRepository.getByUri(uri.toString())
            container.database.recentDocumentRepository.upsertOpenedDocument(
                uriString = uri.toString(),
                displayName = displayName,
                fileSizeBytes = size,
                pageCount = existing?.pageCount,
                accessState = access.toDocumentAccessState(),
                sourceVersionHint = versionHint,
            )
            pendingExternalRoute = QuireRoute.Viewer(
                uriString = uri.toString(),
                initialPageIndex = existing?.lastReadPageIndex ?: 0,
            )
        }
    }
}
