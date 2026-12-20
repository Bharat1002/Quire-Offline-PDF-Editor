package com.quire.pdf.core.database

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.ReadingMode
import com.quire.pdf.core.model.ThemeMode
import com.quire.pdf.core.model.UserPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PreferencesRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val scopesToCancel = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        scopesToCancel.forEach { it.cancel() }
        scopesToCancel.clear()
    }

    private fun newDataStoreScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopesToCancel += it }

    @Test
    fun preferences_emitsDefaultsAndPersistsEveryToggle() = runBlocking {
        val prefsFile = File(tempFolder.newFolder("ds_normal"), "quire_test.preferences_pb")
        val dataStore = DataStorePreferencesRepository.createDataStore(
            produceFile = { prefsFile },
            scope = newDataStoreScope(),
        )
        val repository = DataStorePreferencesRepository(dataStore)

        repository.preferences.test {
            assertThat(awaitItem()).isEqualTo(UserPreferences())

            repository.updateThemeMode(ThemeMode.DARK)
            assertThat(awaitItem().themeMode).isEqualTo(ThemeMode.DARK)

            repository.updateDynamicColor(false)
            assertThat(awaitItem().useDynamicColor).isFalse()

            repository.updateDefaultReadingMode(ReadingMode.SEPIA)
            assertThat(awaitItem().defaultReadingMode).isEqualTo(ReadingMode.SEPIA)

            repository.updateKeepScreenOn(true)
            assertThat(awaitItem().keepScreenOnWhileReading).isTrue()

            repository.updateHideFromRecents(true)
            assertThat(awaitItem().hideFromRecentsScreenshot).isTrue()

            repository.updateAppLockEnabled(true)
            val finalState = awaitItem()
            assertThat(finalState).isEqualTo(
                UserPreferences(
                    themeMode = ThemeMode.DARK,
                    useDynamicColor = false,
                    defaultReadingMode = ReadingMode.SEPIA,
                    keepScreenOnWhileReading = true,
                    hideFromRecentsScreenshot = true,
                    appLockEnabled = true,
                ),
            )

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun corruptDataStoreFile_recoversGracefullyWithDefaultsAndAllowsSubsequentWrites() = runBlocking {
        val prefsFile = File(tempFolder.newFolder("ds_corrupt"), "corrupt.preferences_pb").apply {
            // Invalid protobuf wire bytes that trigger CorruptionException
            writeBytes(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00, 0x7F, 0x42))
        }

        val dataStore = DataStorePreferencesRepository.createDataStore(
            produceFile = { prefsFile },
            scope = newDataStoreScope(),
        )
        val repository = DataStorePreferencesRepository(dataStore)

        val recovered = repository.preferences.first()
        assertThat(recovered).isEqualTo(UserPreferences())

        // Verify store remains healthy for subsequent writes after recovery
        repository.updateDefaultReadingMode(ReadingMode.DARK_SMART_INVERT)
        assertThat(repository.preferences.first().defaultReadingMode)
            .isEqualTo(ReadingMode.DARK_SMART_INVERT)
    }

    @Test
    fun dataStoreIoException_emitsDefaultPreferencesGracefully() = runBlocking {
        val failingDataStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow {
                throw IOException("Simulated disk read error")
            }

            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                throw IOException("Simulated disk write error")
            }
        }
        val repository = DataStorePreferencesRepository(failingDataStore)

        val emitted = repository.preferences.first()
        assertThat(emitted).isEqualTo(UserPreferences())
    }
}
