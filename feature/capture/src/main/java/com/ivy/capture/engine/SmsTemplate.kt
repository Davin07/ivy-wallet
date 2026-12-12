package com.ivy.capture.engine

/**
 * Turns a real bank SMS into a template that keeps its *shape* and throws away the
 * personal parts, so a format that fails to parse can be shared for a fix without
 * handing over balances, account numbers, counterparties or merchant names.
 *
 * Kept on purpose: punctuation, word order, and the financial vocabulary the parser
 * actually keys on (`debited`, `Avl bal`, `UPI Ref`, bank names, ...). Everything
 * else - every number, VPA/UPI handle, URL, and any word outside that vocabulary -
 * becomes a placeholder.
 *
 * One pass over one alternation: a placeholder written by one branch is never
 * re-read by another.
 */
object SmsTemplate {

    private const val WORD = "<w>"
    private const val NUM = "<n>"
    private const val VPA = "<vpa>"
    private const val URL = "<url>"

    /** Words a parser rule can depend on; everything else is treated as content. */
    private val KEEP = setOf(
        "a", "ac", "account", "amex", "au", "axis", "bandhan", "bob", "c", "canara", "amount", "amt", "and", "any", "as", "autopay", "avl", "avail",
        "available", "bal", "balance", "bank", "bill", "block", "by", "card", "charged", "credit",
        "cr", "cust", "customer", "date", "debit", "debited", "deducted", "do", "due", "eur",
        "for", "from", "has", "if", "imps", "in", "inr", "info", "is", "lmt", "limit", "mandate",
        "monthly", "neft", "not", "of", "on", "org", "paid", "payment", "ref", "refno", "rs",
        "citibank", "citi", "dbs", "federal", "hdfc", "hdfcbk", "hsbc", "icici", "idfc",
        "indusind", "jupiter", "kotak", "paytm", "pnb", "rbl", "sbi", "sbiinb", "standard",
        "chartered", "union", "yes", "rtgs", "sent", "spent", "standing", "the", "to", "towards", "trxn", "txn", "transaction",
        "upi", "usd", "vpa", "was", "withdrawn", "you", "your",
    )

    private val TOKENS = Regex(
        """(?<url>https?://\S+)""" +
            """|(?<vpa>[A-Za-z0-9._\-]{2,}@[A-Za-z0-9.\-]{2,})""" +
            """|(?<num>\d+)""" +
            """|(?<word>[A-Za-z]+)""",
        RegexOption.IGNORE_CASE,
    )

    fun sanitize(text: String): String {
        val out = TOKENS.replace(text) { match ->
            val groups = match.groups
            when {
                groups["url"] != null -> URL
                groups["vpa"] != null -> VPA
                groups["num"] != null -> NUM
                else -> {
                    val word = match.value
                    if (word.lowercase() in KEEP) word else WORD
                }
            }
        }
        return out.replace(Regex("""[ \t]+"""), " ").trim()
    }
}
