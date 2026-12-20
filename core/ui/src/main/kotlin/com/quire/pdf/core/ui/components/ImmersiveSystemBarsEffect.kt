package com.quire.pdf.core.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Toggles system status & navigation bars for distraction-free reading using
 * [WindowInsetsControllerCompat] with transient swipe-to-reveal behavior.
 *
 * Always restores system bars in [DisposableEffect]'s `onDispose` so navigating away
 * from the viewer never leaves the app stuck in immersive mode.
 */
@Composable
fun ImmersiveSystemBarsEffect(immersive: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return

    DisposableEffect(view, immersive) {
        val window = view.findHostWindow()
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }

        if (controller != null) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (immersive) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }

        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

private fun View.findHostWindow(): Window? {
    val parentWindow = (parent as? DialogWindowProvider)?.window
    if (parentWindow != null) return parentWindow
    return context.findActivity()?.window
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
