package com.example.aftermath.data.sms

import com.example.aftermath.domain.Direction
import java.time.LocalDate

data class BankSms(val providerId: Long?, val sender: String, val body: String, val receivedAt: Long, val sentAt: Long? = null)
data class MaskedAccount(val kind: String, val suffix: String)
data class ParsedPayment(
    val amount: Long, val direction: Direction, val account: MaskedAccount,
    val day: LocalDate, val occurredAt: Long?, val method: String?, val reference: String?,
    val balance: Long?, val description: String
)
sealed interface ParseResult {
    data object Ignore : ParseResult
    data class Review(val reason: String) : ParseResult
    data class Payment(val value: ParsedPayment) : ParseResult
    data class NeftConfirmation(val reference: String, val amount: Long, val completedOn: LocalDate) : ParseResult
}
interface BankSmsParser {
    val bank: String
    val version: Int
    fun supports(sender: String): Boolean
    fun parse(message: BankSms): ParseResult
}
