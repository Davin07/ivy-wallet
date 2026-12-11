package com.ivy.capture.engine

import com.ivy.data.model.capture.CaptureDirection
import com.ivy.data.db.entity.TransactionEntity
import com.ivy.base.model.TransactionType
import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Content identity of an alert. Two deliveries of the same SMS (carrier retry, duplex
 * request) produce the same fingerprint and collapse into one capture.
 *
 * The minute bucket is part of the hash: the same body re-sent a day later (two identical
 * Rs.50 payments) must NOT be treated as a duplicate.
 */
object CaptureFingerprint {

    private const val BUCKET_SECONDS = 60L

    fun of(senderKey: String, body: String, receivedAt: Instant): String {
        val bucket = receivedAt.epochSecond / BUCKET_SECONDS
        return sha256("$senderKey|$bucket|$body")
    }

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

/**
 * Matches a parsed alert against transactions the user already has, so a payment that was
 * entered by hand (or captured twice through SMS + a UPI notification) does not double count.
 */
object ExistingTransactionMatcher {

    /** Widest distance between an alert and the matching transaction. */
    const val MAX_WINDOW_MINUTES = 30L

    /**
     * SMS alerts arrive within seconds of the payment; manual entries follow within minutes.
     * Debits get the wider window because people usually log them later.
     */
    private fun windowMinutes(direction: CaptureDirection): Long = when (direction) {
        CaptureDirection.DEBIT -> 30L
        CaptureDirection.CREDIT -> 10L
    }

    fun findMatch(
        amountPaise: Long,
        direction: CaptureDirection,
        receivedAt: Instant,
        candidates: List<TransactionEntity>,
    ): TransactionEntity? {
        val window = windowMinutes(direction)
        val from = receivedAt.minus(window, ChronoUnit.MINUTES)
        val to = receivedAt.plus(window, ChronoUnit.MINUTES)
        val expectedType = when (direction) {
            CaptureDirection.DEBIT -> TransactionType.EXPENSE
            CaptureDirection.CREDIT -> TransactionType.INCOME
        }

        return candidates.firstOrNull { transaction ->
            val bookedAt = transaction.dateTime
            transaction.type == expectedType &&
                bookedAt != null &&
                bookedAt.isAfter(from) &&
                bookedAt.isBefore(to) &&
                sameAmount(transaction.amount, amountPaise)
        }
    }

    /** Ivy stores amounts as [Double] rupees; compare in paise with a half-paisa tolerance. */
    private fun sameAmount(transactionAmount: Double, amountPaise: Long): Boolean =
        kotlin.math.abs(transactionAmount * 100.0 - amountPaise) < 0.5
}
