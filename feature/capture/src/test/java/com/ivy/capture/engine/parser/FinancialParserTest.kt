package com.ivy.capture.engine.parser

import com.ivy.data.model.capture.CaptureDirection
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test

/**
 * Fixtures are real-world Indian bank / UPI alert shapes. Amounts are asserted in paise.
 */
class FinancialParserTest {

    private fun parse(body: String) = FinancialParser.parse(rawText = body)

    @Test
    fun `hdfc upi debit - amount, direction, account tail, payee, balance, reference`() {
        val sms = "HDFC Bank: Rs.450.00 debited from a/c XX1234 on 12-10-25 to VPA swiggy@ybl " +
            "(UPI Ref 123456789012). Avl bal: Rs.12,345.67"

        val parsed = parse(sms)

        parsed.isFinancial shouldBe true
        parsed.amount shouldBe 45_000L
        parsed.type shouldBe CaptureDirection.DEBIT
        parsed.accountNumber shouldBe "1234"
        parsed.referenceId shouldBe "123456789012"
        parsed.balance shouldBe 1_234_567L
        parsed.bankName shouldBe "HDFC Bank"
        parsed.payee shouldBe "Swiggy"
        parsed.currency shouldBe "INR"
    }

    @Test
    fun `sbi upi credit - credit direction and payee`() {
        val sms = "Rs.1,000.00 credited to A/c XX5678 received from rahul@okhdfcbank on 12-10-25. " +
            "UPI Ref 987654321012."

        // The sender header is passed as the title, like the capture worker does.
        val parsed = FinancialParser.parse(rawText = sms, title = "VM-SBIINB-S")

        parsed.isFinancial shouldBe true
        parsed.amount shouldBe 100_000L
        parsed.type shouldBe CaptureDirection.CREDIT
        parsed.accountNumber shouldBe "5678"
        parsed.payee shouldBe "Rahul"
        parsed.bankName shouldBe "SBI"
    }

    @Test
    fun `otp is never a transaction`() {
        val parsed = parse(
            "123456 is your OTP for txn of Rs.450 on your HDFC Bank Card. Do not share with anyone."
        )

        parsed.isFinancial shouldBe false
        parsed.rejectReason.shouldNotBeNull()
    }

    @Test
    fun `failed payment is never a transaction`() {
        val parsed = parse(
            "Your payment of Rs.500.00 to swiggy@ybl has failed. Amount will be reversed within 3 days."
        )

        parsed.isFinancial shouldBe false
    }

    @Test
    fun `promotional sms is never a transaction`() {
        val parsed = parse(
            "Congrats! Get flat Rs.100 cashback on your next recharge. Valid till 30-11-25."
        )

        parsed.isFinancial shouldBe false
    }

    @Test
    fun `credit card spend - available limit must not become the amount`() {
        val sms = "ICICI Bank Credit Card XX9012: Rs.2,500.00 spent on 12-Oct-25 at AMAZON. " +
            "Avl limit: INR 38,898.03"

        val parsed = parse(sms)

        parsed.isFinancial shouldBe true
        parsed.amount shouldBe 250_000L
        parsed.availableLimit shouldBe 3_889_803L
        parsed.accountType shouldBe "CREDIT_CARD"
        parsed.payee shouldBe "Amazon"
        parsed.excludeFromSpend shouldBe false
    }

    @Test
    fun `foreign currency spend is booked as an approximate INR estimate`() {
        val sms = "USD 2.12 spent on Kotak Credit Card XX9012 on 12-Oct-25. Avl limit INR 38898.03"

        val parsed = parse(sms)

        parsed.isFinancial shouldBe true
        parsed.foreignCurrency shouldBe "USD"
        parsed.foreignAmountText shouldBe "2.12"
        parsed.amountIsApproximate shouldBe true
        parsed.amount shouldBe 18_656L
    }

    @Test
    fun `self transfer is flagged so it is never counted as spend`() {
        val sms = "Rs.5,000.00 debited from A/c XX1234 and credited to A/c XX5678 (self transfer)"

        val parsed = parse(sms)

        parsed.isFinancial shouldBe true
        parsed.amount shouldBe 500_000L
        parsed.isTransfer shouldBe true
        parsed.excludeFromSpend shouldBe true
    }

    @Test
    fun `atm withdrawal gets a stable payee`() {
        val sms = "Rs.2,000.00 withdrawn from ATM at MG ROAD on 12-10-25. Avl bal: Rs.8,000.00"

        val parsed = parse(sms)

        parsed.isFinancial shouldBe true
        parsed.payee shouldBe "ATM Withdrawal"
        parsed.amount shouldBe 200_000L
    }

    @Test
    fun `amount without any bank context is rejected`() {
        val parsed = parse("Rs.250 is the price of the ticket. Pay at the counter.")

        parsed.isFinancial shouldBe false
    }
}
