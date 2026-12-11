package com.ivy.data.db.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds the SMS capture staging queue and the per-sender account rules.
 *
 * Staging (instead of writing straight to `transactions`) keeps every balance change auditable:
 * a capture is only promoted to a real transaction after review or auto-approval.
 */
class Migration130to131_SmsCapture : Migration(130, 131) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `sms_captures` (
                `id` TEXT NOT NULL,
                `sender` TEXT NOT NULL,
                `senderKey` TEXT NOT NULL,
                `body` TEXT NOT NULL,
                `receivedAt` INTEGER NOT NULL,
                `fingerprint` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `direction` TEXT,
                `amountPaise` INTEGER,
                `payee` TEXT,
                `referenceId` TEXT,
                `bankName` TEXT,
                `accountTail` TEXT,
                `note` TEXT,
                `accountId` TEXT,
                `categoryId` TEXT,
                `ruleId` TEXT,
                `transactionId` TEXT,
                `rejectReason` TEXT,
                `confidence` REAL NOT NULL,
                `isTransfer` INTEGER NOT NULL,
                `excludeFromSpend` INTEGER NOT NULL,
                `resolvedAt` INTEGER,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_sms_captures_fingerprint` " +
                "ON `sms_captures` (`fingerprint`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_sms_captures_status_receivedAt` " +
                "ON `sms_captures` (`status`, `receivedAt`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_sms_captures_referenceId` " +
                "ON `sms_captures` (`referenceId`)"
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `capture_rules` (
                `id` TEXT NOT NULL,
                `senderKey` TEXT NOT NULL,
                `accountTail` TEXT NOT NULL,
                `accountId` TEXT NOT NULL,
                `categoryId` TEXT,
                `autoApprove` INTEGER NOT NULL,
                `approvedCount` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_capture_rules_senderKey_accountTail` " +
                "ON `capture_rules` (`senderKey`, `accountTail`)"
        )
    }
}
