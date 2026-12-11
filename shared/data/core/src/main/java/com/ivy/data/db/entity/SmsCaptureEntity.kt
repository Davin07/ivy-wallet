package com.ivy.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.ivy.data.model.capture.CaptureDirection
import com.ivy.data.model.capture.CaptureStatus
import java.time.Instant
import java.util.UUID

/**
 * One incoming bank SMS, parsed and waiting for confirmation.
 *
 * This is a staging table on purpose: Ivy derives every account balance from the
 * `transactions` table, so nothing is written there until the parse is approved
 * (manually, or automatically once the sender rule has earned enough approvals).
 *
 * [fingerprint] is a content hash of sender + normalized template + amount + minute,
 * which collapses carrier re-deliveries of the same SMS.
 */
@Entity(
    tableName = "sms_captures",
    indices = [
        Index(value = ["fingerprint"], unique = true, name = "index_sms_captures_fingerprint"),
        Index(value = ["status", "receivedAt"], name = "index_sms_captures_status_receivedAt"),
        Index(value = ["referenceId"], name = "index_sms_captures_referenceId"),
    ]
)
data class SmsCaptureEntity(
    @PrimaryKey
    val id: UUID = UUID.randomUUID(),

    /** Raw originating address, e.g. `VM-HDFCBK-S`. */
    val sender: String,
    /** Normalized sender used for rule matching, e.g. `HDFCBK`. */
    val senderKey: String,
    /** Full message body (multipart parts already concatenated). */
    val body: String,
    val receivedAt: Instant,
    val fingerprint: String,
    val status: CaptureStatus,

    val direction: CaptureDirection? = null,
    /** Amount in paise, as parsed. Never a float. */
    val amountPaise: Long? = null,
    val payee: String? = null,
    val referenceId: String? = null,
    val bankName: String? = null,
    /** Last 4 digits of the account/card the alert belongs to, if the SMS has them. */
    val accountTail: String? = null,
    val note: String? = null,

    /** Account the capture will be booked to. `null` = unresolved, needs the user. */
    val accountId: UUID? = null,
    val categoryId: UUID? = null,
    val ruleId: UUID? = null,

    /** Set together with [status] = APPROVED. */
    val transactionId: UUID? = null,

    val rejectReason: String? = null,
    val confidence: Float = 0f,

    /** Self-transfers and credit-card bill payments: real money movement, but not spend. */
    val isTransfer: Boolean = false,
    val excludeFromSpend: Boolean = false,

    val resolvedAt: Instant? = null,
)
