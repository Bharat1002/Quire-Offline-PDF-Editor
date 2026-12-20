package com.quire.pdf.feature.home

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager as PlatformBiometricManager
import android.hardware.biometrics.BiometricPrompt as PlatformBiometricPrompt
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Reusable app-level lock gate wrapping Quire's root UI whenever [appLockEnabled] is `true`.
 *
 * Uses [androidx.biometric.BiometricPrompt] when hosted inside a [FragmentActivity] and falls back
 * seamlessly to Android 15's platform [android.hardware.biometrics.BiometricPrompt] when hosted
 * inside a plain `ComponentActivity`. Both paths allow `BIOMETRIC_STRONG or DEVICE_CREDENTIAL`.
 */
@Composable
fun QuireAppLockGate(
    appLockEnabled: Boolean,
    modifier: Modifier = Modifier,
    relockOnBackgroundTimeoutMs: Long = DEFAULT_RELOCK_TIMEOUT_MS,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var isUnlocked by rememberSaveable { mutableStateOf(!appLockEnabled) }
    var previousAppLockEnabled by rememberSaveable { mutableStateOf(appLockEnabled) }
    var lastStoppedElapsedMs by rememberSaveable { mutableLongStateOf(0L) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var activeCancelAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    // Synchronize state when the user toggles App Lock in Settings:
    // - Disabling unlocks immediately.
    // - Enabling from an already-unlocked Settings screen keeps the active session unlocked
    //   so the user isn't immediately kicked out of Settings.
    LaunchedEffect(appLockEnabled) {
        if (!appLockEnabled) {
            activeCancelAction?.invoke()
            activeCancelAction = null
            isUnlocked = true
            statusMessage = null
        } else if (!previousAppLockEnabled) {
            isUnlocked = true
        }
        previousAppLockEnabled = appLockEnabled
    }

    // Re-lock only after the app has been stopped longer than the timeout so brief SAF picker
    // round-trips never interrupt the user mid-task.
    DisposableEffect(lifecycleOwner, appLockEnabled, relockOnBackgroundTimeoutMs) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (appLockEnabled && isUnlocked) {
                        lastStoppedElapsedMs = SystemClock.elapsedRealtime()
                    }
                }

                Lifecycle.Event.ON_START -> {
                    if (appLockEnabled && isUnlocked && lastStoppedElapsedMs > 0L) {
                        val elapsed = SystemClock.elapsedRealtime() - lastStoppedElapsedMs
                        if (elapsed >= relockOnBackgroundTimeoutMs) {
                            isUnlocked = false
                            statusMessage = null
                        }
                        lastStoppedElapsedMs = 0L
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            activeCancelAction?.invoke()
            activeCancelAction = null
        }
    }

    val triggerPrompt: () -> Unit = remember(context) {
        {
            activeCancelAction?.invoke()
            statusMessage = null
            val availability = checkBiometricAvailability(context)
            if (availability != BiometricAvailability.AVAILABLE) {
                statusMessage = when (availability) {
                    BiometricAvailability.NONE_ENROLLED ->
                        "No screen lock or biometric is enrolled on this device."
                    BiometricAvailability.UNAVAILABLE ->
                        "Biometric or device credential authentication is currently unavailable."
                    BiometricAvailability.AVAILABLE -> null
                }
            } else {
                activeCancelAction = launchBiometricOrCredentialPrompt(
                    context = context,
                    onSucceeded = {
                        activeCancelAction = null
                        statusMessage = null
                        isUnlocked = true
                    },
                    onError = { message ->
                        activeCancelAction = null
                        statusMessage = message
                    },
                )
            }
        }
    }

    if (!appLockEnabled || isUnlocked) {
        content()
    } else {
        LaunchedEffect(Unit) {
            triggerPrompt()
        }

        LockedScreenSurface(
            statusMessage = statusMessage,
            onUnlockClick = triggerPrompt,
            modifier = modifier,
        )
    }
}

@Composable
private fun LockedScreenSurface(
    statusMessage: String?,
    onUnlockClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 360.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    modifier = Modifier.size(72.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "Quire is locked",
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )

                Text(
                    text = "Verify with your biometric or device screen lock to open your offline PDFs.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                if (!statusMessage.isNullOrBlank()) {
                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = onUnlockClick,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = "Unlock Quire")
                }
            }
        }
    }
}

private fun launchBiometricOrCredentialPrompt(
    context: Context,
    onSucceeded: () -> Unit,
    onError: (String?) -> Unit,
): () -> Unit {
    val activity = context.findActivity()
    return if (activity is FragmentActivity) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSucceeded()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val isUserCancel = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    onError(if (isUserCancel) null else errString.toString())
                }
            },
        )
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Quire")
            .setSubtitle("Verify your identity to access your offline PDFs")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            .build()
        prompt.authenticate(promptInfo)
        val cancelAction: () -> Unit = { prompt.cancelAuthentication() }
        cancelAction
    } else {
        val cancellationSignal = CancellationSignal()
        val platformPrompt = PlatformBiometricPrompt.Builder(context)
            .setTitle("Unlock Quire")
            .setSubtitle("Verify your identity to access your offline PDFs")
            .setAllowedAuthenticators(
                PlatformBiometricManager.Authenticators.BIOMETRIC_STRONG or
                    PlatformBiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            .build()
        platformPrompt.authenticate(
            cancellationSignal,
            context.mainExecutor,
            object : PlatformBiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: PlatformBiometricPrompt.AuthenticationResult?) {
                    onSucceeded()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    val isUserCancel = errorCode == PlatformBiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                        errorCode == PlatformBiometricPrompt.BIOMETRIC_ERROR_CANCELED
                    onError(if (isUserCancel) null else errString?.toString())
                }
            },
        )
        val cancelAction: () -> Unit = { cancellationSignal.cancel() }
        cancelAction
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private const val DEFAULT_RELOCK_TIMEOUT_MS: Long = 60_000L
