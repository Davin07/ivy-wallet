package com.ivy.cards.engine

import com.ivy.base.model.TransactionType
import com.ivy.base.time.TimeProvider
import com.ivy.data.db.dao.read.TransactionDao
import com.ivy.data.db.entity.TransactionEntity
import com.ivy.data.model.Account
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Builds the statement view for a card account from the transactions already in Ivy.
 * Nothing is stored: the numbers are derived, so a corrected transaction fixes the bill.
 */
@Singleton
class CardStatementUseCase @Inject constructor(
    private val transactionDao: TransactionDao,
    private val timeProvider: TimeProvider,
) {

    suspend fun calculate(account: Account): CardStatement {
        val zone = timeProvider.getZoneId()
        val today = timeProvider.localDateNow()
        val lastWindow = StatementCycle.lastClosedWindow(today, account.statementDay)
        val currentWindow = StatementCycle.windowContaining(today, account.statementDay)

        val lastTransactions = transactionsBetween(account.id.value, lastWindow, zone)
        val currentTransactions = transactionsBetween(account.id.value, currentWindow, zone)

        return CardStatement(
            lastWindow = lastWindow,
            lastSpend = lastTransactions.sumOf { it.spend() },
            lastCredits = lastTransactions.sumOf { it.credit() },
            currentWindow = currentWindow,
            currentSpend = currentTransactions.sumOf { it.spend() },
            currentCredits = currentTransactions.sumOf { it.credit() },
            outstanding = outstanding(account.id.value),
            paidAfterStatement = paidAfterStatement(account.id.value, lastWindow),
            daysToCutoff = CardReminderSchedule.daysUntilCutoff(today, account.statementDay),
            expectedBill = (currentTransactions.sumOf { it.spend() } -
                currentTransactions.sumOf { it.credit() }).coerceAtLeast(0.0),
        )
    }

    private suspend fun transactionsBetween(
        accountId: UUID,
        window: StatementWindow,
        zone: ZoneId,
    ): List<TransactionEntity> = transactionDao.findAllByAccountAndBetween(
        accountId = accountId,
        startDate = window.start.startOfDay(zone),
        endDate = window.endExclusive.startOfDay(zone).minusMillis(1),
    )

    /**
     * Positive when money is owed: spends and transfers out, minus income and bill payments in.
     * A card account's balance is the negative of this.
     */
    private suspend fun outstanding(accountId: UUID): Double {
        val now = timeProvider.utcNow()
        val outgoing = transactionDao.findAllByAccountAndBetween(accountId, Instant.EPOCH, now)
        val incoming = transactionDao.findAllToAccountAndBetween(accountId, Instant.EPOCH, now)

        var owed = 0.0
        for (transaction in outgoing) {
            when (transaction.type) {
                TransactionType.EXPENSE -> owed += transaction.amount
                TransactionType.INCOME -> owed -= transaction.amount
                TransactionType.TRANSFER -> owed += transaction.amount
            }
        }
        for (transaction in incoming) {
            if (transaction.type == TransactionType.TRANSFER) {
                owed -= transaction.toAmount ?: transaction.amount
            }
        }
        return owed.coerceAtLeast(0.0)
    }

    private suspend fun paidAfterStatement(accountId: UUID, lastWindow: StatementWindow): Double {
        val zone = timeProvider.getZoneId()
        val payments = transactionDao.findAllToAccountAndBetween(
            toAccountId = accountId,
            startDate = lastWindow.endExclusive.startOfDay(zone),
            endDate = timeProvider.utcNow(),
        )
        return payments
            .filter { it.type == TransactionType.TRANSFER }
            .sumOf { it.toAmount ?: it.amount }
    }

    private fun TransactionEntity.spend(): Double =
        if (type == TransactionType.EXPENSE) amount else 0.0

    private fun TransactionEntity.credit(): Double =
        if (type == TransactionType.INCOME) amount else 0.0

    private fun LocalDate.startOfDay(zone: ZoneId): Instant =
        atStartOfDay(zone).toInstant()
}
