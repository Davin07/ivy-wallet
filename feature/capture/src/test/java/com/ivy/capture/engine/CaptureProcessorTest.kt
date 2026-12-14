package com.ivy.capture.engine

import com.ivy.capture.engine.ml.SmsPatternLearner
import com.ivy.data.db.dao.read.CaptureDao
import com.ivy.data.db.dao.read.CaptureRuleDao
import com.ivy.data.db.dao.read.TransactionDao
import com.ivy.data.db.dao.write.WriteCaptureDao
import com.ivy.data.db.dao.write.WriteCaptureRuleDao
import com.ivy.data.db.entity.SmsCaptureEntity
import com.ivy.data.model.capture.CaptureStatus
import com.ivy.data.repository.AccountRepository
import com.ivy.data.repository.TransactionRepository
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.time.Instant

class CaptureProcessorTest {

    private val captureDao = mockk<CaptureDao>(relaxed = true)
    private val writeCaptureDao = mockk<WriteCaptureDao>(relaxed = true)

    private val processor = CaptureProcessor(
        captureDao = captureDao,
        writeCaptureDao = writeCaptureDao,
        captureRuleDao = mockk<CaptureRuleDao>(relaxed = true),
        writeCaptureRuleDao = mockk<WriteCaptureRuleDao>(relaxed = true),
        accountRepository = mockk<AccountRepository>(relaxed = true),
        transactionDao = mockk<TransactionDao>(relaxed = true),
        transactionRepository = mockk<TransactionRepository>(relaxed = true),
        learner = mockk<SmsPatternLearner>(relaxed = true),
    )

    @Test
    fun `financial alert from a phone number is kept for review, not dropped`() = runBlocking {
        coEvery { captureDao.findByFingerprint(any()) } returns null
        val saved = slot<SmsCaptureEntity>()

        val outcome = processor.capture(
            source = CaptureSource.SMS,
            sender = "+919876543210",
            body = "Rs.450.00 debited from a/c XX1234 on 12-10-25 to VPA swiggy@ybl " +
                "(UPI Ref 123456789012). Avl bal: Rs.12,345.67",
            receivedAt = Instant.parse("2025-10-12T10:00:00Z"),
        )

        outcome shouldBe CaptureOutcome.Ignored
        coVerify(exactly = 1) { writeCaptureDao.save(capture(saved)) }
        saved.captured.status shouldBe CaptureStatus.REJECTED
        saved.captured.rejectReason.orEmpty() shouldStartWith "Sender filtered"
        Unit
    }
}
