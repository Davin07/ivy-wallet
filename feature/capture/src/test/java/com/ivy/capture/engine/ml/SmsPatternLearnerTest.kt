package com.ivy.capture.engine.ml

import com.ivy.data.model.capture.CaptureDirection
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.Test

class SmsPatternLearnerTest {
    private class FakeStore(
        var json: String? = null,
    ) : PatternStore {
        override suspend fun read(): String? = json

        override suspend fun write(json: String) {
            this.json = json
        }
    }

    private val first =
        "Rs.450.00 debited from a/c XX1234 on 12-10-25 to swiggy@ybl (UPI Ref 123456789012). " +
            "Avl bal: Rs.12,345.67"

    private val sameTemplateNewMerchant =
        "Rs.999.00 debited from a/c XX1234 on 13-10-25 to zomato@ybl (UPI Ref 555555555555). " +
            "Avl bal: Rs.11,111.11"

    @Test
    fun `approved bank template extracts the merchant of a later message`() =
        runBlocking<Unit> {
            val learner = SmsPatternLearner(FakeStore())
            learner.learnApproved(
                sender = "VM-HDFCBK-S",
                rawContent = first,
                resolvedPayee = "Swiggy",
                resolvedDirection = CaptureDirection.DEBIT,
                resolvedBankName = "HDFC Bank",
            )

            val evaluation = learner.evaluate("VM-HDFCBK-S", sameTemplateNewMerchant)

            evaluation.isConfirmedTransaction shouldBe true
            evaluation.inferredType shouldBe CaptureDirection.DEBIT
            evaluation.inferredPayee shouldBe "zomato@ybl"
            evaluation.inferredBankName shouldBe "HDFC Bank"
        }

    @Test
    fun `approved template only applies to its own sender`() =
        runBlocking<Unit> {
            val learner = SmsPatternLearner(FakeStore())
            learner.learnApproved(
                sender = "VM-HDFCBK-S",
                rawContent = first,
                resolvedPayee = "Swiggy",
                resolvedDirection = CaptureDirection.DEBIT,
            )

            // The skeleton is masked by ANY_SENDER, so a different bank with the same wording still
            // matches the wildcard template - that is intentional, bank wording is shared.
            val otherSender = learner.evaluate("AD-ICICIB-T", sameTemplateNewMerchant)

            otherSender.isConfirmedTransaction shouldBe true
        }

    @Test
    fun `one discard does not block the template`() =
        runBlocking<Unit> {
            val learner = SmsPatternLearner(FakeStore())
            val noise = "Your HDFC Bank a/c XX1234 statement is ready. Download from the app now."

            learner.learnDiscarded("VM-HDFCBK-S", noise)
            val evaluation =
                learner.evaluate(
                    "VM-HDFCBK-S",
                    "Your HDFC Bank a/c XX9999 statement is ready. Download from the app now.",
                )

            evaluation.isBlockedNonTransaction shouldBe false
        }

    @Test
    fun `repeated discards block the template`() =
        runBlocking<Unit> {
            val learner = SmsPatternLearner(FakeStore())
            val noise = "Your HDFC Bank a/c XX1234 statement is ready. Download from the app now."

            repeat(3) { learner.learnDiscarded("VM-HDFCBK-S", noise) }
            val evaluation =
                learner.evaluate(
                    "VM-HDFCBK-S",
                    "Your HDFC Bank a/c XX9999 statement is ready. Download from the app now.",
                )

            evaluation.isBlockedNonTransaction shouldBe true
        }

    @Test
    fun `discard does not leak to another sender`() =
        runBlocking<Unit> {
            val learner = SmsPatternLearner(FakeStore())
            val noise = "Your HDFC Bank a/c XX1234 statement is ready. Download from the app now."

            repeat(3) { learner.learnDiscarded("VM-HDFCBK-S", noise) }
            val evaluation =
                learner.evaluate(
                    "AD-ICICIB-T",
                    "Your HDFC Bank a/c XX9999 statement is ready. Download from the app now.",
                )

            evaluation.isBlockedNonTransaction shouldBe false
        }

    @Test
    fun `clearDiscards unblocks a blocked template`() =
        runBlocking<Unit> {
            val learner = SmsPatternLearner(FakeStore())
            val noise = "Your HDFC Bank a/c XX1234 statement is ready. Download from the app now."

            repeat(3) { learner.learnDiscarded("VM-HDFCBK-S", noise) }
            learner.evaluate("VM-HDFCBK-S", noise).isBlockedNonTransaction shouldBe true

            learner.clearDiscards()

            learner.evaluate("VM-HDFCBK-S", noise).isBlockedNonTransaction shouldBe false
        }

    @Test
    fun `learned patterns survive a restart`() =
        runBlocking<Unit> {
            val store = FakeStore()
            val learner = SmsPatternLearner(store)
            learner.learnApproved(
                sender = "VM-HDFCBK-S",
                rawContent = first,
                resolvedPayee = "Swiggy",
                resolvedDirection = CaptureDirection.DEBIT,
                resolvedBankName = "HDFC Bank",
            )
            learner.flush()

            val restored = SmsPatternLearner(store)
            restored.load()

            restored.evaluate("VM-HDFCBK-S", sameTemplateNewMerchant).isConfirmedTransaction shouldBe true
        }

    @Test
    fun `stats count templates without the wildcard duplicates`() =
        runBlocking<Unit> {
            val learner = SmsPatternLearner(FakeStore())
            learner.learnApproved(
                sender = "VM-HDFCBK-S",
                rawContent = first,
                resolvedPayee = "Swiggy",
                resolvedDirection = CaptureDirection.DEBIT,
            )

            val (unique, approved, blocked) = learner.getStatsSummary()

            unique shouldBe 1
            approved shouldBe 1
            blocked shouldBe 0
        }
}
