package com.tgdrive.core.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.tgdrive.core.db.entity.SmartRuleEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SmartRuleDao {
    @Query("SELECT * FROM smart_rules ORDER BY created_at_ms DESC")
    fun observeAll(): Flow<List<SmartRuleEntity>>

    @Query("SELECT * FROM smart_rules WHERE enabled = 1 ORDER BY created_at_ms ASC")
    suspend fun getEnabled(): List<SmartRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: SmartRuleEntity)

    @Query("UPDATE smart_rules SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("DELETE FROM smart_rules WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM smart_rules")
    suspend fun clear()
}
