package com.tgdrive.core.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.tgdrive.core.db.entity.FaceClusterEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FaceClusterDao {
    @Query("SELECT * FROM face_clusters ORDER BY created_at_ms DESC")
    fun observeAll(): Flow<List<FaceClusterEntity>>

    @Query("SELECT * FROM face_clusters ORDER BY created_at_ms DESC")
    suspend fun getAll(): List<FaceClusterEntity>

    @Query("SELECT * FROM face_clusters WHERE cluster_id = :clusterId ORDER BY created_at_ms DESC")
    suspend fun getByCluster(clusterId: String): List<FaceClusterEntity>

    @Query("SELECT * FROM face_clusters WHERE chat_id = :chatId AND message_id = :messageId")
    suspend fun getForMedia(chatId: Long, messageId: Long): List<FaceClusterEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<FaceClusterEntity>)

    @Query("UPDATE face_clusters SET cluster_name = :newName WHERE cluster_id = :clusterId")
    suspend fun renameCluster(clusterId: String, newName: String)

    @Query("UPDATE face_clusters SET cluster_id = :targetClusterId, cluster_name = :targetName WHERE cluster_id = :sourceClusterId")
    suspend fun mergeClusters(sourceClusterId: String, targetClusterId: String, targetName: String)

    @Query("DELETE FROM face_clusters WHERE chat_id = :chatId AND message_id = :messageId")
    suspend fun deleteForMedia(chatId: Long, messageId: Long)

    @Transaction
    suspend fun replaceForMedia(chatId: Long, messageId: Long, entities: List<FaceClusterEntity>) {
        deleteForMedia(chatId, messageId)
        if (entities.isNotEmpty()) {
            insertAll(entities)
        }
    }

    @Query("DELETE FROM face_clusters")
    suspend fun clear()
}
