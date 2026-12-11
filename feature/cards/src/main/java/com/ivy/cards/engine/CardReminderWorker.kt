package com.ivy.cards.engine

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ivy.base.time.TimeProvider
import com.ivy.data.repository.AccountRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber

/**
 * Runs once a day and, for every card whose statement closed today, posts the bill estimate.
 *
 * Deliberately silent on every other day: a reminder that fires on a random day is noise.
 */
@HiltWorker
class CardReminderWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val accountRepository: AccountRepository,
    private val statementUseCase: CardStatementUseCase,
    private val timeProvider: TimeProvider,
    private val notifier: CardNotifier,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = try {
        val today = timeProvider.localDateNow()

        accountRepository.findAll()
            .filter { it.isCreditCard }
            .filter { CardReminderSchedule.isCutoffDay(today, it.statementDay) }
            .forEach { card ->
                val statement = statementUseCase.calculate(card)
                if (statement.lastNet > 0.0) {
                    notifier.notifyStatementClosed(card, statement.lastNet)
                }
            }

        Result.success()
    } catch (e: Exception) {
        Timber.e(e, "Card statement reminder failed")
        if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
    }
}
