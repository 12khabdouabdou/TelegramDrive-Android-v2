package com.tgdrive.core.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "face_clusters",
    indices = [
        Index("cluster_id"),
        Index(value = ["chat_id", "message_id"]),
        Index("created_at_ms"),
    ],
)
data class FaceClusterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "cluster_id") val clusterId: String,
    @ColumnInfo(name = "cluster_name") val clusterName: String = "",
    @ColumnInfo(name = "chat_id") val chatId: Long,
    @ColumnInfo(name = "message_id") val messageId: Long,
    @ColumnInfo(name = "embedding_csv") val embeddingCsv: String,
    @ColumnInfo(name = "face_box") val faceBox: String = "",
    @ColumnInfo(name = "is_pet") val isPet: Boolean = false,
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long = System.currentTimeMillis(),
)
