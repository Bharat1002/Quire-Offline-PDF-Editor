package com.quire.pdf.core.database

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.UserPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DatabaseModuleFactoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun create_wiresDatabaseAndAllFourRepositoriesWithoutHiltOrWorkManager() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val stagingStore = FakeStagingAndPendingStore(tempFolder.newFolder("factory_staging"))
        val factory = DatabaseModuleFactory(
            applicationContext = context,
            stagingStore = stagingStore,
            dispatchers = TestIoDispatchers(),
        )
        val prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val deps = factory.create(preferencesScope = prefsScope)

        try {
            assertThat(deps.database).isInstanceOf(QuireDatabase::class.java)
            assertThat(deps.recentDocumentRepository).isInstanceOf(RoomRecentDocumentRepository::class.java)
            assertThat(deps.bookmarkRepository).isInstanceOf(RoomBookmarkRepository::class.java)
            assertThat(deps.signatureRepository).isInstanceOf(LocalSignatureRepository::class.java)
            assertThat(deps.preferencesRepository).isInstanceOf(DataStorePreferencesRepository::class.java)
            assertThat(deps.preferencesRepository.preferences.first()).isEqualTo(UserPreferences())
        } finally {
            deps.database.close()
            prefsScope.cancel()
        }
    }
}
