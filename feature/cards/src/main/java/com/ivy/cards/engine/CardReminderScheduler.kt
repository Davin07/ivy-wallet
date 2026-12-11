package com.ivy.cards.engine

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Schedules [CardReminderWorker]: once a day shortly after nine, plus a catch-up run on every
 * app launch.
 *
 * - The catch-up matters because a daily job is only approximately daily: Doze can delay it, and
 *   opening the app is exactly when a reminder is useful.
 * - The periodic job uses `CANCEL_AND_REENQUEUE` rather than `KEEP`/`UPDATE`: WorkManager treats
 *   `FAILED` periodic work as terminal, and `UPDATE` keeps that state, which would silently kill
 *   the reminder forever.
 */
@Singleton
class CardReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun schedule() {
        val workManager = WorkManager.getInstance(context.applicationContext)

        workManager.enqueueUniqueWork(
            CATCH_UP_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<CardReminderWorker>().build(),
        )

        val now = LocalDateTime.now()
        var nextRun = now.toLocalDate().atTime(REMINDER_TIME)
        if (!nextRun.isAfter(now)) nextRun = nextRun.plusDays(1)
        val delayMillis = Duration.between(now, nextRun).toMillis().coerceAtLeast(0)

        val periodic = PeriodicWorkRequestBuilder<CardReminderWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .build()

        workManager.enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
            periodic,
        )
    }

    private companion object {
        const val WORK_NAME = "card_statement_reminders"
        const val CATCH_UP_WORK_NAME = "card_statement_catch_up"
        val REMINDER_TIME: LocalTime = LocalTime.of(9, 0)
    }
}
