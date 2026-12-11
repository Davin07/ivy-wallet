package com.ivy.cards.engine

import java.time.LocalDate

/**
 * When to remind about a bill.
 *
 * Single source of truth for both the daily worker and the screen copy, so "closes today"
 * can never disagree with the notification that fired today.
 */
object CardReminderSchedule {

    /** True when a statement for [statementDay] closed on [today]. */
    fun isCutoffDay(today: LocalDate, statementDay: Int): Boolean =
        today.dayOfMonth == StatementCycle.clampDay(statementDay)

    /** Whole days from [today] until the next cut-off; 0 when it is today. */
    fun daysUntilCutoff(today: LocalDate, statementDay: Int): Long {
        if (isCutoffDay(today, statementDay)) return 0
        val window = StatementCycle.windowContaining(today, statementDay)
        return java.time.temporal.ChronoUnit.DAYS.between(today, window.endExclusive)
    }
}
