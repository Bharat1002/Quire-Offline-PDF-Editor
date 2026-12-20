package com.quire.pdf.feature.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.database.PreferencesRepository
import com.quire.pdf.core.model.ReadingMode
import com.quire.pdf.core.model.ThemeMode
import com.quire.pdf.core.ui.util.formatFileSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ViewModel for Quire's Settings, Live Privacy Proof, Storage Hygiene, and App Lock configuration.
 */
class SettingsViewModel(
    private val preferencesRepository: PreferencesRepository,
    private val stagingStore: StagingAndPendingStore,
    private val dispatchers: QuireDispatchers,
    private val privacyProofInspector: () -> PrivacyProofStatus,
    private val biometricAvailabilityChecker: () -> BiometricAvailability,
) : ViewModel() {

    private data class DiagnosticsState(
        val disposableCacheBytes: Long = 0L,
        val isClearingCache: Boolean = false,
        val privacyProof: PrivacyProofStatus = PrivacyProofStatus(
            requestedNetworkPermissions = emptyList(),
            totalRequestedPermissions = 0,
        ),
        val biometricAvailability: BiometricAvailability = BiometricAvailability.UNAVAILABLE,
    )

    private val diagnosticsState = MutableStateFlow(DiagnosticsState())
    private val _events = Channel<SettingsEvent>(Channel.BUFFERED)
    val events: Flow<SettingsEvent> = _events.receiveAsFlow()

    val uiState: StateFlow<SettingsUiState> = combine(
        preferencesRepository.preferences,
        diagnosticsState,
    ) { prefs, diagnostics ->
        SettingsUiState(
            preferences = prefs,
            disposableCacheBytes = diagnostics.disposableCacheBytes,
            isClearingCache = diagnostics.isClearingCache,
            privacyProof = diagnostics.privacyProof,
            biometricAvailability = diagnostics.biometricAvailability,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState(),
    )

    init {
        refreshDiagnostics()
    }

    /**
     * Re-queries live disposable cache size, PackageManager permission proof, and
     * biometric/device-credential enrollment state. Safe to call on resume.
     */
    fun refreshDiagnostics() {
        viewModelScope.launch {
            val (cacheBytes, proof, biometric) = withContext(dispatchers.io) {
                Triple(
                    stagingStore.calculateDisposableCacheBytes(),
                    privacyProofInspector(),
                    biometricAvailabilityChecker(),
                )
            }
            diagnosticsState.update {
                it.copy(
                    disposableCacheBytes = cacheBytes.coerceAtLeast(0L),
                    privacyProof = proof,
                    biometricAvailability = biometric,
                )
            }
        }
    }

    fun onThemeModeSelected(mode: ThemeMode) {
        viewModelScope.launch {
            withContext(dispatchers.io) {
                preferencesRepository.updateThemeMode(mode)
            }
        }
    }

    fun onDynamicColorChanged(enabled: Boolean) {
        viewModelScope.launch {
            withContext(dispatchers.io) {
                preferencesRepository.updateDynamicColor(enabled)
            }
        }
    }

    fun onDefaultReadingModeSelected(mode: ReadingMode) {
        viewModelScope.launch {
            withContext(dispatchers.io) {
                preferencesRepository.updateDefaultReadingMode(mode)
            }
        }
    }

    fun onKeepScreenOnChanged(enabled: Boolean) {
        viewModelScope.launch {
            withContext(dispatchers.io) {
                preferencesRepository.updateKeepScreenOn(enabled)
            }
        }
    }

    fun onHideFromRecentsChanged(enabled: Boolean) {
        viewModelScope.launch {
            withContext(dispatchers.io) {
                preferencesRepository.updateHideFromRecents(enabled)
            }
        }
    }

    fun onAppLockChanged(enabled: Boolean) {
        viewModelScope.launch {
            if (!enabled) {
                withContext(dispatchers.io) {
                    preferencesRepository.updateAppLockEnabled(false)
                }
                return@launch
            }

            val availability = withContext(dispatchers.io) {
                biometricAvailabilityChecker()
            }
            diagnosticsState.update { it.copy(biometricAvailability = availability) }

            when (availability) {
                BiometricAvailability.AVAILABLE -> {
                    withContext(dispatchers.io) {
                        preferencesRepository.updateAppLockEnabled(true)
                    }
                }

                BiometricAvailability.NONE_ENROLLED -> {
                    _events.send(
                        SettingsEvent.ShowSnackbar(
                            "Set up a screen lock or biometric in Android Settings to enable App Lock.",
                        ),
                    )
                }

                BiometricAvailability.UNAVAILABLE -> {
                    _events.send(
                        SettingsEvent.ShowSnackbar(
                            "Biometric or device credential lock is unavailable on this device.",
                        ),
                    )
                }
            }
        }
    }

    /**
     * Clears disposable caches (thumbnails, scratch, import spools) without touching
     * durable pending exports or saved signatures.
     */
    fun onClearDisposableCache() {
        if (diagnosticsState.value.isClearingCache) return
        viewModelScope.launch {
            diagnosticsState.update { it.copy(isClearingCache = true) }
            try {
                val (freedBytes, remainingBytes) = withContext(dispatchers.io) {
                    val freed = stagingStore.clearDisposableCaches()
                    LocalCoverThumbnailCache.evictAll()
                    val remaining = stagingStore.calculateDisposableCacheBytes()
                    freed to remaining
                }
                diagnosticsState.update {
                    it.copy(
                        disposableCacheBytes = remainingBytes.coerceAtLeast(0L),
                        isClearingCache = false,
                    )
                }
                val message = if (freedBytes > 0L) {
                    "Cleared ${formatFileSize(freedBytes)} of temporary cache. Pending exports and saved signatures were kept."
                } else {
                    "Temporary cache is already empty."
                }
                _events.send(SettingsEvent.ShowSnackbar(message))
            } catch (ce: CancellationException) {
                diagnosticsState.update { it.copy(isClearingCache = false) }
                throw ce
            }
        }
    }

    companion object {
        fun factory(
            context: Context,
            preferencesRepository: PreferencesRepository,
            stagingStore: StagingAndPendingStore,
            dispatchers: QuireDispatchers,
        ): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
                        "Unknown ViewModel class: ${modelClass.name}"
                    }
                    return SettingsViewModel(
                        preferencesRepository = preferencesRepository,
                        stagingStore = stagingStore,
                        dispatchers = dispatchers,
                        privacyProofInspector = { inspectAppPrivacyProof(appContext) },
                        biometricAvailabilityChecker = { checkBiometricAvailability(appContext) },
                    ) as T
                }
            }
        }
    }
}
