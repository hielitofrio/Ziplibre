package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ArchiveHistoryDao {
    @Query("SELECT * FROM archive_history ORDER BY timestampMillis DESC")
    fun observeAll(): Flow<List<ArchiveHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ArchiveHistoryEntity): Long

    @Query("DELETE FROM archive_history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM archive_history")
    suspend fun clearAll()
}
