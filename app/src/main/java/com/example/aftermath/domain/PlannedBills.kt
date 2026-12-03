package com.example.aftermath.domain

import java.math.BigInteger
import java.time.LocalDate

data class BillBudget(
    val planned: BigInteger = BigInteger.ZERO,
    val coveredByDay: Map<LocalDate, BigInteger> = emptyMap()
) {
    val covered = coveredByDay.values.fold(BigInteger.ZERO, BigInteger::add)
    val reserved = planned - covered
}

private val billDescriptionWhitespace = Regex("\\s+")
private val bankSupportFooter = Regex(
    """^(?:to )?(?:dispute call|report (?:fraud|an unauthori[sz]ed)|(?:sms|text) block|(?:call|dial) \+?\d{6,})\b"""
)

internal fun billMatchDescription(description: String): String =
    description.trim().replace(billDescriptionWhitespace, " ").lowercase(java.util.Locale.ROOT)

internal fun billPaymentDescription(description: String): String? =
    description.trim().takeIf { it.isNotEmpty() && !bankSupportFooter.containsMatchIn(billMatchDescription(it)) }
