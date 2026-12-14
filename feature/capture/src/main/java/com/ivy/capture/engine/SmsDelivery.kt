package com.ivy.capture.engine

/** One delivered SMS, already split into the parts the pipeline needs. */
internal data class DeliveredSms(
    val sender: String,
    val body: String,
    val receivedAt: Long,
)

/**
 * The receiver's decision, kept free of Android so it is testable.
 *
 * Every message with a body is accounted for and queued: the sender is never consulted here.
 * A sender the filter would reject (phone number, promotional header) can still carry a real
 * payment alert, and [CaptureProcessor] is the place that parses first and files it as
 * "not captured" with the reason when it looks financial.
 */
internal object SmsDelivery {

    fun handle(
        sms: DeliveredSms?,
        onSeen: (DeliveredSms) -> Unit,
        onEnqueue: (DeliveredSms) -> Unit,
        onUnreadable: () -> Unit,
        onEnqueueError: (Throwable) -> Unit,
    ) {
        if (sms == null || sms.body.isBlank()) {
            onUnreadable()
            return
        }
        onSeen(sms)
        runCatching { onEnqueue(sms) }.onFailure(onEnqueueError)
    }
}
