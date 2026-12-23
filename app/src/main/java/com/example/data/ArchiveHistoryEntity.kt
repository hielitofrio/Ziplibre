package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "archive_history")
data class ArchiveHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val displayName: String,
    val formatName: String,
    val operationType: String, // "COMPRESSED" or "EXTRACTED"
    val originalSizeBytes: Long,
    val resultSizeBytes: Long,
    val entryCount: Int,
    val isEncrypted: Boolean,
    val localPath: String?,
    val destinationLabel: String?,
    val timestampMillis: Long = System.currentTimeMillis()
) {
    val savedBytes: Long
        get() = if (operationType == OPERATION_COMPRESSED) {
            (originalSizeBytes - resultSizeBytes).coerceAtLeast(0L)
        } else 0L

    val savedPercent: Int
        get() = if (operationType == OPERATION_COMPRESSED && originalSizeBytes > 0L && resultSizeBytes <= originalSizeBytes) {
            (((originalSizeBytes - resultSizeBytes) * 100L) / originalSizeBytes).toInt()
        } else 0

    companion object {
        const val OPERATION_COMPRESSED = "COMPRESSED"
        const val OPERATION_EXTRACTED = "EXTRACTED"
    }
}
