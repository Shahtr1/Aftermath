package com.example.aftermath.data.sms

import com.example.aftermath.domain.Direction
import com.example.aftermath.domain.Money
import com.example.aftermath.domain.financialZone
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.util.Locale
import javax.inject.Inject

class IciciParser @Inject constructor() : BankSmsParser {
    override val bank = "ICICI"
    override val version = 6

    private val senderPattern = Regex("""(?:[A-Z0-9]{2}-)?(?:ICICIB|ICICIT|ICICBK|ICICI)(?:-[A-Z])?""")
    private val monetaryValue = """([+−-]?\d[\d,]*(?:\.\d+)?)(?![\w,]|\.\d)"""
    private val money = """(?:Rs\.?|INR|₹)\s*$monetaryValue"""
    private val event = """\b(debited|credited)\b"""
    private val before = expression("""$money\s*(?:has\s+been\s+|is\s+|was\s+)?$event""")
    private val successfulOpeningDebit = expression(
        """^\s*Rs\.?\s*$monetaryValue\s+(?:has\s+been\s+|is\s+|was\s+)?successfully\s+debited\b"""
    )
    private val after = expression("""$event\s*(?:by|for|with|amount\s+of)?\s*:?\s*$money""")
    private val salaryCredit = expression("""\bcredited\s+with\s+salary\s+of\s*$money""")
    private val salaryPayer = expression(
        """\bInfo\s*:\s*([^;\r\n]{1,160}?)(?=(?:\s+|\.\s*)(?:ref(?:erence)?|rrn|utr|txn|(?:the\s+)?(?:(?:avl\.?|avail\.?|available|updated)\s+bal(?:ance)?|bal(?:ance)?\s*(?:is|:|Rs\.?|INR)))\b|[;\r\n]|\s*$)"""
    )
    private val generic = expression(event)
    private val anyMoney = expression(money)
    private val rejected = expression(
        """\b(?:otp|one[ -]time password|declin(?:e|ed)|fail(?:ed|ure)|unsuccessful|will\s+(?:not\s+)?be\s+debited|is\s+not\s+debited|to\s+be\s+debited|not\s+(?:been\s+)?successfully\s+debited|pending|scheduled|payment (?:reminder|due)|minimum amount due|mandate (?:registered|created|registration)|pre-approved|offer expires)\b"""
    )
    private val account = expression(
        """\b(a\s*/\s*c|acct\.?|acc\.?|account|card)\s*(?:no\.?\s*)?(?:ending\s*(?:in|with)?\s*)?[:#-]?\s*(?:[X*•-]+\s*)?(\d{3,6})\b"""
    )
    private val maskedBankAccount = expression(
        """\bdebited\s+from\s+(?:your\s+)?ICICI\s+Bank\s+(?:A\s*/\s*C\s+)?[X*\u2022]+\s*(\d{3,6})\b"""
    )
    private val reference = expression(
        """\b(?:UPI\s*(?:ref(?:erence)?|txn)|(?:UPI|IMPS|NEFT|RTGS)(?=\s*:)|RRN|UTR|(?:txn|transaction)\s*(?:id|no\.?|ref(?:erence)?)|ref(?:erence)?)\s*(?:no\.?\s*)?[:#/-]?\s*([A-Z0-9]{6,35})\b"""
    )
    private val balance = expression("""\b(?:(?:avl\.?|avail\.?|available|updated)\s*)?(?:bal(?:ance)?\.?)\s*(?:is|:)?\s*$money""")
    private val neftConfirmation = expression(
        """^\s*ICICI\s+Bank\s+NEFT\s+transaction\s+with\s+reference(?:\s+number)?\s+([A-Z]{2}\d{14})\s+for\s+$money\s+has\s+been\s+credited\s+to\s+the\s+beneficiary\s+account\s+on\s+(\d{2}-\d{2}-\d{4})\s+at\s+(\d{2}:\d{2}(?::\d{2})?)\s*\.?\s*$"""
    )
    private val pairedDebit = expression(
        """^\s*ICICI\s+Bank\s*,?\s*(?<source>(?:Acct\.?|Acc\.?|Account|A\s*/\s*C)\s*[:#-]?\s*[X*\u2022-]+\s*\d{3,6})\b\s+(?:is\s+|was\s+)?debited\s+(?:for|with|by)\s*:?\s*$money\s+on\s+\d{1,2}[-/](?:\d{1,2}|[A-Z]{3})[-/]\d{2,4}\b[\s.,;:-]+(?<recipient>[^;\r\n]{1,140}?)\s+credited\s*[.;]\s*(?:UPI|IMPS)\s*:\s*\d{6,35}(?!\w)"""
    )
    private val date = expression(
        """\b(?:on|date[: ])\s*(\d{1,2}[-/](?:\d{1,2}|[A-Z]{3})[-/]\d{2,4}|\d{4}-\d{2}-\d{2})(?!\w)(?:[ T](\d{1,2}:\d{2}(?::\d{2})?)(?:\s*(AM|PM)\b)?)?"""
    )
    private val invalidDate = expression("""\b(?:on|date[: ])\s*\d{1,4}[-/]""")
    private val description = expression("""\b(?:at|to|from)\s+([A-Z0-9][A-Z0-9@ .&'_/-]{1,65}?)(?=\s+(?:on|ref|via|upi|avl|available|to|from|at)\b|[;,\n]|$)""")
    private val towardsPayee = expression(
        """\btowards\s*:?\s*([^;,\r\n]{1,120}?)(?=(?:\s+|\.\s*)(?:via|on\s+\d|ref(?:erence)?|rrn|utr|txn|avl|avail|available|bal(?:ance)?)\b|[;,\r\n]|\s*$)"""
    )
    private val railNames = "UPI|IMPS|NEFT|RTGS|ATM|POS|VISA|MASTERCARD"
    private val viaRail = expression("""\bvia\s*:?\s*($railNames)\b""")
    private val rails = expression("""\b($railNames)\b""")
    private val formatters = listOf("d-M-uu", "d-M-uuuu", "d-MMM-uu", "d-MMM-uuuu", "uuuu-M-d").map {
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it)
            .toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT)
    }

    override fun supports(sender: String): Boolean = senderPattern.matches(sender.trim().uppercase(Locale.ROOT))

    override fun parse(message: BankSms): ParseResult {
        if (!supports(message.sender)) return ParseResult.Ignore
        val body = message.body
        if (rejected.containsMatchIn(body)) return ParseResult.Ignore
        neftConfirmation.matchEntire(body)?.let { confirmation ->
            val amount = Money.parse(confirmation.groupValues[2])?.takeIf { it > 0 }
                ?: return ParseResult.Review("Invalid NEFT confirmation amount")
            val day = parseDate(confirmation.groupValues[3])
                ?: return ParseResult.Review("Invalid NEFT confirmation date")
            val received = Instant.ofEpochMilli(message.receivedAt).atZone(financialZone).toLocalDate()
            if (day > received || parseTime(confirmation.groupValues[4], "") == null) {
                return ParseResult.Review("Invalid NEFT confirmation date or time")
            }
            return ParseResult.NeftConfirmation(confirmation.groupValues[1].uppercase(Locale.ROOT), amount, day)
        }
        val directions = generic.findAll(body).map { direction(it.groupValues[1]) }.toSet()
        if (!anyMoney.containsMatchIn(body)) {
            return if (directions.isEmpty()) ParseResult.Ignore else ParseResult.Review("Transaction amount unavailable")
        }
        if (directions.isEmpty()) {
            val transactionLanguage = expression("""\b(?:paid|received|spent|withdrawn|refunded|reversed|transferred|purchase|withdrawal|transaction)\b""")
            return if (transactionLanguage.containsMatchIn(body)) ParseResult.Review("Unrecognized transaction format")
            else ParseResult.Ignore
        }
        // This bank template names the debited account first and the recipient in a separate clause.
        val paired = if (directions.size == 2 && generic.findAll(body).count() == 2) {
            pairedDebit.find(body)?.takeUnless {
                anyMoney.containsMatchIn(requireNotNull(it.groups["recipient"]).value)
            }
        } else null
        if (directions.size != 1 && paired == null) return ParseResult.Review("Both debit and credit mentioned")
        val openingAmount = successfulOpeningDebit.find(body)?.groups?.get(1)
        val salaries = salaryCredit.findAll(body).map { it.groups[1]!! }.toList()
        val amounts = (before.findAll(body).map { it.groups[1]!! } +
            after.findAll(body).map { it.groups[2]!! } +
            salaries + listOfNotNull(openingAmount)).distinctBy { it.range }.toList()
        if (amounts.size != 1) return ParseResult.Review("Uncertain transaction amount")
        val amount = Money.parse(amounts.first().value)?.takeIf { it > 0 }
            ?: return ParseResult.Review("Invalid transaction amount")
        val accountScope = paired?.groups?.get("source")?.value ?: body
        val accounts = account.findAll(accountScope).map {
            val kind = if (it.groupValues[1].equals("card", true)) "Card" else "Account"
            MaskedAccount(kind, it.groupValues[2])
        }.toSet()
        val selected = when {
            accounts.size == 1 -> accounts.single()
            accounts.isEmpty() -> maskedBankAccount.find(body)?.let { MaskedAccount("Account", it.groupValues[1]) }
            else -> null
        } ?: return ParseResult.Review("Missing or ambiguous account")
        val received = Instant.ofEpochMilli(message.receivedAt).atZone(financialZone)
        val explicitDates = date.findAll(body).toList()
        if (explicitDates.size > 1) return ParseResult.Review("Multiple transaction dates")
        val explicit = explicitDates.singleOrNull()
        val selectedDay = if (explicit == null) {
            if (invalidDate.containsMatchIn(body)) return ParseResult.Review("Invalid transaction date")
            received.toLocalDate()
        } else parseDate(explicit.groupValues[1]) ?: return ParseResult.Review("Invalid transaction date")
        if (selectedDay > received.toLocalDate()) return ParseResult.Review("Transaction date after receipt")
        val time = explicit?.groupValues?.get(2)?.takeIf { it.isNotEmpty() }?.let {
            parseTime(it, explicit.groupValues[3]) ?: return ParseResult.Review("Invalid transaction time")
        }
        val recipient = paired?.groups?.get("recipient")?.value?.trim()
        val descriptiveRecipient = recipient?.takeUnless { account.containsMatchIn(it) }
        val statedPayee = openingAmount?.let {
            towardsPayee.find(body)?.groupValues?.get(1)?.trim()?.trimEnd('.')
                ?.takeIf { it.any(Char::isLetterOrDigit) }
        }
        val statedPayer = if (salaries.isEmpty()) null else salaryPayer.find(body)?.groupValues?.get(1)
            ?.trim()?.trimEnd('.')?.takeIf { it.any(Char::isLetterOrDigit) }
        val merchant = statedPayee ?: statedPayer ?: descriptiveRecipient ?: description.findAll(body).map { it.groupValues[1].trim().trimEnd('.') }.firstOrNull {
            !account.containsMatchIn(it) && parseTime(it, "") == null && !anyMoney.containsMatchIn(it)
        }.orEmpty()
        return ParseResult.Payment(ParsedPayment(
            amount, if (paired == null) directions.single() else Direction.DEBIT, selected, selectedDay,
            time?.let { selectedDay.atTime(it).atZone(financialZone).toInstant().toEpochMilli() },
            (viaRail.find(body)?.groupValues?.get(1) ?: rails.find(body)?.value)?.uppercase(Locale.ROOT)
                ?: if (selected.kind == "Card") "Card" else null,
            reference.find(body)?.groupValues?.get(1)?.uppercase(Locale.ROOT),
            balance.find(body)?.groupValues?.get(1)?.let(Money::parse), merchant
        ))
    }

    private fun parseDate(text: String): LocalDate? {
        val input = text.replace('/', '-')
        return formatters.firstNotNullOfOrNull { formatter ->
            try { LocalDate.parse(input, formatter) } catch (_: java.time.DateTimeException) { null }
        }
    }

    private fun parseTime(text: String, period: String): java.time.LocalTime? {
        val parts = text.split(':').mapNotNull(String::toIntOrNull)
        if (parts.size !in 2..3 || parts.size != text.count { it == ':' } + 1) return null
        val hour = if (period.isEmpty()) parts[0] else {
            if (parts[0] !in 1..12) return null
            parts[0] % 12 + if (period.equals("PM", true)) 12 else 0
        }
        return try { java.time.LocalTime.of(hour, parts[1], parts.getOrElse(2) { 0 }) }
        catch (_: java.time.DateTimeException) { null }
    }

    private fun direction(word: String) = if (word.equals("credited", true)) Direction.CREDIT else Direction.DEBIT
    private fun expression(value: String) = Regex(value, RegexOption.IGNORE_CASE)
}
