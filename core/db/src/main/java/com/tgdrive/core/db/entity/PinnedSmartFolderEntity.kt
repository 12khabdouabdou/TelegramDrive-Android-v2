package com.tgdrive.core.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "pinned_smart_folders")
data class PinnedSmartFolderEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "query") val query: String,
    @ColumnInfo(name = "icon_name") val iconName: String = "search",
    @ColumnInfo(name = "color") val color: Int = 0xFF2D8CF0.toInt(),
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long = System.currentTimeMillis(),
)
