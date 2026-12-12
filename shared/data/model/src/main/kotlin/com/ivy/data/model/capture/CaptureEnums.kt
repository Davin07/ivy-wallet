package com.ivy.data.model.capture

/**
 * Money direction as written in the bank alert ("debited" / "credited").
 *
 * Deliberately NOT [com.ivy.base.model.TransactionType]: the parser works on SMS semantics,
 * and mapping DEBIT -> EXPENSE is a decision made once, at approval time, in the capture engine.
 */
enum class CaptureDirection {
    DEBIT,
    CREDIT,
}

/**
 * Lifecycle of a captured bank alert.
 *
 * - [PENDING]   parsed and waiting for the user (or for the rule's auto-approve threshold)
 * - [APPROVED]  became a real Ivy transaction, see [SmsCaptureEntity.transactionId]
 * - [DISCARDED] user rejected it; the template is learned as noise
 * - [DUPLICATE] already covered by another capture or an existing Ivy transaction
 * - [REJECTED]  delivered but not bookable (OTP, promo, unparsed wording). Kept so the user
 *   can see that the app did receive the SMS, and why it was not used.
 */
enum class CaptureStatus {
    PENDING,
    APPROVED,
    DISCARDED,
    DUPLICATE,
    REJECTED,
}
