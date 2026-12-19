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
 * - [RECEIVED]  raw delivery durably stored before parsing; survives process death and is
 *   resumed or re-parsed later with the current parser version
 * - [PENDING]   parsed and waiting for the user (or for the rule's auto-approve threshold)
 * - [APPROVED]  became a real Ivy transaction, see [SmsCaptureEntity.transactionId]
 * - [DISCARDED] user rejected it; the template is learned as noise
 * - [DUPLICATE] exact re-delivery (same sender, body and carrier timestamp) or same bank ref
 * - [REJECTED]  delivered but not bookable (OTP, promo, unparsed wording). Kept so the user
 *   can see that the app did receive the SMS, why it was not used, and re-parse it later.
 */
enum class CaptureStatus {
    RECEIVED,
    PENDING,
    APPROVED,
    DISCARDED,
    DUPLICATE,
    REJECTED,
}
