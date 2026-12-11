package com.ivy.data.db.dao.write

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.ivy.data.db.entity.CaptureRuleEntity
import java.util.UUID

@Dao
interface WriteCaptureRuleDao {

    @Upsert
    suspend fun save(value: CaptureRuleEntity)

    @Upsert
    suspend fun saveMany(values: List<CaptureRuleEntity>)

    @Query("DELETE FROM capture_rules WHERE id = :id")
    suspend fun deleteById(id: UUID)

    @Query("DELETE FROM capture_rules WHERE accountId = :accountId")
    suspend fun deleteAllByAccount(accountId: UUID)

    @Query("DELETE FROM capture_rules")
    suspend fun deleteAll()
}
