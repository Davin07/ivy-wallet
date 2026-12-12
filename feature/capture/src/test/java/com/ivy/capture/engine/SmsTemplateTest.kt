package com.ivy.capture.engine

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.Test

/**
 * The template is what leaves the phone, so the leak checks matter as much as the shape.
 */
class SmsTemplateTest {

    @Test
    fun `keeps the financial vocabulary and field order`() {
        val sms = "HDFC Bank: Rs.450.00 debited from a/c XX1234 on 12-10-25 to VPA swiggy@ybl " +
            "(UPI Ref 123456789012). Avl bal: Rs.12,345.67"

        val template = SmsTemplate.sanitize(sms)

        template shouldContain "debited"
        template shouldContain "a/c"
        template shouldContain "Avl bal"
        template shouldContain "UPI Ref"
        template shouldContain "HDFC"
        template shouldContain "<vpa>"
    }

    @Test
    fun `drops amounts, account numbers, counterparties and merchant names`() {
        val sms = "Rs.7,445.56 spent on your SBI Credit Card ending 9521 at AirbnbPaymentsInd " +
            "on 10/12/26. Trxn. not done by you? Report at https://sbi.card.com/Dispute"

        val template = SmsTemplate.sanitize(sms)

        template shouldNotContain "7,445"
        template shouldNotContain "9521"
        template shouldNotContain "Airbnb"
        template shouldNotContain "sbi.card.com"
        template shouldContain "<url>"
    }

    @Test
    fun `keeps multi-line multi-part alerts readable`() {
        val sms = "UPI Mandate: Sent Rs.18000.00\n" +
            "from HDFC Bank A/c 6704\n" +
            "To INDmoney\n" +
            "25/11/26"

        val template = SmsTemplate.sanitize(sms)

        template shouldContain "UPI"
        template shouldContain "Mandate"
        template shouldContain "Sent"
        template shouldNotContain "18000"
        template shouldNotContain "INDmoney"
    }

    @Test
    fun `promotional text survives as shape only`() {
        val template = SmsTemplate.sanitize("Get 50% off on your next purchase at Reliance Store")
        template shouldNotContain "Reliance"
        template shouldNotContain "50"
    }
}
