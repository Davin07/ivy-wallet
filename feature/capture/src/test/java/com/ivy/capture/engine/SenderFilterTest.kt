package com.ivy.capture.engine

import io.kotest.matchers.shouldBe
import org.junit.Test

class SenderFilterTest {

    @Test
    fun `dlt header is stripped to the bank key`() {
        SenderFilter.normalizeSenderKey("VM-HDFCBK-S") shouldBe "HDFCBK"
        SenderFilter.normalizeSenderKey("AD-SBIINB-T") shouldBe "SBIINB"
        SenderFilter.normalizeSenderKey("AX-ICICIB-G") shouldBe "ICICIB"
    }

    @Test
    fun `same bank from different operators normalizes identically`() {
        SenderFilter.normalizeSenderKey("VM-HDFCBK-S") shouldBe
            SenderFilter.normalizeSenderKey("AD-HDFCBK-T")
    }

    @Test
    fun `blank sender falls back to the wildcard key`() {
        SenderFilter.normalizeSenderKey(null) shouldBe SenderFilter.ANY_SENDER
        SenderFilter.normalizeSenderKey("  ") shouldBe SenderFilter.ANY_SENDER
    }

    @Test
    fun `personal phone numbers are not bank senders`() {
        SenderFilter.isAllowedSmsSender("+919876543210") shouldBe false
        SenderFilter.isAllowedSmsSender("9876543210") shouldBe false
        SenderFilter.isAllowedSmsSender("VM-HDFCBK-S") shouldBe true
    }

    @Test
    fun `promotional dlt category is rejected`() {
        SenderFilter.isAllowedSmsSender("VM-AMAZON-P") shouldBe false
        SenderFilter.isAllowedSmsSender("VM-AMAZON-T") shouldBe true
    }
}
