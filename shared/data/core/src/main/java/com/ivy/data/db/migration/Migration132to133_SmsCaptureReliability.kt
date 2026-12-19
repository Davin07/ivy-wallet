package com.ivy.data.db.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds the parser version (so rejected messages can be re-parsed after parser updates) and the
 * possible-duplicate warning link (so a similar manual transaction is surfaced, not silently
 * treated as a duplicate).
 */
class Migration132to133_SmsCaptureReliability : Migration(132, 133) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sms_captures ADD COLUMN parserVersion INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE sms_captures ADD COLUMN possibleDuplicateOf TEXT")
    }
}
