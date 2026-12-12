package com.ivy.capture.engine.parser

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Bulk audit of a real SMS inbox export, so unknown bank formats are found by machine
 * instead of by scrolling through the phone.
 *
 * Point `SMS_XML` at an export from "SMS Backup & Restore" (or any XML with `<sms>`
 * elements carrying `address` and `body` attributes) and run:
 *
 *   SMS_XML=/path/sms-2026.xml ./gradlew :feature:capture:testDebugUnitTest \
 *       --tests '*SmsCorpusAuditTest*' -i
 *
 * The report is printed and written next to the export as `sms-audit.csv`. Nothing is
 * asserted: this is a measuring tool, skipped when the variable is unset.
 */
class SmsCorpusAuditTest {

    private data class Msg(val address: String, val body: String)

    @Test
    fun `audit an sms xml export`() {
        val path = System.getenv("SMS_XML")
        assumeTrue("SMS_XML not set - corpus audit skipped", !path.isNullOrBlank())
        val file = File(path!!)
        assumeTrue("SMS_XML file missing: $file", file.isFile)

        val messages = readMessages(file)
        val rows = messages.map { msg -> msg to FinancialParser.parse(rawText = msg.body, title = msg.address) }
        val financial = rows.filter { it.second.isFinancial }
        val captured = financial.filter { it.second.amount != null && it.second.type != null }
        val alone = financial.filter { it !in captured }

        val report = buildString {
            appendLine("messages=${messages.size} financial=${financial.size} captured=${captured.size}")
            appendLine("parse_rate=${"%.1f".format(captured.size * 100.0 / financial.size.coerceAtLeast(1))}%")
            val reasons = alone.groupingBy { it.second.rejectReason ?: "no amount/direction" }
                .eachCount().entries.sortedByDescending { it.value }
            reasons.forEach { (reason, count) -> appendLine("missing[$count] $reason") }
            val senders = alone.groupingBy { it.first.address }.eachCount().entries
                .sortedByDescending { it.value }.take(15)
            senders.forEach { (sender, count) -> appendLine("sender[$count] $sender") }
        }
        println(report)

        val csv = File(file.parentFile, "sms-audit.csv")
        csv.writeText(buildString {
            appendLine("address,isFinancial,amountPaise,direction,payee,accountTail,reason,body")
            rows.forEach { (msg, p) ->
                appendLine(
                    listOf(
                        msg.address.escape(),
                        p.isFinancial,
                        p.amount ?: "",
                        p.type ?: "",
                        p.payee.orEmpty().escape(),
                        p.accountNumber.orEmpty(),
                        (p.rejectReason ?: "").escape(),
                        msg.body.replace("\n", " ").escape(),
                    ).joinToString(",")
                )
            }
        })
        println("csv=$csv")
    }

    private fun String.escape() = "\"" + replace("\"", "\"\"") + "\""

    private fun readMessages(file: File): List<Msg> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("sms")
        return (0 until nodes.length).mapNotNull { i ->
            val el = nodes.item(i)
            val address = el.attributes?.getNamedItem("address")?.nodeValue.orEmpty()
            val body = el.attributes?.getNamedItem("body")?.nodeValue.orEmpty()
            if (body.isBlank()) null else Msg(address, body)
        }
    }
}
