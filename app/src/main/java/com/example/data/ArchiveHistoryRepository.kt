package com.example.data

import kotlinx.coroutines.flow.Flow

class ArchiveHistoryRepository(private val dao: ArchiveHistoryDao) {
    val history: Flow<List<ArchiveHistoryEntity>> = dao.observeAll()

    suspend fun record(entry: ArchiveHistoryEntity) {
        dao.insert(entry)
    }

    suspend fun delete(id: Long) {
        dao.deleteById(id)
    }

    suspend fun clearAll() {
        dao.clearAll()
    }
}
