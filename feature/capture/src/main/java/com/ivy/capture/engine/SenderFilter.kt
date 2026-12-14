package com.ivy.capture.engine

import java.util.Locale

/**
 * Cheap sender classification so personal chats and promotions never become transactions.
 *  - Indian DLT headers look like `VM-HDFCBK-S` / `AX-SBIINB-T` (the last part is the category:
 *    -S service, -T transactional, -G government, -P PROMOTIONAL).
 *  - Plain phone numbers are people ("sent you Rs 500" from a friend), not banks.
 */
object SenderFilter {

    /** Key for "applies to any sender" patterns in the learner. */
    const val ANY_SENDER = "*"

    private val PHONE_NUMBER = Regex("""^\+?[\d\s\-()]{7,}$""")
    private val PROMOTIONAL_SUFFIX = Regex("""(?i)-P$""")
    private val DLT_PREFIX = Regex("""^[A-Z]{2}-|-[A-Z]$""")
    private val NON_KEY_CHARS = Regex("""[^A-Z0-9._]""")

    fun isAllowedSmsSender(sender: String?): Boolean = filterReason(sender) == null

    /**
     * Why this sender is not a bank id, or null when it is accepted. Kept next to the check so
     * the reason a message was set aside is never guessed at the call site.
     */
    fun filterReason(sender: String?): String? {
        val s = sender?.trim().orEmpty()
        return when {
            s.isEmpty() -> "Sender missing"
            PHONE_NUMBER.matches(s) -> "Sender is a phone number"
            PROMOTIONAL_SUFFIX.containsMatchIn(s) -> "Sender is a promotional header"
            else -> null
        }
    }

    /**
     * `VM-HDFCBK-S` -> `HDFCBK`, `+919876543210` -> `919876543210`.
     * Rules and learned templates are keyed by this, so the same bank always matches
     * regardless of the DLT operator prefix.
     */
    fun normalizeSenderKey(sender: String?): String {
        if (sender.isNullOrBlank()) return ANY_SENDER
        var clean = sender.trim().uppercase(Locale.ROOT)
        clean = DLT_PREFIX.replace(clean, "")
        if (clean.startsWith("+91") && clean.length > 10) {
            clean = clean.removePrefix("+91")
        }
        clean = NON_KEY_CHARS.replace(clean, "")
        return clean.ifBlank { ANY_SENDER }
    }
}
