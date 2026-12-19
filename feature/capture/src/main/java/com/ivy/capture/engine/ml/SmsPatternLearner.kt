package com.ivy.capture.engine.ml

import com.ivy.capture.engine.PayeeSanitizer
import com.ivy.capture.engine.SenderFilter
import com.ivy.data.model.capture.CaptureDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Learns bank-alert structure from every review decision, so the parser needs fewer heuristics
 * and more facts as it goes:
 *
 * 1. **Skeleton extraction** — normalizes a message into a template by masking amounts, account
 *    numbers, reference ids, dates and VPAs (`<amt>`, `<acct>`, `<ref>`, ...). Two messages of the
 *    same bank template produce the same skeleton even though every amount differs.
 *
 * 2. **Discard learning** — a rejected template never reaches the review queue again.
 *
 * 3. **Approval learning** — promotes a template to "confirmed" and remembers the words around the
 *    merchant slot (`prefixAnchor`/`suffixAnchor`) so the next message of that template yields the
 *    merchant without re-running the heuristic payee matchers. VPA -> payee is learned separately,
 *    because a VPA identifies exactly one recipient while a bank template is shared by all merchants.
 *
 * Categories are intentionally NOT learned here: Ivy's categories are user data (UUIDs) and are
 * resolved by the capture engine, not by the SMS template.
 */
@Singleton
class SmsPatternLearner
    @Inject
    constructor(
        private val store: PatternStore,
    ) {
        @Serializable
        data class TemplateRecord(
            val senderKey: String,
            val skeleton: String,
            var approvedCount: Int = 0,
            var rejectedCount: Int = 0,
            var learnedType: CaptureDirection? = null,
            var learnedBankName: String? = null,
            var prefixAnchor: String? = null,
            var suffixAnchor: String? = null,
            var lastUpdated: Long = System.currentTimeMillis(),
        )

        @Serializable
        data class SenderRecord(
            val senderKey: String,
            var approvedCount: Int = 0,
            var rejectedCount: Int = 0,
            var learnedBankName: String? = null,
            var lastUpdated: Long = System.currentTimeMillis(),
        )

        @Serializable
        data class VpaRecord(
            val vpa: String,
            var payee: String,
            var usageCount: Int = 1,
            var lastUpdated: Long = System.currentTimeMillis(),
        )

        data class TemplateEvaluation(
            val isBlockedNonTransaction: Boolean = false,
            val isConfirmedTransaction: Boolean = false,
            val inferredPayee: String? = null,
            val inferredType: CaptureDirection? = null,
            val inferredBankName: String? = null,
            val confidence: Float = 0f,
        )

        @Serializable
        private data class PersistedPatterns(
            val templates: List<TemplateRecord> = emptyList(),
            val senders: List<SenderRecord> = emptyList(),
            val vpas: List<VpaRecord> = emptyList(),
        )

        private val templates = ConcurrentHashMap<String, TemplateRecord>()
        private val senders = ConcurrentHashMap<String, SenderRecord>()
        private val vpaMemory = ConcurrentHashMap<String, VpaRecord>()

        private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var pendingSaveJob: Job? = null

        @Volatile
        private var loaded = false

        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        private val urlRegex = Pattern.compile("https?://\\S+|www\\.\\S+", Pattern.CASE_INSENSITIVE)
        private val vpaRegex = Pattern.compile("\\b([a-zA-Z0-9._-]{2,}@[a-zA-Z]{2,})\\b")
        private val vpaTokenRegex = Regex("""^[a-zA-Z0-9._-]{2,}@[a-zA-Z]{2,}$""")
        private val amountPreRegex =
            Pattern.compile(
                "(?:rs\\.?|inr|₹|amt|amount)\\s*:?\\s*[\\d,]+(?:\\.\\d{1,2})?",
                Pattern.CASE_INSENSITIVE,
            )
        private val amountPostRegex =
            Pattern.compile(
                "[\\d,]+(?:\\.\\d{1,2})?\\s*(?:rs\\.?|inr|₹)",
                Pattern.CASE_INSENSITIVE,
            )
        private val acctRegex =
            Pattern.compile(
                "(?:a/c|acct|account|card)\\s*(?:no\\.?|number|ending(?:\\s+in|\\s+with)?|xx+|\\*+)?\\s*[:\\-]?\\s*[xX*#\\d]{3,16}|\\b[xX*]{2,}\\d{3,6}\\b",
                Pattern.CASE_INSENSITIVE,
            )
        private val dateTimeRegex =
            Pattern.compile(
                "\\b\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}\\b|\\b\\d{1,2}[\\s-](?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*(?:[\\s-]\\d{2,4})?\\b|\\b\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s*[ap]m)?\\b",
                Pattern.CASE_INSENSITIVE,
            )
        private val refRegex = Pattern.compile("\\b\\d{8,18}\\b|\\b(?=[a-zA-Z0-9]*\\d{4,})[a-zA-Z0-9]{10,22}\\b")
        private val numRegex = Pattern.compile("\\b\\d+(?:,\\d+)*(?:\\.\\d+)?\\b")
        private val multiSpaceRegex = Pattern.compile("\\s+")
        private val skeletonNoiseRegex = Regex("[^a-z<>\\s/:.-]")
        private val anchorSplitRegex = Regex("\\s+")

        // ---------------------------------------------------------------- lifecycle

        /** Loads persisted patterns once. Safe to call from every capture; no-op after the first run. */
        suspend fun load() {
            if (loaded) return
            // Read outside the lock: `synchronized` must not contain suspension points.
            val raw = runCatching { store.read() }.getOrNull()
            synchronized(this) {
                if (loaded) return
                if (raw != null) {
                    runCatching { json.decodeFromString<PersistedPatterns>(raw) }
                        .onSuccess { persisted ->
                            persisted.templates.forEach {
                                templates[compositeKey(it.senderKey, it.skeleton)] = it
                            }
                            persisted.senders.forEach { senders[it.senderKey] = it }
                            persisted.vpas.forEach { vpaMemory[it.vpa] = it }
                        }
                }
                loaded = true
            }
        }

        // ---------------------------------------------------------------- learning

        fun learnApproved(
            sender: String?,
            rawContent: String,
            resolvedPayee: String,
            resolvedDirection: CaptureDirection,
            resolvedBankName: String? = null,
        ) {
            if (rawContent.isBlank()) return
            val senderKey = SenderFilter.normalizeSenderKey(sender)
            if (extractSkeleton(rawContent).isBlank()) return

            val cleanPayee = resolvedPayee.trim().takeIf { !PayeeSanitizer.isGenericPayee(it) }
            val cleanBank =
                resolvedBankName?.trim()?.takeIf {
                    it.isNotBlank() && !it.equals("Unknown Bank", ignoreCase = true)
                }

            val vpa = extractVpa(rawContent)
            if (vpa != null && cleanPayee != null) {
                val existing = vpaMemory[vpa]
                vpaMemory[vpa] =
                    VpaRecord(
                        vpa = vpa,
                        payee = cleanPayee,
                        usageCount = (existing?.usageCount ?: 0) + 1,
                    )
            }

            val anchors = if (cleanPayee != null) extractPayeeAnchors(rawContent, cleanPayee) else null
            val effectiveSkeleton =
                if (anchors != null && cleanPayee != null) {
                    extractSkeleton(rawContent, cleanPayee).ifBlank { extractSkeleton(rawContent) }
                } else {
                    extractSkeleton(rawContent)
                }
            if (effectiveSkeleton.isBlank()) return

            bumpTemplate(
                senderKey = senderKey,
                skeleton = effectiveSkeleton,
                direction = resolvedDirection,
                bankName = cleanBank,
                anchors = anchors,
                approved = true,
            )
            if (senderKey != SenderFilter.ANY_SENDER) {
                bumpTemplate(
                    senderKey = SenderFilter.ANY_SENDER,
                    skeleton = effectiveSkeleton,
                    direction = resolvedDirection,
                    bankName = null,
                    anchors = anchors,
                    approved = true,
                )
                val senderRecord = senders.getOrPut(senderKey) { SenderRecord(senderKey = senderKey) }
                synchronized(senderRecord) {
                    senderRecord.approvedCount = (senderRecord.approvedCount + 1).coerceAtMost(5000)
                    if (cleanBank != null) senderRecord.learnedBankName = cleanBank
                    senderRecord.lastUpdated = System.currentTimeMillis()
                }
            }

            scheduleSave()
        }

        fun learnDiscarded(
            sender: String?,
            rawContent: String,
        ) {
            if (rawContent.isBlank()) return
            val senderKey = SenderFilter.normalizeSenderKey(sender)
            val skeleton = extractSkeleton(rawContent)
            if (skeleton.isBlank()) return

            // Only the exact sender is penalised: a discard from one bank must never block the
            // wildcard template shared by other banks.
            bumpTemplate(
                senderKey = senderKey,
                skeleton = skeleton,
                direction = null,
                bankName = null,
                anchors = null,
                approved = false,
            )
            if (senderKey != SenderFilter.ANY_SENDER) {
                val senderRecord = senders.getOrPut(senderKey) { SenderRecord(senderKey = senderKey) }
                synchronized(senderRecord) {
                    senderRecord.rejectedCount = (senderRecord.rejectedCount + 1).coerceAtMost(5000)
                    senderRecord.lastUpdated = System.currentTimeMillis()
                }
            }

            scheduleSave()
        }

        private fun bumpTemplate(
            senderKey: String,
            skeleton: String,
            direction: CaptureDirection?,
            bankName: String?,
            anchors: Pair<String, String?>?,
            approved: Boolean,
        ) {
            val record =
                templates.getOrPut(compositeKey(senderKey, skeleton)) {
                    TemplateRecord(senderKey = senderKey, skeleton = skeleton)
                }
            synchronized(record) {
                if (approved) {
                    record.approvedCount = (record.approvedCount + 1).coerceAtMost(1000)
                    if (record.rejectedCount > 0 && record.approvedCount >= record.rejectedCount) {
                        record.rejectedCount = 0
                    }
                    if (direction != null) record.learnedType = direction
                    if (bankName != null) record.learnedBankName = bankName
                    if (anchors != null) {
                        record.prefixAnchor = anchors.first
                        record.suffixAnchor = anchors.second
                    }
                } else {
                    record.rejectedCount = (record.rejectedCount + 1).coerceAtMost(1000)
                }
                record.lastUpdated = System.currentTimeMillis()
            }
        }

        // ---------------------------------------------------------------- evaluation

        fun evaluate(
            sender: String?,
            rawContent: String,
        ): TemplateEvaluation {
            if (rawContent.isBlank()) return TemplateEvaluation()
            val senderKey = SenderFilter.normalizeSenderKey(sender)
            val skeleton = extractSkeleton(rawContent)
            if (skeleton.isBlank()) return TemplateEvaluation()

            val exactMatch = templates[compositeKey(senderKey, skeleton)]
            val wildcardMatch = templates[compositeKey(SenderFilter.ANY_SENDER, skeleton)]
            val senderProfile = if (senderKey != SenderFilter.ANY_SENDER) senders[senderKey] else null
            val vpaMatch = lookupVpa(rawContent)

            var activeTemplate = exactMatch ?: wildcardMatch
            var preExtractedPayee: String? = null

            if (activeTemplate == null) {
                val candidates =
                    templates.values
                        .filter {
                            (it.senderKey == senderKey || it.senderKey == SenderFilter.ANY_SENDER) &&
                                it.approvedCount > it.rejectedCount &&
                                !it.prefixAnchor.isNullOrBlank()
                        }.sortedByDescending { if (it.senderKey == senderKey) 1 else 0 }

                for (candidate in candidates) {
                    val extracted =
                        extractPayeeUsingAnchors(
                            rawContent = rawContent,
                            prefixAnchor = candidate.prefixAnchor,
                            suffixAnchor = candidate.suffixAnchor,
                        )
                    if (!extracted.isNullOrBlank()) {
                        val maskedSkeleton = extractSkeleton(rawContent, extracted)
                        if (maskedSkeleton == candidate.skeleton) {
                            activeTemplate = candidate
                            preExtractedPayee = extracted
                            break
                        }
                    }
                }
            }

            if (activeTemplate != null) {
                val approved = activeTemplate.approvedCount
                val rejected = activeTemplate.rejectedCount

                // Require a few consistent discards before blocking a template: one accidental
                // discard used to poison every future alert of the same shape.
                if (rejected >= MIN_REJECTS_TO_BLOCK_TEMPLATE && rejected > approved) {
                    return TemplateEvaluation(
                        isBlockedNonTransaction = true,
                        confidence =
                            (rejected.toFloat() / (rejected + approved + 1).toFloat())
                                .coerceIn(0.65f, 0.99f),
                    )
                }

                if (approved > 0) {
                    val dynamicPayee =
                        vpaMatch?.payee?.takeIf { !PayeeSanitizer.isGenericPayee(it) }
                            ?: preExtractedPayee?.takeIf { !PayeeSanitizer.isGenericPayee(it) }
                            ?: extractPayeeUsingAnchors(
                                rawContent = rawContent,
                                prefixAnchor = activeTemplate.prefixAnchor,
                                suffixAnchor = activeTemplate.suffixAnchor,
                            )?.takeIf { !PayeeSanitizer.isGenericPayee(it) }

                    return TemplateEvaluation(
                        isConfirmedTransaction = true,
                        inferredPayee = dynamicPayee,
                        inferredType = activeTemplate.learnedType,
                        inferredBankName =
                            activeTemplate.learnedBankName
                                ?: senderProfile?.learnedBankName,
                        confidence = (0.80f + 0.04f * approved.coerceAtMost(5)).coerceAtMost(0.99f),
                    )
                }
            }

            if (vpaMatch != null) {
                return TemplateEvaluation(
                    inferredPayee = vpaMatch.payee.takeIf { !PayeeSanitizer.isGenericPayee(it) },
                    inferredBankName = senderProfile?.learnedBankName,
                    confidence = 0.85f,
                )
            }

            if (senderProfile != null) {
                if (senderProfile.rejectedCount >= MIN_REJECTS_TO_BLOCK_SENDER &&
                    senderProfile.approvedCount == 0 &&
                    senderProfile.learnedBankName == null
                ) {
                    return TemplateEvaluation(isBlockedNonTransaction = true, confidence = 0.75f)
                }
                if (senderProfile.learnedBankName != null) {
                    return TemplateEvaluation(
                        inferredBankName = senderProfile.learnedBankName,
                        confidence = 0.45f,
                    )
                }
            }

            return TemplateEvaluation()
        }

        // ---------------------------------------------------------------- templates

        fun extractSkeleton(
            rawContent: String,
            knownPayee: String? = null,
        ): String {
            if (rawContent.isBlank()) return ""
            var s = rawContent.trim().lowercase(Locale.ROOT)
            if (!knownPayee.isNullOrBlank() && knownPayee.trim().length >= 2) {
                val payeeLower = knownPayee.trim().lowercase(Locale.ROOT)
                val idx = s.indexOf(payeeLower)
                if (idx >= 0) {
                    // A payee that sits inside a VPA (`swiggy@ybl`) must mask the WHOLE VPA, otherwise
                    // the skeleton would keep the domain and two merchants of the same template would
                    // never match. Non-VPA payees keep their own placeholder.
                    val afterPayee = s.substring(idx + payeeLower.length)
                    val isVpa = knownPayee.contains("@") || afterPayee.startsWith("@")
                    val vpaMatch =
                        if (isVpa) {
                            vpaRegex.matcher(s).let { matcher ->
                                generateSequence { if (matcher.find()) matcher else null }
                                    .firstOrNull { idx >= it.start() && idx < it.end() }
                            }
                        } else {
                            null
                        }
                    s =
                        if (vpaMatch != null) {
                            s.substring(0, vpaMatch.start()) + "<vpa>" + s.substring(vpaMatch.end())
                        } else {
                            s.substring(0, idx) + " <payee> " + afterPayee
                        }
                }
            }
            s = urlRegex.matcher(s).replaceAll("<url>")
            s = vpaRegex.matcher(s).replaceAll("<vpa>")
            s = amountPreRegex.matcher(s).replaceAll("<amt>")
            s = amountPostRegex.matcher(s).replaceAll("<amt>")
            s = acctRegex.matcher(s).replaceAll("<acct>")
            s = dateTimeRegex.matcher(s).replaceAll("<date>")
            s = refRegex.matcher(s).replaceAll("<ref>")
            s = numRegex.matcher(s).replaceAll("<num>")
            s = skeletonNoiseRegex.replace(s, " ")
            s = multiSpaceRegex.matcher(s).replaceAll(" ").trim()
            return if (s.length > 240) s.substring(0, 240) else s
        }

        fun extractVpa(text: String?): String? {
            if (text.isNullOrBlank()) return null
            val matcher = vpaRegex.matcher(text)
            return if (matcher.find()) matcher.group(1)?.lowercase(Locale.ROOT) else null
        }

        fun lookupVpa(text: String?): VpaRecord? {
            val vpa = extractVpa(text) ?: return null
            return vpaMemory[vpa]
        }

        fun getStatsSummary(): Triple<Int, Int, Int> {
            val uniqueTemplates = templates.keys.count { !it.startsWith("${SenderFilter.ANY_SENDER}||") }
            val approvedTemplates =
                templates.values.count {
                    it.senderKey != SenderFilter.ANY_SENDER && it.approvedCount > 0
                }
            val blockedTemplates =
                templates.values.count {
                    it.senderKey != SenderFilter.ANY_SENDER &&
                        it.rejectedCount >= MIN_REJECTS_TO_BLOCK_TEMPLATE &&
                        it.rejectedCount > it.approvedCount
                }
            return Triple(uniqueTemplates, approvedTemplates, blockedTemplates)
        }

        /**
         * Forgets every discard so templates blocked by old review mistakes are tried again.
         * Approvals, learned bank names and VPA memory are kept.
         */
        fun clearDiscards() {
            templates.values.forEach { record ->
                synchronized(record) {
                    record.rejectedCount = 0
                    record.lastUpdated = System.currentTimeMillis()
                }
            }
            senders.values.forEach { record ->
                synchronized(record) {
                    record.rejectedCount = 0
                    record.lastUpdated = System.currentTimeMillis()
                }
            }
            scheduleSave()
        }

        fun removePatternsForSender(sender: String) {
            val senderKey = SenderFilter.normalizeSenderKey(sender)
            val removedSkeletons =
                templates.values
                    .filter { it.senderKey == senderKey }
                    .map { it.skeleton }
                    .toSet()
            templates.keys.removeAll { key ->
                key.startsWith("$senderKey||") ||
                    (
                        key.startsWith("${SenderFilter.ANY_SENDER}||") &&
                            key.substringAfter("${SenderFilter.ANY_SENDER}||") in removedSkeletons
                    )
            }
            senders.remove(senderKey)
            scheduleSave()
        }

        fun clearAll() {
            templates.clear()
            senders.clear()
            vpaMemory.clear()
            scheduleSave()
        }

        // ---------------------------------------------------------------- persistence

        private fun scheduleSave() {
            pendingSaveJob?.cancel()
            pendingSaveJob =
                persistScope.launch {
                    delay(SAVE_DEBOUNCE_MS)
                    runCatching { store.write(serialize()) }
                }
        }

        /** Serializes and persists immediately, bypassing the debounce (used by tests and `onStop`). */
        suspend fun flush() {
            pendingSaveJob?.cancel()
            store.write(serialize())
        }

        private fun serialize(): String {
            val snapshot =
                PersistedPatterns(
                    templates =
                        templates.values
                            .sortedByDescending { (it.approvedCount + it.rejectedCount) * 1000L + it.lastUpdated / 100000L }
                            .take(MAX_TEMPLATES)
                            .toList(),
                    senders =
                        senders.values
                            .sortedByDescending { it.approvedCount + it.rejectedCount }
                            .take(MAX_SENDERS)
                            .toList(),
                    vpas =
                        vpaMemory.values
                            .sortedByDescending { it.usageCount }
                            .take(MAX_VPAS)
                            .toList(),
                )
            return json.encodeToString(PersistedPatterns.serializer(), snapshot)
        }

        private fun compositeKey(
            senderKey: String,
            skeleton: String,
        ): String = "$senderKey||$skeleton"

        private fun extractPayeeAnchors(
            rawContent: String,
            payee: String,
        ): Pair<String, String?>? {
            val cleanText = multiSpaceRegex.matcher(rawContent.replace("\n", " ")).replaceAll(" ").trim()
            val idx = cleanText.indexOf(payee, ignoreCase = true)
            if (idx <= 0) return null

            val before = cleanText.substring(0, idx).trimEnd()
            val after = cleanText.substring(idx + payee.length).trimStart { !it.isLetterOrDigit() }

            val rawPrefixWords = before.split(" ").filter { it.isNotBlank() }.takeLast(2)
            val cleanPrefixWords =
                if (rawPrefixWords.any { w -> w.any { it.isDigit() } }) {
                    rawPrefixWords.filter { w -> !w.any { it.isDigit() } }
                } else {
                    rawPrefixWords
                }
            if (cleanPrefixWords.isEmpty()) return null
            val prefixAnchor = cleanPrefixWords.joinToString(" ").lowercase(Locale.ROOT)

            val suffixAnchor =
                anchorSplitRegex
                    .split(after)
                    .firstOrNull()
                    ?.trim { !it.isLetterOrDigit() }
                    ?.takeIf { it.isNotBlank() && !it.any { ch -> ch.isDigit() } }
                    ?.lowercase(Locale.ROOT)
            return prefixAnchor to suffixAnchor
        }

        private fun extractPayeeUsingAnchors(
            rawContent: String,
            prefixAnchor: String?,
            suffixAnchor: String?,
        ): String? {
            if (prefixAnchor.isNullOrBlank()) return null
            val cleanText = multiSpaceRegex.matcher(rawContent.replace("\n", " ")).replaceAll(" ").trim()
            val lower = cleanText.lowercase(Locale.ROOT)

            val prefixIdx = lower.indexOf(prefixAnchor)
            if (prefixIdx < 0) return null

            val startIdx = (prefixIdx + prefixAnchor.length).coerceAtMost(cleanText.length)
            val remainder = cleanText.substring(startIdx).trimStart()
            if (remainder.isBlank()) return null

            // Merchants of UPI templates are VPAs; return the whole handle so the caller can mask it
            // exactly like the unmasked skeleton does.
            val firstToken = remainder.takeWhile { !it.isWhitespace() }
            if (vpaTokenRegex.matches(firstToken) && !PayeeSanitizer.isGenericPayee(firstToken)) {
                return firstToken
            }

            val candidate =
                if (!suffixAnchor.isNullOrBlank()) {
                    val suffixIdx = remainder.lowercase(Locale.ROOT).indexOf(suffixAnchor)
                    if (suffixIdx > 0) remainder.substring(0, suffixIdx) else remainder
                } else {
                    remainder
                }

            val trimmed =
                candidate
                    .split(
                        Regex(
                            "(?:\\.|,|;|\\(|\\)|\\s+on\\s+|\\s+ref\\b|\\s+rrn\\b|\\s+utr\\b|\\s+avl\\b|\\s+bal\\b|\\s+final\\b)",
                            RegexOption.IGNORE_CASE,
                        ),
                    ).firstOrNull()
                    ?.trim(' ', '.', ',', ':', '-', '/', ';', '(', ')')
                    ?: return null

            val lowerTrimmed = trimmed.lowercase(Locale.ROOT)
            if (lowerTrimmed.startsWith("a/c") ||
                lowerTrimmed.startsWith("acct") ||
                lowerTrimmed.startsWith("account")
            ) {
                return null
            }

            return trimmed
                .takeIf { it.length in 2..45 && !it.all { ch -> ch.isDigit() } }
                ?.takeIf { !PayeeSanitizer.isGenericPayee(it) }
        }

        private companion object {
            const val MAX_TEMPLATES = 600
            const val MAX_SENDERS = 300
            const val MAX_VPAS = 500
            const val SAVE_DEBOUNCE_MS = 350L
            const val MIN_REJECTS_TO_BLOCK_TEMPLATE = 3
            const val MIN_REJECTS_TO_BLOCK_SENDER = 5
        }
    }
