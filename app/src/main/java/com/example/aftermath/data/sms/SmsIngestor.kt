package com.example.aftermath.data.sms

import androidx.room.withTransaction
import com.example.aftermath.core.database.*
import com.example.aftermath.domain.FinancialClock
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

enum class IngestOutcome { IGNORED, IMPORTED, REVIEW, DUPLICATE }

@Singleton
class SmsIngestor @Inject constructor(
    private val db: LedgerDatabase,
    private val icici: IciciParser,
    private val clock: FinancialClock
) {
    private val parsers: List<BankSmsParser> = listOf(icici)
    private val dao get() = db.ledger()

    suspend fun ingest(message: BankSms): IngestOutcome {
        val parser = parsers.firstOrNull { it.supports(message.sender) } ?: return IngestOutcome.IGNORED
        val parsed = parser.parse(message)
        if (parsed == ParseResult.Ignore) return IngestOutcome.IGNORED
        return db.withTransaction {
            val key = fingerprint(message)
            if (dao.tombstoned(key) || dao.smsByFingerprint(key) != null) return@withTransaction IngestOutcome.DUPLICATE
            if (parsed is ParseResult.Payment) {
                val paymentKey = paymentFingerprint(parser.bank, parsed.value)
                if (paymentKey != null && dao.tombstoned(paymentKey)) return@withTransaction IngestOutcome.DUPLICATE
            }
            val smsId = dao.insertSms(SmsRecord(providerId = message.providerId, fingerprint = key,
                sender = message.sender, body = message.body, receivedAt = message.receivedAt, sentAt = message.sentAt))
            applyParse(smsId, parser, parsed, message.receivedAt)
        }
    }

    suspend fun retry(id: Long): IngestOutcome? = retry(id, olderOnly = false)

    suspend fun upgradeOpenReviews(): Long {
        var after = 0L
        var imported = 0L
        while (true) {
            val ids = dao.olderOpenReviews(icici.version, after)
            if (ids.isEmpty()) return imported
            for (id in ids) {
                if (retry(id, olderOnly = true) == IngestOutcome.IMPORTED) imported++
            }
            after = ids.last()
        }
    }

    private suspend fun retry(id: Long, olderOnly: Boolean): IngestOutcome? = db.withTransaction {
        val review = dao.review(id)?.takeIf { it.status == "OPEN" } ?: return@withTransaction null
        if (dao.entryBySms(id) != null) return@withTransaction null
        val sms = dao.sms(id) ?: return@withTransaction null
        val parser = parsers.firstOrNull { it.supports(sms.sender) } ?: return@withTransaction null
        if (olderOnly && review.parserVersion >= parser.version) return@withTransaction null
        val message = BankSms(sms.providerId, sms.sender, sms.body, sms.receivedAt, sms.sentAt)
        val result = parser.parse(message)
        if (result == ParseResult.Ignore) {
            dao.putReview(review.copy(reason = "No confirmed payment", parserVersion = parser.version, status = "IGNORED"))
            return@withTransaction IngestOutcome.IGNORED
        }
        val paymentKey = (result as? ParseResult.Payment)?.let { paymentFingerprint(parser.bank, it.value) }
        if (paymentKey != null && dao.tombstoned(paymentKey)) {
            dao.putReview(review.copy(reason = "Previously deleted payment", parserVersion = parser.version, status = "IGNORED"))
            return@withTransaction IngestOutcome.DUPLICATE
        }
        applyParse(id, parser, result, sms.receivedAt)
    }

    private suspend fun applyParse(smsId: Long, parser: BankSmsParser, parsed: ParseResult, receivedAt: Long): IngestOutcome {
        when (parsed) {
            ParseResult.Ignore -> return IngestOutcome.IGNORED
            is ParseResult.Review -> return review(smsId, parser, parsed.reason)
            is ParseResult.Payment -> {
                val payment = parsed.value
                val mask = payment.account
                val candidates = dao.candidates(parser.bank, mask.kind, mask.suffix)
                if (candidates.size > 1) return review(smsId, parser, "Multiple accounts match the mask")
                val account = candidates.singleOrNull()?.id ?: dao.insertAccount(
                    Account(bank = parser.bank, kind = mask.kind, suffix = mask.suffix,
                        name = "${parser.bank} ${mask.kind} •${mask.suffix}")
                )
                val day = payment.day.toEpochDay()
                val same = dao.sameValue(account, day, payment.amount, payment.direction)
                if (payment.reference != null) {
                    val window = java.time.Duration.ofDays(2).toMillis()
                    if (dao.hasNearbyReference(payment.reference, receivedAt - window, receivedAt + window)) {
                        return review(smsId, parser, "Possible duplicate bank reference")
                    }
                    if (same.any { it.reference == null }) return review(smsId, parser, "Possible duplicate without bank reference")
                } else if (same.isNotEmpty()) return review(smsId, parser, "Same-day payment without a distinct reference")
                val now = clock.now()
                dao.insertEntry(Entry(accountId = account, smsId = smsId, amount = payment.amount,
                    direction = payment.direction, day = day, occurredAt = payment.occurredAt, receivedAt = receivedAt,
                    description = payment.description, method = payment.method, reference = payment.reference,
                    balance = payment.balance, category = null, createdAt = now, modifiedAt = now, parserVersion = parser.version))
                dao.review(smsId)?.let { dao.putReview(it.copy(status = "RESOLVED")) }
                return IngestOutcome.IMPORTED
            }
        }
    }

    private suspend fun review(id: Long, parser: BankSmsParser, reason: String): IngestOutcome {
        dao.putReview(Review(id, reason, parser.version))
        return IngestOutcome.REVIEW
    }

    private fun fingerprint(sms: BankSms): String {
        val source = "${sms.sender.trim().uppercase(Locale.ROOT)}\u0000${sms.sentAt ?: sms.receivedAt}\u0000${sms.body}"
        return digest(source)
    }
}

internal fun paymentFingerprint(bank: String, payment: ParsedPayment): String? = payment.reference?.let { ref ->
    digest(listOf("payment", bank, payment.account.kind, payment.account.suffix, payment.direction.name,
        payment.amount, payment.day, ref).joinToString("\u0000"))
}

private fun digest(source: String): String =
    MessageDigest.getInstance("SHA-256").digest(source.toByteArray(StandardCharsets.UTF_8))
        .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
