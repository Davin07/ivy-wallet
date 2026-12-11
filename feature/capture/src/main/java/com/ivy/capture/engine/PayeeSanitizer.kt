package com.ivy.capture.engine

import java.util.Locale

/**
 * Payee names that carry no information. They are placeholders the parser falls back to,
 * so they must never be learned as a merchant nor written as an Ivy transaction title.
 */
object PayeeSanitizer {

    val GENERIC_FALLBACK_PAYEES: Set<String> = setOf(
        "bank transfer",
        "upi payment",
        "bank credit",
        "upi received",
        "card spend",
        "atm withdrawal",
        "unknown",
        "silent deduction",
        "self transfer",
        "credit card bill",
        "fastag toll",
        "payment",
        "transfer",
        "merchant",
        "upi"
    )

    fun isGenericPayee(payee: String?): Boolean {
        if (payee.isNullOrBlank()) return true
        val norm = payee.trim().lowercase(Locale.ROOT)
        if (norm.length < 2) return true
        return norm in GENERIC_FALLBACK_PAYEES ||
            norm.startsWith("balance sync") ||
            norm.startsWith("transfer (")
    }
}
