package com.ivy.capture.engine

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test

/**
 * Guards the contract that cost a real transaction: a delivered message is never dropped before
 * the parser sees it, even when its sender is a phone number or a promotional header.
 */
class SmsDeliveryTest {

    private val sms = DeliveredSms(
        sender = "+919876543210",
        body = "Rs.450.00 debited from a/c XX1234 on 12-10-25 to VPA swiggy@ybl " +
            "(UPI Ref 123456789012). Avl bal: Rs.12,345.67",
        receivedAt = 1_700_000_000_000L,
    )

    @Test
    fun `a message from a phone number is still seen and queued`() {
        val seen = mutableListOf<DeliveredSms>()
        val queued = mutableListOf<DeliveredSms>()

        SmsDelivery.handle(
            sms = sms,
            onSeen = { seen += it },
            onEnqueue = { queued += it },
            onUnreadable = { error("must not be unreadable") },
            onEnqueueError = { error("must not fail") },
        )

        // The filter rejects this sender, yet the message must reach the processor, which is
        // the only place that can decide "not captured, and here is why".
        SenderFilter.isAllowedSmsSender(sms.sender) shouldBe false
        seen shouldBe listOf(sms)
        queued shouldBe listOf(sms)
    }

    @Test
    fun `a message with no body is recorded as unreadable and not queued`() {
        val queued = mutableListOf<DeliveredSms>()
        var unreadable = 0

        SmsDelivery.handle(
            sms = sms.copy(body = "   "),
            onSeen = { error("must not be seen") },
            onEnqueue = { queued += it },
            onUnreadable = { unreadable++ },
            onEnqueueError = { error("must not fail") },
        )

        unreadable shouldBe 1
        queued.shouldBeEmpty()
    }

    @Test
    fun `queueing failure is recorded after the delivery is seen`() {
        val seen = mutableListOf<DeliveredSms>()
        var failure: Throwable? = null

        SmsDelivery.handle(
            sms = sms,
            onSeen = { seen += it },
            onEnqueue = { throw IllegalStateException("WorkManager is not initialized") },
            onUnreadable = { error("must not be unreadable") },
            onEnqueueError = { failure = it },
        )

        seen shouldBe listOf(sms)
        failure.shouldNotBeNull()
    }
}
