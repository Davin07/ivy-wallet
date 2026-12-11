package com.ivy.data.db.dao.write

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.ivy.data.db.entity.SmsCaptureEntity
import com.ivy.data.model.capture.CaptureStatus
import java.util.UUID

@Dao
interface WriteCaptureDao {

    @Upsert
    suspend fun save(value: SmsCaptureEntity)

    @Upsert
    suspend fun saveMany(values: List<SmsCaptureEntity>)

    @Query("DELETE FROM sms_captures WHERE id = :id")
    suspend fun deleteById(id: UUID)

    @Query("DELETE FROM sms_captures WHERE status = :status")
    suspend fun deleteByStatus(status: CaptureStatus)

    @Query("DELETE FROM sms_captures")
    suspend fun deleteAll()
}
