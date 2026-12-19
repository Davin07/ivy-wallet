package com.ivy.capture.engine

import com.ivy.base.model.TransactionType
import com.ivy.capture.engine.ml.SmsPatternLearner
import com.ivy.data.db.dao.read.CaptureDao
import com.ivy.data.db.dao.read.CaptureRuleDao
import com.ivy.data.db.dao.read.TransactionDao
import com.ivy.data.db.dao.write.WriteCaptureDao
import com.ivy.data.db.dao.write.WriteCaptureRuleDao
import com.ivy.data.db.entity.SmsCaptureEntity
import com.ivy.data.db.entity.TransactionEntity
import com.ivy.data.model.Account
import com.ivy.data.model.AccountId
import com.ivy.data.model.Expense
import com.ivy.data.model.Transaction
import com.ivy.data.model.capture.CaptureDirection
import com.ivy.data.model.capture.CaptureStatus
import com.ivy.data.model.primitive.AssetCode
import com.ivy.data.model.primitive.ColorInt
import com.ivy.data.model.primitive.NotBlankTrimmedString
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
import java.util.UUID

class CaptureProcessorTest {
    private val captureDao = mockk<CaptureDao>(relaxed = true)
    private val writeCaptureDao = mockk<WriteCaptureDao>(relaxed = true)
    private val captureRuleDao = mockk<CaptureRuleDao>(relaxed = true)
    private val accountRepository = mockk<AccountRepository>(relaxed = true)
    private val transactionDao = mockk<TransactionDao>(relaxed = true)
    private val transactionRepository = mockk<TransactionRepository>(relaxed = true)

    private val processor =
        CaptureProcessor(
            captureDao = captureDao,
            writeCaptureDao = writeCaptureDao,
            captureRuleDao = captureRuleDao,
            writeCaptureRuleDao = mockk<WriteCaptureRuleDao>(relaxed = true),
            accountRepository = accountRepository,
            transactionDao = transactionDao,
            transactionRepository = transactionRepository,
            learner = mockk<SmsPatternLearner>(relaxed = true),
        )

    private val accountId = UUID.randomUUID()
    private val account =
        Account(
            id = AccountId(accountId),
            name = NotBlankTrimmedString.from("HDFC Bank").getOrNull()!!,
            asset = AssetCode.from("INR").getOrNull()!!,
            color = ColorInt(0),
            icon = null,
            includeInBalance = true,
            orderNum = 0.0,
        )

    private val alertBody =
        "Rs.450.00 debited from a/c XX1234 on 12-10-25 to swiggy@ybl " +
            "(UPI Ref 123456789012). Avl bal: Rs.12,345.67"
    private val receivedAt = Instant.parse("2025-10-12T10:00:00Z")

    private fun stubNoExistingCaptureOrTransactions() {
        coEvery { captureDao.findByFingerprint(any()) } returns null
        coEvery { captureDao.findByReferenceId(any()) } returns null
        coEvery { captureDao.findByTransactionId(any()) } returns null
        coEvery { accountRepository.findAll() } returns listOf(account)
        coEvery { captureRuleDao.findAll() } returns emptyList()
        coEvery { transactionDao.findAllByAccountAndBetween(any(), any(), any()) } returns emptyList()
    }

    @Test
    fun `financial alert from a phone number is kept for review, not dropped`() =
        runBlocking<Unit> {
            coEvery { captureDao.findByFingerprint(any()) } returns null
            val saved = mutableListOf<SmsCaptureEntity>()
            coEvery { writeCaptureDao.save(any()) } answers { saved += firstArg<SmsCaptureEntity>() }

            val outcome =
                processor.capture(
                    source = CaptureSource.SMS,
                    sender = "+919876543210",
                    body = alertBody,
                    receivedAt = receivedAt,
                )

            outcome shouldBe CaptureOutcome.Ignored
            saved.last().status shouldBe CaptureStatus.REJECTED
            saved.last().rejectReason.orEmpty() shouldStartWith "Sender filtered"
        }

    @Test
    fun `raw delivery is staged before parsing and then updated in place`() =
        runBlocking<Unit> {
            stubNoExistingCaptureOrTransactions()
            val saved = mutableListOf<SmsCaptureEntity>()
            coEvery { writeCaptureDao.save(any()) } answers { saved += firstArg<SmsCaptureEntity>() }

            val outcome = processor.capture(CaptureSource.SMS, "VM-HDFCBK-S", alertBody, receivedAt)

            saved.first().status shouldBe CaptureStatus.RECEIVED
            saved.last().status shouldBe CaptureStatus.PENDING
            saved.first().id shouldBe saved.last().id
            saved.last().parserVersion shouldBe CaptureProcessor.PARSER_VERSION
            outcome shouldBe CaptureOutcome.Stored(saved.last().id)
        }

    @Test
    fun `staged RECEIVED row is resumed instead of duplicated`() =
        runBlocking<Unit> {
            val stagedId = UUID.randomUUID()
            val staged =
                SmsCaptureEntity(
                    id = stagedId,
                    sender = "VM-HDFCBK-S",
                    senderKey = "HDFCBK",
                    body = alertBody,
                    receivedAt = receivedAt,
                    fingerprint = CaptureFingerprint.of("HDFCBK", alertBody, receivedAt),
                    status = CaptureStatus.RECEIVED,
                )
            stubNoExistingCaptureOrTransactions()
            coEvery { captureDao.findByFingerprint(any()) } returns staged
            val saved = mutableListOf<SmsCaptureEntity>()
            coEvery { writeCaptureDao.save(any()) } answers { saved += firstArg<SmsCaptureEntity>() }

            val outcome = processor.capture(CaptureSource.SMS, "VM-HDFCBK-S", alertBody, receivedAt)

            outcome shouldBe CaptureOutcome.Stored(stagedId)
            saved.size shouldBe 1
            saved.single().id shouldBe stagedId
            saved.single().status shouldBe CaptureStatus.PENDING
        }

    @Test
    fun `exact redelivery is a duplicate and writes nothing`() =
        runBlocking<Unit> {
            coEvery { captureDao.findByFingerprint(any()) } returns
                SmsCaptureEntity(
                    sender = "VM-HDFCBK-S",
                    senderKey = "HDFCBK",
                    body = alertBody,
                    receivedAt = receivedAt,
                    fingerprint = "fp",
                    status = CaptureStatus.PENDING,
                )

            val outcome = processor.capture(CaptureSource.SMS, "VM-HDFCBK-S", alertBody, receivedAt)

            outcome shouldBe CaptureOutcome.Duplicate
            coVerify(exactly = 0) { writeCaptureDao.save(any()) }
        }

    @Test
    fun `manual transaction with the same amount is a warning not a dropped capture`() =
        runBlocking<Unit> {
            stubNoExistingCaptureOrTransactions()
            val manualTransaction =
                TransactionEntity(
                    accountId = accountId,
                    type = TransactionType.EXPENSE,
                    amount = 450.0,
                    dateTime = receivedAt.minusSeconds(60),
                )
            coEvery { transactionDao.findAllByAccountAndBetween(any(), any(), any()) } returns
                listOf(manualTransaction)
            val saved = mutableListOf<SmsCaptureEntity>()
            coEvery { writeCaptureDao.save(any()) } answers { saved += firstArg<SmsCaptureEntity>() }

            val outcome = processor.capture(CaptureSource.SMS, "VM-HDFCBK-S", alertBody, receivedAt)

            saved.last().status shouldBe CaptureStatus.PENDING
            saved.last().possibleDuplicateOf shouldBe manualTransaction.id
            outcome shouldBe CaptureOutcome.Stored(saved.last().id)
        }

    @Test
    fun `transaction created by an approved capture does not flag a second alert`() =
        runBlocking<Unit> {
            stubNoExistingCaptureOrTransactions()
            val bookedTransaction =
                TransactionEntity(
                    accountId = accountId,
                    type = TransactionType.EXPENSE,
                    amount = 450.0,
                    dateTime = receivedAt,
                )
            coEvery { transactionDao.findAllByAccountAndBetween(any(), any(), any()) } returns
                listOf(bookedTransaction)
            coEvery { captureDao.findByTransactionId(bookedTransaction.id) } returns
                SmsCaptureEntity(
                    sender = "VM-HDFCBK-S",
                    senderKey = "HDFCBK",
                    body = "previous alert",
                    receivedAt = receivedAt.minusSeconds(120),
                    fingerprint = "other-fingerprint",
                    status = CaptureStatus.APPROVED,
                    transactionId = bookedTransaction.id,
                )
            val saved = mutableListOf<SmsCaptureEntity>()
            coEvery { writeCaptureDao.save(any()) } answers { saved += firstArg<SmsCaptureEntity>() }

            processor.capture(CaptureSource.SMS, "VM-HDFCBK-S", alertBody, receivedAt)

            saved.last().status shouldBe CaptureStatus.PENDING
            saved.last().possibleDuplicateOf shouldBe null
        }

    @Test
    fun `reparsing a rejected message can recover it`() =
        runBlocking<Unit> {
            val captureId = UUID.randomUUID()
            val rejected =
                SmsCaptureEntity(
                    id = captureId,
                    sender = "VM-HDFCBK-S",
                    senderKey = "HDFCBK",
                    body = alertBody,
                    receivedAt = receivedAt,
                    fingerprint = "old-fingerprint",
                    status = CaptureStatus.REJECTED,
                    rejectReason = "old rejection",
                    parserVersion = 0,
                )
            stubNoExistingCaptureOrTransactions()
            coEvery { captureDao.findById(captureId) } returns rejected
            val saved = mutableListOf<SmsCaptureEntity>()
            coEvery { writeCaptureDao.save(any()) } answers { saved += firstArg<SmsCaptureEntity>() }

            val recovered = processor.reparseRejected(listOf(captureId))

            recovered shouldBe 1
            saved.last().id shouldBe captureId
            saved.last().status shouldBe CaptureStatus.PENDING
            saved.last().parserVersion shouldBe CaptureProcessor.PARSER_VERSION
        }

    @Test
    fun `approving a capture books the transaction at the exact sms timestamp`() =
        runBlocking<Unit> {
            val captureId = UUID.randomUUID()
            val timestamp = Instant.parse("2025-10-12T10:00:00.123Z")
            val capture =
                SmsCaptureEntity(
                    id = captureId,
                    sender = "VM-HDFCBK-S",
                    senderKey = "HDFCBK",
                    body = "Rs.450.00 debited from a/c XX1234 to swiggy@ybl",
                    receivedAt = timestamp,
                    fingerprint = "fingerprint",
                    status = CaptureStatus.PENDING,
                    direction = CaptureDirection.DEBIT,
                    amountPaise = 45_000L,
                    payee = "Swiggy",
                    parserVersion = CaptureProcessor.PARSER_VERSION,
                )
            coEvery { captureDao.findById(captureId) } returns capture
            coEvery { accountRepository.findById(AccountId(accountId)) } returns account
            coEvery { captureRuleDao.find(any(), any()) } returns null
            val savedTransaction = slot<Transaction>()

            processor.approve(captureId = captureId, accountId = accountId) shouldBe true

            coVerify(exactly = 1) { transactionRepository.save(capture(savedTransaction)) }
            val expense = savedTransaction.captured as Expense
            expense.time shouldBe timestamp
        }
}
