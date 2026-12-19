package com.ivy.capture.engine

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber
import java.time.Instant

/**
 * Parses and stores one captured alert outside the broadcast receiver and outside its ~10s budget.
 * WorkManager persists the request, so process death or a slow database open no longer loses an SMS.
 */
@HiltWorker
class CaptureWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        private val processor: CaptureProcessor,
        private val notifier: CaptureNotifier,
    ) : CoroutineWorker(appContext, params) {
        override suspend fun doWork(): Result {
            CaptureDiagnostics.recordProcessed(applicationContext)
            val sender = inputData.getString(KEY_SENDER).orEmpty()
            val body = inputData.getString(KEY_BODY).orEmpty()
            val receivedAt =
                Instant.ofEpochMilli(
                    inputData.getLong(KEY_RECEIVED_AT, System.currentTimeMillis()),
                )
            if (body.isBlank()) return Result.success()

            return try {
                val outcome =
                    processor.capture(
                        source = CaptureSource.SMS,
                        sender = sender,
                        body = body,
                        receivedAt = receivedAt,
                    )
                when (outcome) {
                    is CaptureOutcome.Stored -> {
                        notifier.notifyPending(processor.countPending())
                    }

                    is CaptureOutcome.AutoApproved -> {
                        Timber.d("SMS capture auto-approved: %s", outcome.transactionId)
                        notifier.notifyPending(processor.countPending())
                    }

                    is CaptureOutcome.Rejected -> {
                        Timber.d("SMS capture rejected: %s", outcome.reason)
                    }

                    CaptureOutcome.Duplicate -> {
                        Timber.d("SMS capture duplicate")
                    }

                    CaptureOutcome.Ignored -> {
                        Unit
                    }
                }
                // Recover any raw rows left staged by an earlier killed worker.
                runCatching { processor.recoverReceived() }
                    .onFailure { Timber.e(it, "Could not recover staged SMS captures") }
                Result.success()
            } catch (e: Exception) {
                Timber.e(e, "SMS capture failed (attempt %d)", runAttemptCount)
                if (runAttemptCount < MAX_ATTEMPTS) {
                    Result.retry()
                } else {
                    CaptureDiagnostics.recordProcessingFailure(
                        applicationContext,
                        "${e.javaClass.simpleName}: ${e.message.orEmpty()}",
                    )
                    Result.failure()
                }
            }
        }

        companion object {
            private const val MAX_ATTEMPTS = 5
            private const val KEY_SENDER = "sender"
            private const val KEY_BODY = "body"
            private const val KEY_RECEIVED_AT = "receivedAt"

            /** WorkManager's Data cap is 10 KB; a long body is truncated, never the amount. */
            private const val MAX_BODY_LENGTH = 1800

            fun enqueue(
                context: Context,
                sender: String,
                body: String,
                receivedAt: Long,
            ) {
                val data =
                    Data
                        .Builder()
                        .putString(KEY_SENDER, sender.take(256))
                        .putString(KEY_BODY, body.take(MAX_BODY_LENGTH))
                        .putLong(KEY_RECEIVED_AT, receivedAt)
                        .build()

                // Expedited: the job must run while the message is still fresh, even in Doze.
                // Falls back to a normal job when the expedited quota is spent.
                val request =
                    OneTimeWorkRequestBuilder<CaptureWorker>()
                        .setInputData(data)
                        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        .build()

                // Identical deliveries collapse into one work item.
                val uniqueName = "sms_capture_${sender}_${receivedAt}_${body.hashCode()}"
                WorkManager
                    .getInstance(context.applicationContext)
                    .enqueueUniqueWork(uniqueName, ExistingWorkPolicy.KEEP, request)
            }
        }
    }
