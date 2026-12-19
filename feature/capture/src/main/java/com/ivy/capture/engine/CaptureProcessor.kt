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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

sealed interface CaptureOutcome {
    /** Persisted and waiting for review. */
    data class Stored(
        val captureId: UUID,
    ) : CaptureOutcome

    /** Written straight to Ivy because the sender rule earned auto-approval. */
    data class AutoApproved(
        val captureId: UUID,
        val transactionId: UUID,
    ) : CaptureOutcome

    /** Exact re-delivery (same fingerprint) or same bank reference already seen. */
    data object Duplicate : CaptureOutcome

    /** Persisted in Not captured with the reason, so it is visible and can be re-parsed later. */
    data class Rejected(
        val reason: String,
    ) : CaptureOutcome

    data object Ignored : CaptureOutcome
}

/**
 * The write path of SMS capture: raw delivery -> durable staged row -> parsed -> deduplicated
 * -> staged for review (or booked).
 *
 * The raw row is persisted with [CaptureStatus.RECEIVED] before parsing starts. If the process
 * dies during parsing, the row survives and is resumed or re-parsed later. Nothing reaches Ivy's
 * `transactions` table without either an explicit user confirmation or a rule the user already
 * confirmed [AUTO_APPROVE_THRESHOLD] times, because a wrong parse silently shifts an account
 * balance that Ivy derives from transactions alone.
 */
@Singleton
class CaptureProcessor
    @Inject
    constructor(
        private val captureDao: CaptureDao,
        private val writeCaptureDao: WriteCaptureDao,
        private val captureRuleDao: CaptureRuleDao,
        private val writeCaptureRuleDao: WriteCaptureRuleDao,
        private val accountRepository: AccountRepository,
        private val transactionDao: TransactionDao,
        private val transactionRepository: TransactionRepository,
        private val learner: SmsPatternLearner,
    ) {
        /** Serialises capture mutations in-process; makes retries and double taps idempotent. */
        private val writeGuard = Mutex()

        suspend fun capture(
            source: CaptureSource,
            sender: String,
            body: String,
            receivedAt: Instant,
        ): CaptureOutcome =
            writeGuard.withLock {
                if (body.isBlank()) {
                    return@withLock CaptureOutcome.Ignored
                }
                val senderKey = SenderFilter.normalizeSenderKey(sender)
                val fingerprint = CaptureFingerprint.of(senderKey, body, receivedAt)
                when (val existing = captureDao.findByFingerprint(fingerprint)) {
                    null -> {
                        val staged =
                            SmsCaptureEntity(
                                sender = sender,
                                senderKey = senderKey,
                                body = body,
                                receivedAt = receivedAt,
                                fingerprint = fingerprint,
                                status = CaptureStatus.RECEIVED,
                                parserVersion = 0,
                            )
                        // Persist raw delivery before parsing. A unique-constraint race with
                        // another worker is a duplicate delivery; a real failure propagates so
                        // WorkManager retries instead of silently losing the SMS.
                        writeCaptureDao.save(staged)
                        processStagedLocked(staged, source)
                    }

                    else -> {
                        when {
                            // Resume a delivery interrupted mid-parse.
                            existing.status == CaptureStatus.RECEIVED -> {
                                processStagedLocked(existing, source)
                            }

                            // Re-parse a rejection produced by an older parser version.
                            existing.status == CaptureStatus.REJECTED &&
                                existing.parserVersion < PARSER_VERSION -> {
                                processStagedLocked(existing.copy(status = CaptureStatus.RECEIVED), source)
                            }

                            else -> {
                                CaptureOutcome.Duplicate
                            }
                        }
                    }
                }
            }

        /**
         * Processes any raw rows left in [CaptureStatus.RECEIVED] by a crash or killed worker.
         * Returns the number of rows processed.
         */
        suspend fun recoverReceived(): Int =
            writeGuard.withLock {
                val stagedRows = captureDao.findAllByStatus(CaptureStatus.RECEIVED)
                stagedRows.forEach { row ->
                    runCatching { processStagedLocked(row, CaptureSource.SMS) }
                        .onFailure { Timber.e(it, "Could not recover staged SMS capture") }
                }
                stagedRows.size
            }

        /**
         * Re-runs the current parser on rejected messages, e.g. after the user clears learned
         * discards or the app updates with a better parser. Returns how many became bookable.
         */
        suspend fun reparseRejected(captureIds: Collection<UUID>): Int =
            writeGuard.withLock {
                var recovered = 0
                captureIds.distinct().forEach { id ->
                    val capture = captureDao.findById(id) ?: return@forEach
                    if (capture.status != CaptureStatus.REJECTED) return@forEach
                    val outcome =
                        runCatching {
                            processStagedLocked(capture.copy(status = CaptureStatus.RECEIVED), CaptureSource.SMS)
                        }.getOrNull()
                    if (outcome is CaptureOutcome.Stored || outcome is CaptureOutcome.AutoApproved) {
                        recovered++
                    }
                }
                recovered
            }

        /**
         * Confirms a capture: books the transaction, remembers the sender rule and trains the
         * template learner so the next alert from the same sender needs fewer decisions.
         */
        suspend fun approve(
            captureId: UUID,
            accountId: UUID,
            autoApproveSender: Boolean = false,
        ): Boolean =
            writeGuard.withLock {
                val capture = captureDao.findById(captureId) ?: return@withLock false
                // Idempotent: a retried approval must never create a second transaction.
                if (capture.status == CaptureStatus.APPROVED) return@withLock true
                if (capture.status != CaptureStatus.PENDING) return@withLock false

                val transactionId = createTransaction(capture, accountId, capture.categoryId) ?: return@withLock false
                writeCaptureDao.save(
                    capture.copy(
                        status = CaptureStatus.APPROVED,
                        accountId = accountId,
                        transactionId = transactionId,
                        parserVersion = PARSER_VERSION,
                        resolvedAt = Instant.now(),
                    ),
                )

                val rule =
                    upsertRule(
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
                true
            }

        suspend fun discard(captureId: UUID): Boolean =
            writeGuard.withLock {
                val capture = captureDao.findById(captureId) ?: return@withLock false
                if (capture.status == CaptureStatus.DISCARDED) return@withLock true
                if (capture.status != CaptureStatus.PENDING) return@withLock false
                writeCaptureDao.save(
                    capture.copy(
                        status = CaptureStatus.DISCARDED,
                        parserVersion = PARSER_VERSION,
                        resolvedAt = Instant.now(),
                    ),
                )
                learner.learnDiscarded(capture.sender, capture.body)
                true
            }

        /** Removes messages from "Not captured" at the user's request; never touches bookings. */
        suspend fun deleteRejected(captureIds: Collection<UUID>): Int =
            writeGuard.withLock {
                var deleted = 0
                captureIds.distinct().forEach { id ->
                    val capture = captureDao.findById(id) ?: return@forEach
                    if (capture.status == CaptureStatus.REJECTED) {
                        writeCaptureDao.deleteById(id)
                        deleted++
                    }
                }
                deleted
            }

        suspend fun countPending(): Int = captureDao.countByStatus(CaptureStatus.PENDING)

        /**
         * Parses one durably staged row and persists its terminal state on the same row. Assumes
         * [writeGuard] is held by the caller.
         */
        private suspend fun processStagedLocked(
            staged: SmsCaptureEntity,
            source: CaptureSource,
        ): CaptureOutcome {
            val sender = staged.sender
            val senderKey = staged.senderKey
            val body = staged.body
            val receivedAt = staged.receivedAt
            // Senders the filter drops (promotional headers, plain phone numbers) are only
            // ignored *after* parsing, so an alert that merely arrived under an odd sender id
            // shows up as "not captured" instead of vanishing without a trace.
            val senderAllowed = SenderFilter.isAllowedSmsSender(sender)

            learner.load()
            val parsed =
                try {
                    FinancialParser.parse(
                        rawText = body,
                        title = sender,
                        source = source,
                        learner = learner,
                    )
                } catch (e: Exception) {
                    Timber.e(e, "SMS parser threw")
                    markRejected(staged, "Parser error: ${e.message}")
                    return CaptureOutcome.Rejected("Parser error")
                }

            if (!senderAllowed) {
                if (parsed.isFinancial && parsed.amount != null) {
                    markRejected(staged, "Sender filtered (promo or phone number) but message looks financial")
                } else {
                    // Not a usable bank alert and the sender is filtered: keep nothing.
                    runCatching { writeCaptureDao.deleteById(staged.id) }
                }
                return CaptureOutcome.Ignored
            }

            val direction = parsed.type
            val amountPaise = parsed.amount
            if (!parsed.isFinancial || direction == null || amountPaise == null || amountPaise <= 0L) {
                val reason = parsed.rejectReason ?: "Unparsed alert"
                markRejected(staged, reason)
                return CaptureOutcome.Rejected(reason)
            }

            if (parsed.referenceId?.let { ref ->
                    captureDao.findByReferenceId(ref)?.takeIf { it.id != staged.id }
                } != null
            ) {
                writeCaptureDao.save(
                    staged.copy(
                        status = CaptureStatus.DUPLICATE,
                        parserVersion = PARSER_VERSION,
                        resolvedAt = Instant.now(),
                    ),
                )
                return CaptureOutcome.Duplicate
            }

            val accounts = accountRepository.findAll()
            val rules = captureRuleDao.findAll()
            val resolution =
                AccountResolver.resolve(
                    senderKey = senderKey,
                    accountTail = parsed.accountNumber,
                    rules = rules,
                    accountIds = accounts.map { it.id.value },
                )
            val rule = (resolution as? AccountResolution.FromRule)?.rule
            val resolvedAccountId =
                when (resolution) {
                    is AccountResolution.FromRule -> resolution.rule.accountId
                    is AccountResolution.SoleAccount -> resolution.accountId
                    AccountResolution.NeedsChoice -> null
                }

            val parsedCapture =
                staged.copy(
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
                    rejectReason = null,
                    confidence = parsed.confidence,
                    isTransfer = parsed.isTransfer,
                    excludeFromSpend = parsed.excludeFromSpend,
                    parserVersion = PARSER_VERSION,
                    resolvedAt = null,
                    possibleDuplicateOf = null,
                )

            // A similar manually-entered transaction is a review warning, never a silent drop:
            // two real payments of the same amount close together are common.
            val possibleDuplicate =
                resolvedAccountId?.let { accountId ->
                    findExistingTransaction(accountId, amountPaise, direction, receivedAt)
                }
            val capture = parsedCapture.copy(possibleDuplicateOf = possibleDuplicate)

            val canAutoApprove =
                rule?.autoApprove == true &&
                    resolvedAccountId != null &&
                    !capture.isTransfer &&
                    !capture.excludeFromSpend &&
                    capture.possibleDuplicateOf == null
            if (canAutoApprove) {
                val transactionId = createTransaction(capture, resolvedAccountId, rule?.categoryId)
                if (transactionId != null) {
                    writeCaptureDao.save(
                        capture.copy(
                            status = CaptureStatus.APPROVED,
                            transactionId = transactionId,
                            resolvedAt = Instant.now(),
                        ),
                    )
                    return CaptureOutcome.AutoApproved(capture.id, transactionId)
                }
            }

            writeCaptureDao.save(capture)
            return CaptureOutcome.Stored(capture.id)
        }

        /**
         * Records a message the parser would not book on the same staged row, so the user can
         * see it in Not captured, share it, delete it, or retry it after a parser update.
         */
        private suspend fun markRejected(
            staged: SmsCaptureEntity,
            reason: String,
        ) {
            runCatching {
                writeCaptureDao.save(
                    staged.copy(
                        status = CaptureStatus.REJECTED,
                        direction = null,
                        amountPaise = null,
                        payee = null,
                        referenceId = null,
                        bankName = null,
                        accountTail = null,
                        note = null,
                        accountId = null,
                        categoryId = null,
                        ruleId = null,
                        transactionId = null,
                        rejectReason = reason,
                        confidence = 0f,
                        isTransfer = false,
                        excludeFromSpend = false,
                        parserVersion = PARSER_VERSION,
                        resolvedAt = Instant.now(),
                        possibleDuplicateOf = null,
                    ),
                )
            }.onFailure { Timber.e(it, "Could not store rejected SMS capture") }
        }

        /**
         * Only transactions the user entered by hand are worth warning about. A transaction
         * created by approving an earlier capture must not flag a second alert with the same
         * amount arriving minutes later.
         */
        private suspend fun findExistingTransaction(
            accountId: UUID,
            amountPaise: Long,
            direction: CaptureDirection,
            receivedAt: Instant,
        ): UUID? {
            val candidates =
                transactionDao
                    .findAllByAccountAndBetween(
                        accountId = accountId,
                        startDate = receivedAt.minusSeconds(ExistingTransactionMatcher.MAX_WINDOW_MINUTES * 60),
                        endDate = receivedAt.plusSeconds(ExistingTransactionMatcher.MAX_WINDOW_MINUTES * 60),
                    ).filter { transaction -> captureDao.findByTransactionId(transaction.id) == null }
            return ExistingTransactionMatcher
                .findMatch(
                    amountPaise = amountPaise,
                    direction = direction,
                    receivedAt = receivedAt,
                    candidates = candidates,
                )?.id
        }

        private suspend fun createTransaction(
            capture: SmsCaptureEntity,
            accountId: UUID,
            categoryId: UUID?,
        ): UUID? {
            val account = accountRepository.findById(AccountId(accountId)) ?: return null
            val direction = capture.direction ?: return null
            val amountPaise = capture.amountPaise ?: return null

            val transaction =
                buildTransaction(
                    capture = capture,
                    account = account,
                    direction = direction,
                    amountPaise = amountPaise,
                    categoryId = categoryId,
                ) ?: return null

            transactionRepository.save(transaction)
            // The transaction is already persisted; a widget refresh failure must not leave the
            // capture PENDING and tempt the user into booking the same payment twice.
            runCatching { refreshWidget(WalletBalanceWidgetReceiver::class.java) }
                .onFailure { Timber.w(it, "Could not refresh balance widget after capture") }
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
            val title =
                NotBlankTrimmedString
                    .from(capture.payee ?: FinancialParser.inferFallbackPayee(capture.body, direction))
                    .getOrNull()
            val category = categoryId?.let(::CategoryId)
            val metadata =
                TransactionMetadata(
                    recurringRuleId = null,
                    paidForDateTime = null,
                    loanId = null,
                    loanRecordId = null,
                )
            // Deterministic id: a retried approval upserts the same transaction instead of
            // creating a duplicate if the process dies between saving and marking APPROVED.
            val transactionId = TransactionId(UUID.nameUUIDFromBytes("sms-capture-${capture.id}".toByteArray()))

            return when (direction) {
                CaptureDirection.DEBIT -> {
                    Expense(
                        id = transactionId,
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

                CaptureDirection.CREDIT -> {
                    Income(
                        id = transactionId,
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
            val rule =
                existing?.copy(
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

            /** Bump when parser/learner behaviour changes so rejected rows can be re-parsed. */
            const val PARSER_VERSION = 2
        }
    }
