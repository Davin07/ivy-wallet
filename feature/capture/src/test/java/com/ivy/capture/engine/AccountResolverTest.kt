package com.ivy.capture.engine

import com.ivy.data.db.entity.CaptureRuleEntity
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.util.UUID
import org.junit.Test

class AccountResolverTest {

    private val hdfcSavings = UUID.randomUUID()
    private val hdfcSalary = UUID.randomUUID()

    private fun rule(
        senderKey: String,
        accountTail: String,
        accountId: UUID,
        autoApprove: Boolean = false,
    ) = CaptureRuleEntity(
        senderKey = senderKey,
        accountTail = accountTail,
        accountId = accountId,
        autoApprove = autoApprove,
    )

    @Test
    fun `single account resolves without any configuration`() {
        val resolution = AccountResolver.resolve(
            senderKey = "HDFCBK",
            accountTail = "1234",
            rules = emptyList(),
            accountIds = listOf(hdfcSavings),
        )

        val soleAccount = resolution.shouldBeInstanceOf<AccountResolution.SoleAccount>()
        soleAccount.accountId shouldBe hdfcSavings
    }

    @Test
    fun `rule for the exact account tail wins over the bank default`() {
        val rules = listOf(
            rule("HDFCBK", "", hdfcSavings),
            rule("HDFCBK", "5678", hdfcSalary, autoApprove = true),
        )

        val resolution = AccountResolver.resolve(
            senderKey = "HDFCBK",
            accountTail = "5678",
            rules = rules,
            accountIds = listOf(hdfcSavings, hdfcSalary),
        )

        val fromRule = resolution.shouldBeInstanceOf<AccountResolution.FromRule>()
        fromRule.rule.accountId shouldBe hdfcSalary
        fromRule.rule.autoApprove shouldBe true
    }

    @Test
    fun `bank default applies when the sms has no account digits`() {
        val rules = listOf(rule("HDFCBK", "", hdfcSavings))

        val resolution = AccountResolver.resolve(
            senderKey = "HDFCBK",
            accountTail = null,
            rules = rules,
            accountIds = listOf(hdfcSavings, hdfcSalary),
        )

        val fromRule = resolution.shouldBeInstanceOf<AccountResolution.FromRule>()
        fromRule.rule.accountId shouldBe hdfcSavings
    }

    @Test
    fun `ambiguous account asks the user`() {
        val resolution = AccountResolver.resolve(
            senderKey = "HDFCBK",
            accountTail = "1234",
            rules = emptyList(),
            accountIds = listOf(hdfcSavings, hdfcSalary),
        )

        resolution shouldBe AccountResolution.NeedsChoice
    }

    @Test
    fun `rule pointing at a deleted account is ignored`() {
        val deletedAccount = UUID.randomUUID()
        val rules = listOf(rule("HDFCBK", "1234", deletedAccount))

        val resolution = AccountResolver.resolve(
            senderKey = "HDFCBK",
            accountTail = "1234",
            rules = rules,
            accountIds = listOf(hdfcSavings),
        )

        val soleAccount = resolution.shouldBeInstanceOf<AccountResolution.SoleAccount>()
        soleAccount.accountId shouldBe hdfcSavings
    }

    @Test
    fun `rule for another sender never matches`() {
        val rules = listOf(rule("ICICIB", "", hdfcSavings))

        val resolution = AccountResolver.resolve(
            senderKey = "HDFCBK",
            accountTail = "1234",
            rules = rules,
            accountIds = listOf(hdfcSavings, hdfcSalary),
        )

        resolution shouldBe AccountResolution.NeedsChoice
    }
}
