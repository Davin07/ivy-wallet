package com.ivy.capture.engine

import com.ivy.data.db.entity.CaptureRuleEntity
import java.util.UUID

sealed interface AccountResolution {
    /** An explicit sender rule matched. Only rules may auto-approve. */
    data class FromRule(val rule: CaptureRuleEntity) : AccountResolution

    /** No rule, but Ivy has exactly one account: book there and stay in review. */
    data class SoleAccount(val accountId: UUID) : AccountResolution

    /** Several accounts and no matching rule: the user has to pick (once). */
    data object NeedsChoice : AccountResolution
}

/**
 * Decides which account a capture belongs to, in this order:
 *
 * 1. rule for `(senderKey, last4)` — the precise case, e.g. two accounts at the same bank
 * 2. rule for `(senderKey, "")` — the bank-level default, e.g. UPI alerts that never mention an account
 * 3. the only account Ivy has — zero configuration for a single-account user
 * 4. ask the user, whose answer creates rule (1)
 *
 * Rules pointing at a deleted account are ignored, so the ladder degrades to step 3/4 instead of
 * booking into a black hole.
 */
object AccountResolver {

    fun resolve(
        senderKey: String,
        accountTail: String?,
        rules: List<CaptureRuleEntity>,
        accountIds: List<UUID>,
    ): AccountResolution {
        val usableRules = rules.filter { it.accountId in accountIds }
        val tail = accountTail.orEmpty()

        if (tail.isNotEmpty()) {
            usableRules.firstOrNull { it.senderKey == senderKey && it.accountTail == tail }
                ?.let { return AccountResolution.FromRule(it) }
        }
        usableRules.firstOrNull { it.senderKey == senderKey && it.accountTail.isEmpty() }
            ?.let { return AccountResolution.FromRule(it) }

        return when (accountIds.size) {
            1 -> AccountResolution.SoleAccount(accountIds.single())
            else -> AccountResolution.NeedsChoice
        }
    }
}
