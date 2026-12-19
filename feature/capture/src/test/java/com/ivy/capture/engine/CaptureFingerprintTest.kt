package com.ivy.capture.engine

import com.ivy.base.model.TransactionType
import com.ivy.data.db.entity.TransactionEntity
import com.ivy.data.model.capture.CaptureDirection
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Test
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

class CaptureFingerprintTest {
    private val sentAt = Instant.parse("2026-10-12T10:15:30Z")
    private val body = "HDFC Bank: Rs.450.00 debited from a/c XX1234"

    @Test
    fun `same sender, body and carrier timestamp is the same alert`() {
        val first = CaptureFingerprint.of("HDFCBK", body, sentAt)
        val redelivery = CaptureFingerprint.of("HDFCBK", body, sentAt)

        first shouldBe redelivery
    }

    @Test
    fun `identical payment seconds later is a different alert`() {
        CaptureFingerprint.of("HDFCBK", body, sentAt) shouldNotBe
            CaptureFingerprint.of("HDFCBK", body, sentAt.plusSeconds(5))
    }

    @Test
    fun `identical payment in a later minute is a different alert`() {
        CaptureFingerprint.of("HDFCBK", body, sentAt) shouldNotBe
            CaptureFingerprint.of("HDFCBK", body, sentAt.plus(1, ChronoUnit.MINUTES))
    }

    @Test
    fun `same body from another sender is a different alert`() {
        CaptureFingerprint.of("HDFCBK", body, sentAt) shouldNotBe
            CaptureFingerprint.of("ICICIB", body, sentAt)
    }
}

class ExistingTransactionMatcherTest {
    private val account = UUID.randomUUID()
    private val sentAt = Instant.parse("2026-10-12T10:15:30Z")

    private fun transaction(
        amount: Double,
        type: TransactionType = TransactionType.EXPENSE,
        dateTime: Instant? = sentAt.minusSeconds(30),
        accountId: UUID = account,
    ) = TransactionEntity(
        accountId = accountId,
        type = type,
        amount = amount,
        dateTime = dateTime,
    )

    @Test
    fun `hand entered duplicate within the window is detected`() {
        val match =
            ExistingTransactionMatcher.findMatch(
                amountPaise = 45_000L,
                direction = CaptureDirection.DEBIT,
                receivedAt = sentAt,
                candidates = listOf(transaction(amount = 450.0)),
            )

        match.shouldNotBeNull()
    }

    @Test
    fun `same amount but opposite direction is not a match`() {
        val match =
            ExistingTransactionMatcher.findMatch(
                amountPaise = 45_000L,
                direction = CaptureDirection.DEBIT,
                receivedAt = sentAt,
                candidates = listOf(transaction(amount = 450.0, type = TransactionType.INCOME)),
            )

        match.shouldBeNull()
    }

    @Test
    fun `different amount is not a match`() {
        val match =
            ExistingTransactionMatcher.findMatch(
                amountPaise = 45_000L,
                direction = CaptureDirection.DEBIT,
                receivedAt = sentAt,
                candidates = listOf(transaction(amount = 451.0)),
            )

        match.shouldBeNull()
    }

    @Test
    fun `entry outside the window is not a match`() {
        val match =
            ExistingTransactionMatcher.findMatch(
                amountPaise = 45_000L,
                direction = CaptureDirection.DEBIT,
                receivedAt = sentAt,
                candidates =
                    listOf(
                        transaction(amount = 450.0, dateTime = sentAt.minus(31, ChronoUnit.MINUTES)),
                    ),
            )

        match.shouldBeNull()
    }

    @Test
    fun `planned transaction without a booking time is never a match`() {
        val match =
            ExistingTransactionMatcher.findMatch(
                amountPaise = 45_000L,
                direction = CaptureDirection.DEBIT,
                receivedAt = sentAt,
                candidates = listOf(transaction(amount = 450.0, dateTime = null)),
            )

        match.shouldBeNull()
    }
}
