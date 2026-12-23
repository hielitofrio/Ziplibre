package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [ArchiveHistoryEntity::class], version = 1, exportSchema = false)
abstract class ZipLibreDatabase : RoomDatabase() {
    abstract fun historyDao(): ArchiveHistoryDao

    companion object {
        @Volatile
        private var INSTANCE: ZipLibreDatabase? = null

        fun getInstance(context: Context): ZipLibreDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ZipLibreDatabase::class.java,
                    "ziplibre_local.db"
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
