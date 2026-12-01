package com.tgdrive.core.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.tgdrive.core.db.entity.PinnedSmartFolderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PinnedSmartFolderDao {
    @Query("SELECT * FROM pinned_smart_folders ORDER BY created_at_ms DESC")
    fun observeAll(): Flow<List<PinnedSmartFolderEntity>>

    @Query("SELECT * FROM pinned_smart_folders ORDER BY created_at_ms DESC")
    suspend fun getAll(): List<PinnedSmartFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(folder: PinnedSmartFolderEntity)

    @Query("DELETE FROM pinned_smart_folders WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM pinned_smart_folders")
    suspend fun clear()
}
