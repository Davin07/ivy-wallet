package com.ivy.capture.engine

import com.ivy.base.legacy.refreshWidget
import com.ivy.capture.engine.ml.SmsPatternLearner
import com.ivy.capture.engine.parser.FinancialParser
import com.ivy.data.db.dao.read.CaptureDao
import com.ivy.data.db.dao.read.CaptureRuleDao
import com.ivy.data.db.dao.read.TransactionDao
import com.ivy.data.db.dao.write.WriteCaptureDao
import com.ivy.data.db.dao.write.WriteCaptureRuleDao
import com.ivy.data.db.entity.CaptureRuleEntity
import com.ivy.data.db.entity.SmsCaptureEntity
import com.ivy.data.model.Account
import com.ivy.data.model.AccountId
import com.ivy.data.model.CategoryId
import com.ivy.data.model.Expense
import com.ivy.data.model.Income
import com.ivy.data.model.PositiveValue
import com.ivy.data.model.Transaction
import com.ivy.data.model.TransactionId
import com.ivy.data.model.TransactionMetadata
import com.ivy.data.model.capture.CaptureDirection
import com.ivy.data.model.capture.CaptureStatus
import com.ivy.data.model.primitive.NotBlankTrimmedString
import com.ivy.data.model.primitive.PositiveDouble
import com.ivy.data.repository.AccountRepository
import com.ivy.data.repository.TransactionRepository
import com.ivy.widget.balance.WalletBalanceWidgetReceiver
import timber.log.Timber
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

sealed interface CaptureOutcome {
    /** Persisted and waiting for review. */
    data class Stored(val captureId: UUID) : CaptureOutcome

    /** Written straight to Ivy because the sender rule earned auto-approval. */
    data class AutoApproved(val captureId: UUID, val transactionId: UUID) : CaptureOutcome

    /** Already covered by another capture or by an existing Ivy transaction. */
    data object Duplicate : CaptureOutcome

    /** Not a transaction (OTP, promo, failure notice...). Never persisted - the body may hold secrets. */
    data class Rejected(val reason: String) : CaptureOutcome

    data object Ignored : CaptureOutcome
}

/**
 * The write path of SMS capture: raw alert -> parsed -> deduplicated -> staged (or booked).
 *
 * Nothing reaches Ivy's `transactions` table without either an explicit user confirmation or
 * a rule the user already confirmed [AUTO_APPROVE_THRESHOLD] times, because a wrong parse
 * silently shifts an account balance that Ivy derives from transactions alone.
 */
@Singleton
class CaptureProcessor @Inject constructor(
    private val captureDao: CaptureDao,
    private val writeCaptureDao: WriteCaptureDao,
    private val captureRuleDao: CaptureRuleDao,
    private val writeCaptureRuleDao: WriteCaptureRuleDao,
    private val accountRepository: AccountRepository,
    private val transactionDao: TransactionDao,
    private val transactionRepository: TransactionRepository,
    private val learner: SmsPatternLearner,
) {

    suspend fun capture(
        source: CaptureSource,
        sender: String,
        body: String,
        receivedAt: Instant,
    ): CaptureOutcome {
        if (body.isBlank()) {
            return CaptureOutcome.Ignored
        }
        // Senders the filter drops (promotional headers, plain phone numbers) are only
        // ignored *after* parsing, so an alert that merely arrived under an odd sender id
        // shows up as "not captured" instead of vanishing without a trace.
        val senderAllowed = SenderFilter.isAllowedSmsSender(sender)
        val senderKey = SenderFilter.normalizeSenderKey(sender)
        val fingerprint = CaptureFingerprint.of(senderKey, body, receivedAt)
        if (captureDao.findByFingerprint(fingerprint) != null) {
            return CaptureOutcome.Duplicate
        }

        learner.load()
        val parsed = try {
            FinancialParser.parse(
                rawText = body,
                title = sender,
                source = source,
                learner = learner,
            )
        } catch (e: Exception) {
            Timber.e(e, "SMS parser threw")
            storeRejected(sender, senderKey, body, receivedAt, fingerprint, "Parser error: ${e.message}")
            return CaptureOutcome.Rejected("Parser error")
        }
        if (!senderAllowed) {
            if (parsed.isFinancial && parsed.amount != null) {
                storeRejected(
                    sender = sender,
                    senderKey = senderKey,
                    body = body,
                    receivedAt = receivedAt,
                    fingerprint = fingerprint,
                    reason = "Sender filtered (promo or phone number) but message looks financial",
                )
            }
            return CaptureOutcome.Ignored
        }
        val direction = parsed.type
        val amountPaise = parsed.amount
        if (!parsed.isFinancial || direction == null || amountPaise == null || amountPaise <= 0L) {
            val reason = parsed.rejectReason ?: "Unparsed alert"
            storeRejected(sender, senderKey, body, receivedAt, fingerprint, reason)
            return CaptureOutcome.Rejected(reason)
        }
        if (parsed.referenceId?.let { captureDao.findByReferenceId(it) } != null) {
            return CaptureOutcome.Duplicate
        }

        val accounts = accountRepository.findAll()
        val rules = captureRuleDao.findAll()
        val resolution = AccountResolver.resolve(
            senderKey = senderKey,
            accountTail = parsed.accountNumber,
            rules = rules,
            accountIds = accounts.map { it.id.value },
        )
        val rule = (resolution as? AccountResolution.FromRule)?.rule
        val resolvedAccountId = when (resolution) {
            is AccountResolution.FromRule -> resolution.rule.accountId
            is AccountResolution.SoleAccount -> resolution.accountId
            AccountResolution.NeedsChoice -> null
        }

        var capture = SmsCaptureEntity(
            sender = sender,
            senderKey = senderKey,
            body = body,
            receivedAt = receivedAt,
            fingerprint = fingerprint,
            status = CaptureStatus.PENDING,
            direction = direction,
            amountPaise = amountPaise,
            payee = parsed.payee ?: FinancialParser.inferFallbackPayee(body, direction),
            referenceId = parsed.referenceId,
            bankName = parsed.bankName,
            accountTail = parsed.accountNumber,
            note = parsed.note,
            accountId = resolvedAccountId,
            categoryId = rule?.categoryId,
            ruleId = rule?.id,
            confidence = parsed.confidence,
            isTransfer = parsed.isTransfer,
            excludeFromSpend = parsed.excludeFromSpend,
        )

        val duplicateOf = resolvedAccountId?.let { accountId ->
            findExistingTransaction(accountId, amountPaise, direction, receivedAt)
        }
        if (duplicateOf != null) {
            writeCaptureDao.save(
                capture.copy(
                    status = CaptureStatus.DUPLICATE,
                    accountId = resolvedAccountId,
                    transactionId = duplicateOf,
                    resolvedAt = Instant.now(),
                )
            )
            return CaptureOutcome.Duplicate
        }

        val canAutoApprove = rule?.autoApprove == true &&
            resolvedAccountId != null &&
            !capture.isTransfer &&
            !capture.excludeFromSpend
        if (canAutoApprove) {
            val transactionId = createTransaction(capture, resolvedAccountId, rule?.categoryId)
            if (transactionId != null) {
                writeCaptureDao.save(
                    capture.copy(
                        status = CaptureStatus.APPROVED,
                        transactionId = transactionId,
                        resolvedAt = Instant.now(),
                    )
                )
                return CaptureOutcome.AutoApproved(capture.id, transactionId)
            }
        }

        writeCaptureDao.save(capture)
        return CaptureOutcome.Stored(capture.id)
    }

    /**
     * Confirms a capture: books the transaction, remembers the sender rule and trains the
     * template learner so the next alert from the same sender needs fewer decisions.
     */
    suspend fun approve(
        captureId: UUID,
        accountId: UUID,
        autoApproveSender: Boolean = false,
    ): Boolean {
        val capture = captureDao.findById(captureId) ?: return false
        if (capture.status != CaptureStatus.PENDING) return false

        val transactionId = createTransaction(capture, accountId, capture.categoryId) ?: return false
        writeCaptureDao.save(
            capture.copy(
                status = CaptureStatus.APPROVED,
                accountId = accountId,
                transactionId = transactionId,
                resolvedAt = Instant.now(),
            )
        )

        val rule = upsertRule(
            senderKey = capture.senderKey,
            accountTail = capture.accountTail,
            accountId = accountId,
            categoryId = capture.categoryId,
            autoApprove = autoApproveSender,
        )
        // Hands-free only after the user has confirmed this sender this many times.
        if (!rule.autoApprove && rule.approvedCount >= AUTO_APPROVE_THRESHOLD) {
            writeCaptureRuleDao.save(rule.copy(autoApprove = true))
        }

        capture.direction?.let { direction ->
            learner.learnApproved(
                sender = capture.sender,
                rawContent = capture.body,
                resolvedPayee = capture.payee ?: FinancialParser.inferFallbackPayee(capture.body, direction),
                resolvedDirection = direction,
                resolvedBankName = capture.bankName,
            )
        }
        return true
    }

    suspend fun discard(captureId: UUID): Boolean {
        val capture = captureDao.findById(captureId) ?: return false
        if (capture.status != CaptureStatus.PENDING) return false
        writeCaptureDao.save(
            capture.copy(status = CaptureStatus.DISCARDED, resolvedAt = Instant.now())
        )
        learner.learnDiscarded(capture.sender, capture.body)
        return true
    }

    suspend fun countPending(): Int = captureDao.countByStatus(CaptureStatus.PENDING)

    /**
     * Records a message the parser would not book, so the user can see the app did receive it
     * and why it was ignored. The body is kept: only bank-ish senders reach this point, and the
     * original message is still in the inbox anyway.
     */
    private suspend fun storeRejected(
        sender: String,
        senderKey: String,
        body: String,
        receivedAt: Instant,
        fingerprint: String,
        reason: String,
    ) {
        runCatching {
            writeCaptureDao.save(
                SmsCaptureEntity(
                    sender = sender,
                    senderKey = senderKey,
                    body = body,
                    receivedAt = receivedAt,
                    fingerprint = fingerprint,
                    status = CaptureStatus.REJECTED,
                    rejectReason = reason,
                    resolvedAt = Instant.now(),
                )
            )
            captureDao.pruneRejected()
        }.onFailure { Timber.e(it, "Could not store rejected SMS capture") }
    }

    private suspend fun findExistingTransaction(
        accountId: UUID,
        amountPaise: Long,
        direction: CaptureDirection,
        receivedAt: Instant,
    ): UUID? {
        val candidates = transactionDao.findAllByAccountAndBetween(
            accountId = accountId,
            startDate = receivedAt.minusSeconds(ExistingTransactionMatcher.MAX_WINDOW_MINUTES * 60),
            endDate = receivedAt.plusSeconds(ExistingTransactionMatcher.MAX_WINDOW_MINUTES * 60),
        )
        return ExistingTransactionMatcher
            .findMatch(
                amountPaise = amountPaise,
                direction = direction,
                receivedAt = receivedAt,
                candidates = candidates,
            )
            ?.id
    }

    private suspend fun createTransaction(
        capture: SmsCaptureEntity,
        accountId: UUID,
        categoryId: UUID?,
    ): UUID? {
        val account = accountRepository.findById(AccountId(accountId)) ?: return null
        val direction = capture.direction ?: return null
        val amountPaise = capture.amountPaise ?: return null

        val transaction = buildTransaction(
            capture = capture,
            account = account,
            direction = direction,
            amountPaise = amountPaise,
            categoryId = categoryId,
        ) ?: return null

        transactionRepository.save(transaction)
        refreshWidget(WalletBalanceWidgetReceiver::class.java)
        return transaction.id.value
    }

    private fun buildTransaction(
        capture: SmsCaptureEntity,
        account: Account,
        direction: CaptureDirection,
        amountPaise: Long,
        categoryId: UUID?,
    ): Transaction? {
        val amount = PositiveDouble.from(amountPaise / 100.0).getOrNull() ?: return null
        val value = PositiveValue(amount = amount, asset = account.asset)
        val title = NotBlankTrimmedString
            .from(capture.payee ?: FinancialParser.inferFallbackPayee(capture.body, direction))
            .getOrNull()
        val category = categoryId?.let(::CategoryId)
        val metadata = TransactionMetadata(
            recurringRuleId = null,
            paidForDateTime = null,
            loanId = null,
            loanRecordId = null,
        )

        return when (direction) {
            CaptureDirection.DEBIT -> Expense(
                id = TransactionId(UUID.randomUUID()),
                title = title,
                description = null,
                category = category,
                time = capture.receivedAt,
                settled = true,
                metadata = metadata,
                tags = emptyList(),
                value = value,
                account = account.id,
            )

            CaptureDirection.CREDIT -> Income(
                id = TransactionId(UUID.randomUUID()),
                title = title,
                description = null,
                category = category,
                time = capture.receivedAt,
                settled = true,
                metadata = metadata,
                tags = emptyList(),
                value = value,
                account = account.id,
            )
        }
    }

    private suspend fun upsertRule(
        senderKey: String,
        accountTail: String?,
        accountId: UUID,
        categoryId: UUID?,
        autoApprove: Boolean,
    ): CaptureRuleEntity {
        val tail = accountTail.orEmpty()
        val existing = captureRuleDao.find(senderKey, tail)
        val rule = existing?.copy(
            accountId = accountId,
            categoryId = categoryId ?: existing.categoryId,
            autoApprove = autoApprove || existing.autoApprove,
            approvedCount = existing.approvedCount + 1,
        ) ?: CaptureRuleEntity(
            senderKey = senderKey,
            accountTail = tail,
            accountId = accountId,
            categoryId = categoryId,
            autoApprove = autoApprove,
            approvedCount = 1,
        )
        writeCaptureRuleDao.save(rule)
        return rule
    }

    companion object {
        const val AUTO_APPROVE_THRESHOLD = 3
    }
}
