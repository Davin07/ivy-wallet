package com.ivy.data.db.dao.read

import androidx.room.Dao
import androidx.room.Query
import com.ivy.data.db.entity.CaptureRuleEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Dao
interface CaptureRuleDao {

    @Query("SELECT * FROM capture_rules ORDER BY senderKey ASC, accountTail ASC")
    fun observeAll(): Flow<List<CaptureRuleEntity>>

    @Query("SELECT * FROM capture_rules ORDER BY senderKey ASC, accountTail ASC")
    suspend fun findAll(): List<CaptureRuleEntity>

    @Query("SELECT * FROM capture_rules WHERE senderKey = :senderKey AND accountTail = :accountTail")
    suspend fun find(senderKey: String, accountTail: String): CaptureRuleEntity?

    @Query("SELECT * FROM capture_rules WHERE senderKey = :senderKey ORDER BY accountTail ASC")
    suspend fun findAllBySender(senderKey: String): List<CaptureRuleEntity>

    @Query("SELECT * FROM capture_rules WHERE accountId = :accountId")
    suspend fun findAllByAccount(accountId: UUID): List<CaptureRuleEntity>
}
