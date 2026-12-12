package com.ivy.capture.engine

import android.content.Context

/**
 * Last-delivery markers, written synchronously from the receiver and the worker.
 *
 * They answer the only two questions a silent capture pipeline leaves open: did the SMS reach
 * the app at all, and did the processing job ever run? A rejected message is stored as a
 * [com.ivy.data.model.capture.CaptureStatus.REJECTED] capture, but a message that never reached
 * the receiver leaves no trace at all — this does.
 */
object CaptureDiagnostics {

    private const val PREFS = "sms_capture_diagnostics"
    private const val KEY_SEEN_AT = "last_seen_at"
    private const val KEY_SEEN_SENDER = "last_seen_sender"
    private const val KEY_PROCESSED_AT = "last_processed_at"

    data class Snapshot(
        val lastSeenAt: Long? = null,
        val lastSeenSender: String? = null,
        val lastProcessedAt: Long? = null,
    )

    /** Called from the broadcast receiver: the message is in, whatever happens next. */
    fun recordSeen(context: Context, sender: String, receivedAt: Long) {
        prefs(context).edit()
            .putLong(KEY_SEEN_AT, receivedAt)
            .putString(KEY_SEEN_SENDER, SenderFilter.normalizeSenderKey(sender))
            .commit()
    }

    /** Called at the start of the worker, before parsing can fail. */
    fun recordProcessed(context: Context) {
        prefs(context).edit()
            .putLong(KEY_PROCESSED_AT, System.currentTimeMillis())
            .commit()
    }

    fun snapshot(context: Context): Snapshot {
        val prefs = prefs(context)
        return Snapshot(
            lastSeenAt = prefs.getLong(KEY_SEEN_AT, 0L).takeIf { it > 0L },
            lastSeenSender = prefs.getString(KEY_SEEN_SENDER, null),
            lastProcessedAt = prefs.getLong(KEY_PROCESSED_AT, 0L).takeIf { it > 0L },
        )
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
