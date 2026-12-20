package com.quire.pdf.core.database

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        RecentDocumentEntity::class,
        BookmarkEntity::class,
        SignatureEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class QuireDatabase : RoomDatabase() {
    abstract fun recentDocumentDao(): RecentDocumentDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun signatureDao(): SignatureDao

    companion object {
        const val DATABASE_NAME: String = "quire_local.db"
    }
}
