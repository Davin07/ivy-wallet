package com.ivy.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant
import java.util.UUID

/**
 * Where bank alerts from a given sender get booked, and how much autonomy that sender earned.
 *
 * Keyed by `(senderKey, accountTail)`:
 * - `accountTail = ""` is the bank-level default (SMS without account digits, e.g. most UPI alerts).
 * - `accountTail = "1234"` scopes the rule to one account, which is what makes two accounts at the
 *   same bank work without touching the parser.
 *
 * Empty string instead of `null` is intentional: SQLite unique indices treat NULLs as distinct,
 * so two "any tail" rules for the same sender would both be legal.
 */
@Entity(
    tableName = "capture_rules",
    indices = [
        Index(
            value = ["senderKey", "accountTail"],
            unique = true,
            name = "index_capture_rules_senderKey_accountTail"
        )
    ]
)
data class CaptureRuleEntity(
    @PrimaryKey
    val id: UUID = UUID.randomUUID(),

    /** Normalized sender (DLT prefix stripped, uppercased), e.g. `HDFCBK`. */
    val senderKey: String,

    /** Last 4 digits of the account this rule applies to, or `""` for every account of that bank. */
    val accountTail: String,

    val accountId: UUID,

    /** Pre-selected category for this sender; still editable per capture. */
    val categoryId: UUID? = null,

    /** When true, matching captures are written straight to `transactions` without review. */
    val autoApprove: Boolean = false,

    /** How many captures from this rule the user has confirmed. Drives the auto-approve prompt. */
    val approvedCount: Int = 0,

    val createdAt: Instant = Instant.now(),
)
