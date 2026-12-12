package com.ivy.data.db.dao.read

import androidx.room.Dao
import androidx.room.Query
import com.ivy.data.db.entity.SmsCaptureEntity
import com.ivy.data.model.capture.CaptureStatus
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.util.UUID

@Dao
interface CaptureDao {

    @Query("SELECT * FROM sms_captures WHERE id = :id")
    suspend fun findById(id: UUID): SmsCaptureEntity?

    @Query("SELECT * FROM sms_captures WHERE fingerprint = :fingerprint")
    suspend fun findByFingerprint(fingerprint: String): SmsCaptureEntity?

    @Query("SELECT * FROM sms_captures WHERE referenceId = :referenceId LIMIT 1")
    suspend fun findByReferenceId(referenceId: String): SmsCaptureEntity?

    @Query("SELECT * FROM sms_captures WHERE status = :status ORDER BY receivedAt DESC")
    suspend fun findAllByStatus(status: CaptureStatus): List<SmsCaptureEntity>

    @Query("SELECT * FROM sms_captures WHERE status = :status ORDER BY receivedAt DESC")
    fun observeByStatus(status: CaptureStatus): Flow<List<SmsCaptureEntity>>

    @Query("SELECT COUNT(*) FROM sms_captures WHERE status = :status")
    fun observeCount(status: CaptureStatus): Flow<Int>

    @Query("SELECT COUNT(*) FROM sms_captures WHERE status = :status")
    suspend fun countByStatus(status: CaptureStatus): Int

    /** Rejected messages are diagnostics, not history: keep a short tail of them. */
    @Query(
        """
        DELETE FROM sms_captures
        WHERE status = 'REJECTED'
          AND id NOT IN (
              SELECT id FROM sms_captures WHERE status = 'REJECTED'
              ORDER BY receivedAt DESC LIMIT 30
          )
        """
    )
    suspend fun pruneRejected()

    /** Used to collapse a re-delivered SMS that produced a different fingerprint. */
    @Query(
        """
        SELECT * FROM sms_captures
        WHERE senderKey = :senderKey
          AND amountPaise = :amountPaise
          AND receivedAt BETWEEN :from AND :to
        """
    )
    suspend fun findAllWithin(
        senderKey: String,
        amountPaise: Long,
        from: Instant,
        to: Instant,
    ): List<SmsCaptureEntity>
}
