package com.quire.pdf.feature.home

import android.content.Context
import android.content.pm.PackageManager
import androidx.biometric.BiometricManager
import com.quire.pdf.core.model.UserPreferences

/**
 * Runtime audit result from Android's [PackageManager] inspecting Quire's own declared permissions.
 */
data class PrivacyProofStatus(
    val requestedNetworkPermissions: List<String>,
    val totalRequestedPermissions: Int,
) {
    val isZeroNetworkVerified: Boolean
        get() = requestedNetworkPermissions.isEmpty()
}

enum class BiometricAvailability {
    AVAILABLE,
    NONE_ENROLLED,
    UNAVAILABLE,
}

/**
 * Immutable UI state for [SettingsScreen].
 */
data class SettingsUiState(
    val preferences: UserPreferences = UserPreferences(),
    val disposableCacheBytes: Long = 0L,
    val isClearingCache: Boolean = false,
    val privacyProof: PrivacyProofStatus = PrivacyProofStatus(
        requestedNetworkPermissions = emptyList(),
        totalRequestedPermissions = 0,
    ),
    val biometricAvailability: BiometricAvailability = BiometricAvailability.UNAVAILABLE,
)

/**
 * One-shot UI events emitted by [SettingsViewModel].
 */
sealed interface SettingsEvent {
    data class ShowSnackbar(val message: String) : SettingsEvent
}

private val FORBIDDEN_NETWORK_AND_TRACKING_PERMISSIONS: Set<String> = setOf(
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.CHANGE_NETWORK_STATE",
    "com.google.android.gms.permission.AD_ID",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
)

private const val ADSERVICES_PERMISSION_PREFIX: String = "android.permission.ACCESS_ADSERVICES"

/**
 * Inspects this app's live [PackageManager] manifest permissions at runtime to verify
 * that zero network, ad-ID, or broad storage permissions are requested.
 */
fun inspectAppPrivacyProof(context: Context): PrivacyProofStatus {
    val requested: List<String> = try {
        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
        )
        packageInfo.requestedPermissions?.toList().orEmpty()
    } catch (_: PackageManager.NameNotFoundException) {
        emptyList()
    }

    val flagged = requested.filter { permission ->
        permission in FORBIDDEN_NETWORK_AND_TRACKING_PERMISSIONS ||
            permission.startsWith(ADSERVICES_PERMISSION_PREFIX)
    }

    return PrivacyProofStatus(
        requestedNetworkPermissions = flagged,
        totalRequestedPermissions = requested.size,
    )
}

/**
 * Checks whether strong biometrics or device credential (PIN/pattern/password) are enrolled
 * and available for App Lock.
 */
fun checkBiometricAvailability(context: Context): BiometricAvailability {
    val authenticators =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
    return when (BiometricManager.from(context).canAuthenticate(authenticators)) {
        BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.AVAILABLE
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricAvailability.NONE_ENROLLED
        else -> BiometricAvailability.UNAVAILABLE
    }
}
