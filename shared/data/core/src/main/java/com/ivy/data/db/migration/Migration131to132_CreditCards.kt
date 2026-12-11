package com.ivy.data.db.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Marks accounts as credit cards and stores their statement cut-off day.
 *
 * A card is modelled as a normal account whose balance is the outstanding amount; these two
 * columns only drive the statement view, nothing in the balance calculation changes.
 */
class Migration131to132_CreditCards : Migration(131, 132) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE accounts ADD COLUMN isCreditCard INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE accounts ADD COLUMN statementDay INTEGER NOT NULL DEFAULT 1")
    }
}
