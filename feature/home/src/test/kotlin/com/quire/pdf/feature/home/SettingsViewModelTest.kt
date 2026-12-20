package com.quire.pdf.feature.home

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.ReadingMode
import com.quire.pdf.core.model.ThemeMode
import com.quire.pdf.core.testing.FakePreferencesRepository
import com.quire.pdf.core.testing.FakeStagingAndPendingStore
import com.quire.pdf.core.testing.MainDispatcherRule
import com.quire.pdf.core.testing.TestQuireDispatchers
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var preferencesRepository: FakePreferencesRepository
    private lateinit var stagingStore: FakeStagingAndPendingStore
    private lateinit var dispatchers: TestQuireDispatchers

    private var biometricAvailability: BiometricAvailability = BiometricAvailability.AVAILABLE
    private var privacyProof: PrivacyProofStatus = PrivacyProofStatus(
        requestedNetworkPermissions = emptyList(),
        totalRequestedPermissions = 0,
    )

    @Before
    fun setUp() {
        preferencesRepository = FakePreferencesRepository()
        stagingStore = FakeStagingAndPendingStore(tempFolder.newFolder("settings_staging"))
        dispatchers = TestQuireDispatchers(mainDispatcherRule.dispatcher)
        biometricAvailability = BiometricAvailability.AVAILABLE
        privacyProof = PrivacyProofStatus(
            requestedNetworkPermissions = emptyList(),
            totalRequestedPermissions = 0,
        )
    }

    private fun createViewModel(): SettingsViewModel = SettingsViewModel(
        preferencesRepository = preferencesRepository,
        stagingStore = stagingStore,
        dispatchers = dispatchers,
        privacyProofInspector = { privacyProof },
        biometricAvailabilityChecker = { biometricAvailability },
    )

    @Test
    fun allPreferenceToggles_persistAndUpdateUiState() = runTest {
        val viewModel = createViewModel()

        viewModel.uiState.test {
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertThat(initial.preferences.themeMode).isEqualTo(ThemeMode.SYSTEM)
            assertThat(initial.preferences.useDynamicColor).isTrue()
            assertThat(initial.preferences.defaultReadingMode).isEqualTo(ReadingMode.STANDARD)
            assertThat(initial.preferences.keepScreenOnWhileReading).isFalse()
            assertThat(initial.preferences.hideFromRecentsScreenshot).isFalse()
            assertThat(initial.preferences.appLockEnabled).isFalse()

            viewModel.onThemeModeSelected(ThemeMode.DARK)
            viewModel.onDynamicColorChanged(false)
            viewModel.onDefaultReadingModeSelected(ReadingMode.SEPIA)
            viewModel.onKeepScreenOnChanged(true)
            viewModel.onHideFromRecentsChanged(true)
            viewModel.onAppLockChanged(true)
            advanceUntilIdle()

            val updated = expectMostRecentItem()
            assertThat(updated.preferences.themeMode).isEqualTo(ThemeMode.DARK)
            assertThat(updated.preferences.useDynamicColor).isFalse()
            assertThat(updated.preferences.defaultReadingMode).isEqualTo(ReadingMode.SEPIA)
            assertThat(updated.preferences.keepScreenOnWhileReading).isTrue()
            assertThat(updated.preferences.hideFromRecentsScreenshot).isTrue()
            assertThat(updated.preferences.appLockEnabled).isTrue()

            // Disabling app lock succeeds regardless of biometric hardware status
            biometricAvailability = BiometricAvailability.UNAVAILABLE
            viewModel.onAppLockChanged(false)
            advanceUntilIdle()

            val disabledLock = expectMostRecentItem()
            assertThat(disabledLock.preferences.appLockEnabled).isFalse()

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun appLockToggle_preventsEnablingWhenBiometricNotEnrolled() = runTest {
        biometricAvailability = BiometricAvailability.NONE_ENROLLED
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onAppLockChanged(true)
            advanceUntilIdle()

            val event = awaitItem() as SettingsEvent.ShowSnackbar
            assertThat(event.message).contains("screen lock")
            assertThat(viewModel.uiState.value.preferences.appLockEnabled).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun appLockToggle_preventsEnablingWhenBiometricUnavailable() = runTest {
        biometricAvailability = BiometricAvailability.UNAVAILABLE
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onAppLockChanged(true)
            advanceUntilIdle()

            val event = awaitItem() as SettingsEvent.ShowSnackbar
            assertThat(event.message).contains("unavailable")
            assertThat(viewModel.uiState.value.preferences.appLockEnabled).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun clearDisposableCache_updatesBytesToZeroEmitsSnackbarAndPreservesPendingOutputs() = runTest {
        stagingStore.disposableBytes = 4_096L
        val durablePending = PendingPdfOutput(
            id = "durable-1",
            suggestedFileName = "Important_Signed.pdf",
            byteSize = 9_000L,
            pageCount = 2,
            createdEpochMs = 1_000L,
            operationLabel = "Annotate PDF",
        )
        stagingStore.pending[durablePending.id] = durablePending

        val viewModel = createViewModel()

        viewModel.uiState.test {
            advanceUntilIdle()
            val beforeClear = expectMostRecentItem()
            assertThat(beforeClear.disposableCacheBytes).isEqualTo(4_096L)

            viewModel.events.test {
                viewModel.onClearDisposableCache()
                advanceUntilIdle()

                val firstSnackbar = awaitItem() as SettingsEvent.ShowSnackbar
                assertThat(firstSnackbar.message).contains("4.0 KB")
                assertThat(firstSnackbar.message).contains("Pending exports")

                // Calling clear again when already empty reports honestly
                viewModel.onClearDisposableCache()
                advanceUntilIdle()

                val secondSnackbar = awaitItem() as SettingsEvent.ShowSnackbar
                assertThat(secondSnackbar.message).contains("already empty")
                cancelAndIgnoreRemainingEvents()
            }

            val afterClear = expectMostRecentItem()
            assertThat(afterClear.disposableCacheBytes).isEqualTo(0L)
            assertThat(afterClear.isClearingCache).isFalse()

            // Durable pending exports MUST never be deleted by clearing disposable cache
            assertThat(stagingStore.listPendingOutputs()).containsExactly(durablePending)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun livePrivacyProof_inspectsPackageManagerAndVerifiesZeroNetworkPermissions() = runTest {
        val context: Context = ApplicationProvider.getApplicationContext()
        val liveProof = inspectAppPrivacyProof(context)
        assertThat(liveProof.isZeroNetworkVerified).isTrue()
        assertThat(liveProof.requestedNetworkPermissions).isEmpty()

        privacyProof = liveProof
        val viewModel = createViewModel()
        viewModel.uiState.test {
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertThat(state.privacyProof.isZeroNetworkVerified).isTrue()
            assertThat(state.privacyProof.requestedNetworkPermissions).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }
}
