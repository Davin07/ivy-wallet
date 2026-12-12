package com.ivy.capture.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import timber.log.Timber

/**
 * Does almost nothing on purpose: the SMS broadcast gives us seconds, so the raw message is
 * handed to WorkManager (persisted + retried) and parsed there.
 */
class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = runCatching {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        }.getOrNull()
        if (messages.isNullOrEmpty()) return

        val sender = messages[0].displayOriginatingAddress.orEmpty()
        // Multipart alerts are split by the carrier; the body is only meaningful when joined.
        val body = messages.joinToString(separator = "") { it.displayMessageBody.orEmpty() }
        val receivedAt = messages[0].timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis()

        if (body.isBlank()) return
        if (!SenderFilter.isAllowedSmsSender(sender)) return

        Timber.d("SMS capture enqueued from %s", SenderFilter.normalizeSenderKey(sender))
        CaptureDiagnostics.recordSeen(context, sender, receivedAt)
        CaptureWorker.enqueue(context, sender, body, receivedAt)
    }
}
