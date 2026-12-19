package com.ivy.capture.engine

import android.content.Context

/**
 * Last-delivery markers, written from the receiver and the worker.
 *
 * They answer the only three questions a silent capture pipeline leaves open: did the SMS reach
 * the app at all, did the app manage to queue it, and did the processing job ever run.
 *
 * Writes use [android.content.SharedPreferences.Editor.apply] so the broadcast receiver never
 * blocks on a disk fsync while later receivers of the ordered SMS broadcast wait their turn.
 * Only timestamps, a sender key and a short error are stored — never a message body.
 */
object CaptureDiagnostics {

    private const val PREFS = "sms_capture_diagnostics"
    private const val KEY_SEEN_AT = "last_seen_at"
    private const val KEY_SEEN_SENDER = "last_seen_sender"
    private const val KEY_SEEN_RAW_SENDER = "last_seen_raw_sender"
    private const val KEY_PROCESSED_AT = "last_processed_at"
    private const val KEY_UNREADABLE = "unreadable_deliveries"
    private const val KEY_ENQUEUE_ERROR = "last_enqueue_error"
    private const val KEY_ENQUEUE_ERROR_AT = "last_enqueue_error_at"
    private const val KEY_PROCESSING_ERROR = "last_processing_error"

    data class Snapshot(
        val lastSeenAt: Long? = null,
        val lastSeenSender: String? = null,
        val lastSeenRawSender: String? = null,
        val lastProcessedAt: Long? = null,
        /** Deliveries that carried no readable body — almost always a revoked permission. */
        val unreadableDeliveries: Int = 0,
        val enqueueError: String? = null,
        val enqueueErrorAt: Long? = null,
        /** Set when the processing job exhausted its retries. */
        val processingError: String? = null,
    )

    /** Called from the broadcast receiver: the message is in, whatever happens next. */
    fun recordSeen(context: Context, sender: String, receivedAt: Long) {
        prefs(context).edit()
            .putLong(KEY_SEEN_AT, receivedAt)
            .putString(KEY_SEEN_SENDER, SenderFilter.normalizeSenderKey(sender))
            .putString(KEY_SEEN_RAW_SENDER, sender.take(64))
            // A fresh delivery means the previous queueing failure was not persistent.
            .remove(KEY_ENQUEUE_ERROR)
            .remove(KEY_ENQUEUE_ERROR_AT)
            .apply()
    }

    /** A broadcast arrived but carried no readable body. */
    fun recordUnreadableDelivery(context: Context) {
        val prefs = prefs(context)
        prefs.edit()
            .putInt(KEY_UNREADABLE, prefs.getInt(KEY_UNREADABLE, 0) + 1)
            .putLong(KEY_SEEN_AT, System.currentTimeMillis())
            .apply()
    }

    /** WorkManager refused the request — nothing will ever process this message. */
    fun recordEnqueueFailure(context: Context, error: Throwable) {
        prefs(context).edit()
            .putString(KEY_ENQUEUE_ERROR, "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(200))
            .putLong(KEY_ENQUEUE_ERROR_AT, System.currentTimeMillis())
            .apply()
    }

    /** Called at the start of the worker, before parsing can fail. */
    fun recordProcessed(context: Context) {
        prefs(context).edit()
            .putLong(KEY_PROCESSED_AT, System.currentTimeMillis())
            .remove(KEY_PROCESSING_ERROR)
            .apply()
    }

    /** The worker gave up: the message is lost unless the user acts. */
    fun recordProcessingFailure(context: Context, reason: String) {
        prefs(context).edit()
            .putString(KEY_PROCESSING_ERROR, reason.take(200))
            .apply()
    }

    fun snapshot(context: Context): Snapshot {
        val prefs = prefs(context)
        return Snapshot(
            lastSeenAt = prefs.getLong(KEY_SEEN_AT, 0L).takeIf { it > 0L },
            lastSeenSender = prefs.getString(KEY_SEEN_SENDER, null),
            lastSeenRawSender = prefs.getString(KEY_SEEN_RAW_SENDER, null),
            lastProcessedAt = prefs.getLong(KEY_PROCESSED_AT, 0L).takeIf { it > 0L },
            unreadableDeliveries = prefs.getInt(KEY_UNREADABLE, 0),
            enqueueError = prefs.getString(KEY_ENQUEUE_ERROR, null),
            enqueueErrorAt = prefs.getLong(KEY_ENQUEUE_ERROR_AT, 0L).takeIf { it > 0L },
            processingError = prefs.getString(KEY_PROCESSING_ERROR, null),
        )
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
