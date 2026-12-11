package com.ivy.cards.engine

import java.time.LocalDate

/**
 * A card statement period: `[start, endExclusive)`.
 *
 * Cut-off days are clamped to 1..28 so a period never lands on a day that some month lacks.
 */
data class StatementWindow(
    val start: LocalDate,
    val endExclusive: LocalDate,
) {
    val lastDay: LocalDate
        get() = endExclusive.minusDays(1)
}

object StatementCycle {

    const val MIN_DAY = 1
    const val MAX_DAY = 28

    fun clampDay(day: Int): Int = day.coerceIn(MIN_DAY, MAX_DAY)

    /** The period that contains [date]. */
    fun windowContaining(date: LocalDate, statementDay: Int): StatementWindow {
        val day = clampDay(statementDay)
        val start = if (date.dayOfMonth >= day) {
            date.withDayOfMonth(day)
        } else {
            date.minusMonths(1).withDayOfMonth(day)
        }
        return StatementWindow(start, start.plusMonths(1).withDayOfMonth(day))
    }

    /** The period that closed most recently before [date] — the one a bill is issued for. */
    fun lastClosedWindow(date: LocalDate, statementDay: Int): StatementWindow {
        val day = clampDay(statementDay)
        val end = windowContaining(date, day).start
        return StatementWindow(end.minusMonths(1).withDayOfMonth(day), end)
    }
}
