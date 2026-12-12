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

    @Test
    fun `hdfc upi multiline block is parsed with the merchant on the To line`() {
        val sms = """
            Sent Rs.120.00
            From HDFC Bank A/C *6704
            To IDC KITCHEN
            On 12/12/26
            Ref 243618103812
            Not You?
            Call 18002586161/SMS BLOCK UPI to 7308080808
        """.trimIndent()

        val parsed = parse(sms)

        parsed.isFinancial shouldBe true
        parsed.type shouldBe CaptureDirection.DEBIT
        parsed.amount shouldBe 12_000L
        parsed.accountNumber shouldBe "6704"
        parsed.bankName shouldBe "HDFC Bank"
        parsed.payee shouldBe "Idc Kitchen"
        parsed.referenceId shouldBe "243618103812"
        parsed.isTransfer shouldBe false
    }

    @Test
    fun `hdfc upi multiline credit takes the sender from the From line`() {
        val sms = """
            Received Rs.345.00
            From RAHUL SHARMA
            On 12/12/26
            Ref 243618103813
            Not You?
            Call 18002586161/SMS BLOCK UPI to 7308080808
        """.trimIndent()

        val parsed = parse(sms)

        parsed.isFinancial shouldBe true
        parsed.type shouldBe CaptureDirection.CREDIT
        parsed.amount shouldBe 34_500L
        parsed.payee shouldBe "Rahul Sharma"
    }

    @Test
    fun `hdfc upi single line variant keeps the merchant`() {
        val parsed = parse(
            "Sent Rs.120.00 from HDFC Bank A/C *6704 to IDC KITCHEN on 12/12/26 Ref 243618103812"
        )

        parsed.isFinancial shouldBe true
        parsed.amount shouldBe 12_000L
        parsed.payee shouldBe "Idc Kitchen"
        parsed.accountNumber shouldBe "6704"
    }

    @Test
    fun `hdfc card spend with At merchant and card tail`() {
        val sms = "Spent Rs.9452 On HDFC Bank Card 1408 At ..SHUBHASRI VENTUR_ On 2026-11-28:15:16:03." +
            "Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 1408 to 7308080808"

        val parsed = parse(sms)

        parsed.isFinancial shouldBe true
        parsed.type shouldBe CaptureDirection.DEBIT
        parsed.amount shouldBe 945_200L
        parsed.accountNumber shouldBe "1408"
        parsed.payee shouldBe "Shubhasri Ventur"
    }

    @Test
    fun `hdfc upi mandate block keeps the payee on the To line`() {
        val sms = """
            UPI Mandate:
            Sent Rs.18000.00
            from HDFC Bank A/c 6704
            To INDmoney
            25/11/26
            Ref 123456789012
            Not You? Call 18002586161/SMS BLOCK UPI to 7308080808
        """.trimIndent()

        val parsed = parse(sms)

        parsed.isFinancial shouldBe true
        parsed.type shouldBe CaptureDirection.DEBIT
        parsed.amount shouldBe 1_800_000L
        parsed.accountNumber shouldBe "6704"
        parsed.payee shouldBe "Indmoney"
        parsed.referenceId shouldBe "123456789012"
    }

    @Test
    fun `hdfc payment alert uses the towards payee`() {
        val sms = "PAYMENT ALERT! INR 5000.00 deducted from HDFC Bank A/C No 6704 towards " +
            "HDFC MUTUAL FUND UMRN: 123456789012345678"

        val parsed = parse(sms)

        parsed.isFinancial shouldBe true
        parsed.type shouldBe CaptureDirection.DEBIT
        parsed.amount shouldBe 500_000L
        parsed.accountNumber shouldBe "6704"
        parsed.payee shouldBe "Hdfc Mutual Fund"
    }

    @Test
    fun `hdfc credit alert with a masked VPA sender`() {
        val sms = "Credit Alert! Rs.7500.00 credited to HDFC Bank A/c XX6704 on 10-12-26 " +
            "from VPA *7122@upi (UPI 123456789012)"

        val parsed = parse(sms)

        parsed.isFinancial shouldBe true
        parsed.type shouldBe CaptureDirection.CREDIT
        parsed.amount shouldBe 750_000L
        parsed.accountNumber shouldBe "6704"
        parsed.payee shouldBe "7122@upi"
    }

    @Test
    fun `sbi credit card spend ending digits`() {
        val sms = "Rs.7,445.56 spent on your SBI Credit Card ending 9521 at AirbnbPaymentsInd on " +
            "10/12/26. Trxn. not done by you? Report at https://sbicard.com/Dispute"

        val parsed = parse(sms)

        parsed.isFinancial shouldBe true
        parsed.type shouldBe CaptureDirection.DEBIT
        parsed.amount shouldBe 744_556L
        parsed.accountNumber shouldBe "9521"
        parsed.payee shouldBe "Airbnbpaymentsind"
        parsed.accountType shouldBe "CREDIT_CARD"
    }
}
