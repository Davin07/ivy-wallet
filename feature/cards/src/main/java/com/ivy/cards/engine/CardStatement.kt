package com.ivy.cards.engine

import java.time.LocalDate

/**
 * Everything the credit-card screen shows for one card.
 *
 * [outstanding] is positive when money is owed: spends minus cashback minus bill payments.
 */
data class CardStatement(
    val lastWindow: StatementWindow,
    val lastSpend: Double,
    val lastCredits: Double,
    val currentWindow: StatementWindow,
    val currentSpend: Double,
    val currentCredits: Double,
    val outstanding: Double,
    /** Bill payments made after the last cut-off, which reduce what is still due. */
    val paidAfterStatement: Double = 0.0,
    /** Days until [nextCutoff]; 0 on the cut-off day itself. */
    val daysToCutoff: Long = 0,
    /** Best estimate of the next bill: the cycle so far, net of cashback. */
    val expectedBill: Double = 0.0,
) {
    /** What the bill for the closed period should be. */
    val lastNet: Double
        get() = (lastSpend - lastCredits).coerceAtLeast(0.0)

    /** What is still owed on the closed statement. */
    val billDue: Double
        get() = (lastNet - paidAfterStatement).coerceAtLeast(0.0)

    /** The day the next statement closes. */
    val nextCutoff: LocalDate
        get() = currentWindow.endExclusive
}
