package com.ivy.capture.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import timber.log.Timber

/**
 * Does almost nothing on purpose: the SMS broadcast gives us seconds, so the raw message is
 * handed to WorkManager (persisted + retried) and parsed there.
 *
 * Sender filtering does not happen here — see [SmsDelivery].
 */
class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = runCatching {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        }.getOrNull()

        val sms = messages?.takeIf { it.isNotEmpty() }?.let { parts ->
            val sender = parts[0].displayOriginatingAddress.orEmpty()
            // Multipart alerts are split by the carrier; the body is only meaningful when joined.
            val body = parts.joinToString(separator = "") { it.displayMessageBody.orEmpty() }
            val receivedAt =
                parts[0].timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis()
            DeliveredSms(sender = sender, body = body, receivedAt = receivedAt)
        }

        SmsDelivery.handle(
            sms = sms,
            onSeen = { CaptureDiagnostics.recordSeen(context, it.sender, it.receivedAt) },
            onEnqueue = {
                Timber.d("SMS capture enqueued from %s", SenderFilter.normalizeSenderKey(it.sender))
                CaptureWorker.enqueue(context, it.sender, it.body, it.receivedAt)
            },
            onUnreadable = { CaptureDiagnostics.recordUnreadableDelivery(context) },
            onEnqueueError = {
                Timber.e(it, "Could not enqueue SMS capture")
                CaptureDiagnostics.recordEnqueueFailure(context, it)
            },
        )
    }
}
