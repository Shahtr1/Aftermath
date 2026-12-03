package com.example.aftermath

import com.example.aftermath.data.sms.*
import com.example.aftermath.domain.Direction
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class ParserTest(private val sender: String, private val body: String, private val expected: String) {
    @Test fun syntheticIciciMessagesHaveExactAmountsOrAreQuarantined() {
        val received = Instant.parse("2026-04-10T10:30:00Z").toEpochMilli()
        val parsed = IciciParser().parse(BankSms(1, sender, body, received))
        when (expected) {
            "ignore" -> assertEquals(ParseResult.Ignore, parsed)
            "review" -> assertTrue(parsed.toString(), parsed is ParseResult.Review)
            else -> {
                val payment = (parsed as ParseResult.Payment).value
                val (type, amount) = expected.split(" ")
                assertEquals(Direction.valueOf(type), payment.direction)
                assertEquals(amount.toLong(), payment.amount)
            }
        }
    }

    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{index} {2}")
        fun cases() = listOf(
            "AD-ICICIB" to ("Rs.1,250.50 debited from ICICI Bank A/c XX1234 on 06-Apr-26. UPI Ref 123456789012. Avl Bal Rs 4000" to "DEBIT 125050"),
            "VM-ICICIT-T" to ("A/c *9876 credited with INR 1500 via NEFT on 07/04/2026" to "CREDIT 150000"),
            "ICICIB" to ("Avl Bal INR 3000. INR 249.99 debited from card ending 1234 at TEST STORE on 2026-04-08" to "DEBIT 24999"),
            "ICICIB" to ("ATM withdrawal: INR 2,000 debited from Acct XX1234" to "DEBIT 200000"),
            "ICICIB" to ("UPI REFUND ₹99.95 credited to account XX1234" to "CREDIT 9995"),
            "ICICIB" to ("Reversal\nrs  1,23,456.78 has been\ncredited to A/C XX1234" to "CREDIT 12345678"),
            "ICICIB" to ("Rs 100 debited from A/c XX1234 via IMPS" to "DEBIT 10000"),
            "ICICIB" to ("rs 1,149.75 has been successfully DEBITED from ICICI Bank XX1234" to "DEBIT 114975"),
            "ICICIB" to ("Rs 149.00 was\nsuccessfully debited from A/c XX1234" to "DEBIT 14900"),
            "ICICIB" to ("Rs 149.00 has not been successfully debited from A/c XX1234" to "ignore"),
            "ICICIB" to ("Rs 149.00 will be debited from Card XX1234 towards Example subscription via UPI on 11-Apr-26" to "ignore"),
            "ICICIB" to ("Rs 149.00 successfully debited" to "review"),
            "ICICIB" to ("Rs 149.001 successfully debited from A/c XX1234" to "review"),
            "ICICIB" to ("Rs 149.00 will not be debited from Card XX1234 towards Example subscription" to "ignore"),
            "ICICIB" to ("A/c XX1234 is NOT debited for Rs. 149.00 on 09-Apr-26" to "ignore"),
            "ICICIB" to ("Rs 149.00 is not debited from A/c XX1234. Avl Bal Rs 900.00" to "ignore"),
            "ICICIB" to ("Credited with salary of Rs. 14,000.50 on 09-Apr-26. Info: EXAMPLE EMPLOYER" to "review"),
            "ICICIB" to ("Amount to be debited Rs. 149.00 from ICICI Bank Acc XX123" to "ignore"),
            "ICICIB" to ("Available balance Rs 1000" to "ignore"),
            "ICICIB" to ("OTP 123456 for Rs 100 debited from Account XX1234" to "ignore"),
            "ICICIB" to ("Offer expires tonight; spend INR 500" to "ignore"),
            "ICICIB" to ("Rs 100 payment reminder for card 1234" to "ignore"),
            "ICICIB" to ("Rs 100 debit failed from A/c XX1234" to "ignore"),
            "ICICIB" to ("Card payment of Rs 100 declined" to "ignore"),
            "ICICIB" to ("Payment Rs 100 pending; A/c XX1234" to "ignore"),
            "ICICIB" to ("Mandate registered on A/c XX1234 for Rs 100" to "ignore"),
            "ICICIB" to ("Rs 100 debited from A/c XX1234 and credited to A/c XX1235" to "review"),
            "ICICIB" to ("Rs 100 or Rs 200 was debited by Rs 300 from A/c XX1234" to "review"),
            "ICICIB" to ("Rs 100 debited" to "review"),
            "ICICIB" to ("Rs 1.234 debited from A/c XX1234" to "review"),
            "ICICIB" to ("Rs -10 debited from A/c XX1234" to "review"),
            "ICICIB" to ("Rs 0 debited from A/c XX1234" to "review"),
            "ICICIB" to ("Rs 92233720368547758.08 debited from A/c XX1234" to "review"),
            "ICICIB" to ("INR 100 debited from A/c XX1234 on 31/02/2026" to "review"),
            "ICICIB" to ("Rs 100 paid via UPI" to "review"),
            "OTHER" to ("Rs 100 debited from A/c XX1234" to "ignore")
        ).map { (sender, pair) -> arrayOf(sender, pair.first, pair.second) }
    }
}

class ParserMetadataTest {
    @Test fun beneficiaryConfirmationParsesAsNeftReceipt() {
        val received = Instant.parse("2026-04-10T10:30:00Z").toEpochMilli()
        val body = "ICICI Bank NEFT transaction with reference number AB10000000000001 for Rs. 1,234.56 " +
            "has been credited to the beneficiary account on 10-04-2026 at 13:34:45."
        val actual = IciciParser().parse(BankSms(1, "AD-ICICIB-S", body, received))
        assertEquals(ParseResult.NeftConfirmation("AB10000000000001", 123_456, LocalDate.parse("2026-04-10")), actual)
        val invalid = body.replace("13:34:45", "33:34:45")
        assertTrue(IciciParser().parse(BankSms(1, "AD-ICICIB-S", invalid, received)) is ParseResult.Review)
    }

    @Test fun salaryCreditKeepsAmountDateAndInfoPayerSeparateFromBalance() {
        val received = Instant.parse("2026-04-10T10:30:00Z").toEpochMilli()
        val body = "ICICI Bank Account XX1234 is credited with salary of Rs. 1,49,000.25 on 09-Apr-26. " +
            "Info: Example Employer Pvt. Ltd. Avl Bal Rs. 2,34,000.30."
        val value = (IciciParser().parse(BankSms(1, "ICICIB", body, received)) as ParseResult.Payment).value
        assertEquals(Direction.CREDIT, value.direction)
        assertEquals(14_900_025L, value.amount)
        assertEquals(LocalDate.parse("2026-04-09"), value.day)
        assertEquals("Example Employer Pvt. Ltd", value.description)
        assertEquals(23_400_030L, value.balance)
    }

    @Test fun salaryAlertWithAccAndTheAvailableBalancePreservesNeftInfo() {
        val received = Instant.parse("2026-04-10T10:30:00Z").toEpochMilli()
        val body = "ICICI Bank Acc XX123 is credited with salary of Rs. 1,23,456.78 on 09-Apr-26. " +
            "Info: NEFT-EXAMPLE001. The Avl Bal Rs. 2,34,567.89."
        val value = (IciciParser().parse(BankSms(1, "AD-ICICIT-S", body, received)) as ParseResult.Payment).value
        assertEquals(Direction.CREDIT, value.direction)
        assertEquals("123", value.account.suffix)
        assertEquals(12_345_678L, value.amount)
        assertEquals(LocalDate.parse("2026-04-09"), value.day)
        assertEquals("NEFT-EXAMPLE001", value.description)
        assertEquals("NEFT", value.method)
        assertEquals(23_456_789L, value.balance)
    }

    @Test fun rupeeFirstDebitKeepsPaisePayeeMethodAndBalanceSeparate() {
        val received = Instant.parse("2026-04-10T10:30:00Z").toEpochMilli()
        val body = "Rs. 149.00 successfully debited from ICICI Bank A/c XX1234 towards " +
            "Example.Store/BILL via UPI on 09-Apr-26. Avl Bal Rs. 999.12."
        val parsed = (IciciParser().parse(BankSms(1, "AD-ICICIB", body, received)) as ParseResult.Payment).value
        assertEquals(Direction.DEBIT, parsed.direction)
        assertEquals(14_900L, parsed.amount)
        assertEquals("\u20b9149.00", com.example.aftermath.domain.Money.display(parsed.amount))
        assertEquals(99_912L, parsed.balance)
        assertEquals("Example.Store/BILL", parsed.description)
        assertEquals("UPI", parsed.method)
        assertEquals(LocalDate.parse("2026-04-09"), parsed.day)
        val explicit = IciciParser().parse(BankSms(1, "AD-ICICIB",
            body.replace("Example.Store/BILL via UPI", "Example UPI Store via IMPS"), received)) as ParseResult.Payment
        assertEquals("IMPS", explicit.value.method)
        assertEquals("Example UPI Store", explicit.value.description)
    }

    @Test fun transfersPreserveBankAccountDirectionAndRailReferenceFromObservedTemplates() {
        val received = Instant.parse("2026-04-10T10:30:00Z").toEpochMilli()
        fun parse(body: String) = IciciParser().parse(BankSms(1, "AD-ICICIB-T", body, received))
        val debit = (parse(
            "ICICI Bank Acct XX1234 debited for Rs 12.50 on 09-Apr-26; TEST SHOP credited. UPI: 100000000001. Call TEST for help."
        ) as ParseResult.Payment).value
        assertEquals(Direction.DEBIT, debit.direction)
        assertEquals(1_250L, debit.amount)
        assertEquals("1234", debit.account.suffix)
        assertEquals("100000000001", debit.reference)
        assertEquals("UPI", debit.method)
        assertEquals(LocalDate.parse("2026-04-09"), debit.day)
        assertEquals("TEST SHOP", debit.description)
        val imps = (parse(
            "ICICI Bank Acct XX1234 debited with INR 525.80 on 09-Apr-26; Acct XX9876 credited. IMPS: 100000000002."
        ) as ParseResult.Payment).value
        assertEquals(Direction.DEBIT, imps.direction)
        assertEquals("1234", imps.account.suffix)
        assertEquals(52_580L, imps.amount)
        assertEquals("100000000002", imps.reference)
        val credit = (parse(
            "ICICI Bank, Acct XX9876 is credited with Rs 12.50 on 09-Apr-26 from TEST SENDER. UPI: 100000000003 - ICICI Bank."
        ) as ParseResult.Payment).value
        assertEquals(Direction.CREDIT, credit.direction)
        assertEquals("9876", credit.account.suffix)
        assertEquals(1_250L, credit.amount)
        assertEquals("100000000003", credit.reference)
        assertEquals("TEST SENDER", credit.description)
        val older = (parse(
            "Rs.42.00 debited from ICICI Bank XX1234 on 09-Apr-26. Bal Rs.999.99. RRN: 100000000004"
        ) as ParseResult.Payment).value
        assertEquals(4_200L, older.amount)
        assertEquals(99_999L, older.balance)
        assertEquals("100000000004", older.reference)
    }

    @Test fun mixedDirectionLookalikesStillRequireReview() {
        val received = Instant.parse("2026-04-10T10:30:00Z").toEpochMilli()
        listOf(
            "ICICI Bank Acct XX1234 debited for Rs 12.50 on 09-Apr-26; TEST SHOP credited.",
            "ICICI Bank Acct XX1234 debited for Rs 12.50 on 09-Apr-26; TEST SHOP credited with Rs 12.50. UPI: 100000000005.",
            "ICICI Bank Acct XX1234 debited for Rs 12.50 on 09-Apr-26; another Rs 20 to TEST SHOP credited. UPI: 100000000006.",
            "ICICI Bank Acct XX1234 debited for Rs 12.50 on 09-Apr-26; TEST SHOP credited. UPI: 100000000007. Acct XX9999 credited."
        ).forEach { fixture ->
            assertTrue(IciciParser().parse(BankSms(1, "AD-ICICIB", fixture, received)) is ParseResult.Review)
        }
    }

    @Test fun distinctBalanceReferenceAndExplicitTimeArePreserved() {
        val message = BankSms(1, "AD-ICICIB", "Avl bal INR 5000; INR 12.50 debited from A/c XX1234 to TEST SHOP on 09-04-26 3:20 PM UPI Ref 123456789012",
            Instant.parse("2026-04-10T10:30:00Z").toEpochMilli())
        val value = (IciciParser().parse(message) as ParseResult.Payment).value
        assertEquals(1_250L, value.amount)
        assertEquals(500_000L, value.balance)
        assertEquals("123456789012", value.reference)
        assertEquals("1234", value.account.suffix)
        assertEquals("TEST SHOP", value.description)
        assertEquals(LocalDate.parse("2026-04-09"), value.day)
        assertEquals(Instant.parse("2026-04-09T09:50:00Z").toEpochMilli(), value.occurredAt)
    }
}
