package com.example.aftermath.data.sms

import javax.inject.Inject

data class DiagnosticPattern(val structure: String, val count: Int)

class Diagnostics @Inject constructor(private val inbox: Inbox, private val parser: IciciParser) {
    private val tokens = Regex("""[A-Za-z]+|\d+|₹|[.,:/@*•-]""")
    private val safeWords = setOf("rs", "inr", "debited", "credited", "has", "been", "from", "to", "by",
        "for", "a", "c", "acct", "account", "card", "ending", "via", "on", "at", "ref", "no", "date",
        "transaction", "txn", "id", "atm", "upi", "neft", "imps", "rtgs", "utr", "rrn",
        "avl", "avail", "available", "bal", "balance", "refund", "reversal", "with", "is", "x", "xx", "xxxx")

    suspend fun inspect(): List<DiagnosticPattern> {
        val counts = linkedMapOf<String, Int>()
        inbox.scan(0) { sms ->
            if (parser.supports(sms.sender)) {
                val result = parser.parse(sms)
                if (result != ParseResult.Ignore) {
                    val status = when (result) {
                        is ParseResult.Payment -> "Parsed"
                        is ParseResult.NeftConfirmation -> "Transfer confirmation"
                        else -> "Review"
                    }
                    val shape = tokens.findAll(sms.body.take(400)).map { match ->
                        val word = match.value.lowercase(java.util.Locale.ROOT)
                        when {
                            word[0].isDigit() -> "#"
                            word in safeWords -> word
                            word.length == 1 && !word[0].isLetter() -> word
                            else -> "…"
                        }
                    }.take(70).joinToString(" ")
                    val label = "$status · $shape"
                    if (counts.size < 250 || label in counts) counts[label] = (counts[label] ?: 0) + 1
                }
            }
        }
        return counts.map { DiagnosticPattern(it.key, it.value) }.sortedByDescending { it.count }
    }
}
