package com.tgdrive.core.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "smart_rules")
data class SmartRuleEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "trigger_kind") val triggerKind: String,
    @ColumnInfo(name = "condition_pattern") val conditionPattern: String,
    @ColumnInfo(name = "action_kind") val actionKind: String,
    @ColumnInfo(name = "action_target") val actionTarget: String,
    @ColumnInfo(name = "enabled") val enabled: Boolean = true,
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long = System.currentTimeMillis(),
)
