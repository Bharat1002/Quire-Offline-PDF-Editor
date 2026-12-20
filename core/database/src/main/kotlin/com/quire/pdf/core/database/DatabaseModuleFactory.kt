package com.quire.pdf.core.database

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/**
 * Local persistence dependency bundle owned by `:app`'s `QuireAppContainer`.
 */
data class DatabaseDependencies(
    val database: QuireDatabase,
    val recentDocumentRepository: RecentDocumentRepository,
    val bookmarkRepository: BookmarkRepository,
    val signatureRepository: SignatureRepository,
    val preferencesRepository: PreferencesRepository,
)

/**
 * Constructor-injected factory creating Quire's local Room database, DataStore preferences,
 * and all four repository implementations (no Hilt, no WorkManager).
 */
class DatabaseModuleFactory(
    applicationContext: Context,
    private val stagingStore: StagingAndPendingStore,
    private val dispatchers: QuireDispatchers,
) {
    private val appContext: Context = applicationContext.applicationContext

    fun createDatabase(): QuireDatabase =
        Room.databaseBuilder(
            appContext,
            QuireDatabase::class.java,
            QuireDatabase.DATABASE_NAME,
        ).build()

    fun createPreferencesDataStore(
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatchers.io),
    ): DataStore<Preferences> =
        DataStorePreferencesRepository.createDataStore(
            context = appContext,
            scope = scope,
        )

    fun createRecentDocumentRepository(
        database: QuireDatabase,
    ): RecentDocumentRepository =
        RoomRecentDocumentRepository(
            database = database,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
        )

    fun createBookmarkRepository(
        database: QuireDatabase,
    ): BookmarkRepository =
        RoomBookmarkRepository(
            database = database,
            dispatchers = dispatchers,
        )

    fun createSignatureRepository(
        database: QuireDatabase,
    ): SignatureRepository =
        LocalSignatureRepository(
            database = database,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
        )

    fun createPreferencesRepository(
        dataStore: DataStore<Preferences> = createPreferencesDataStore(),
    ): PreferencesRepository =
        DataStorePreferencesRepository(
            dataStore = dataStore,
        )

    fun create(
        preferencesScope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatchers.io),
    ): DatabaseDependencies {
        val database = createDatabase()
        val dataStore = createPreferencesDataStore(scope = preferencesScope)
        return DatabaseDependencies(
            database = database,
            recentDocumentRepository = createRecentDocumentRepository(database),
            bookmarkRepository = createBookmarkRepository(database),
            signatureRepository = createSignatureRepository(database),
            preferencesRepository = createPreferencesRepository(dataStore),
        )
    }
}
