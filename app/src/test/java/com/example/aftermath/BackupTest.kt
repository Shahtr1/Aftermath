package com.example.aftermath

import com.example.aftermath.data.backup.BackupCipher
import com.example.aftermath.data.backup.CsvValue
import org.junit.Assert.*
import org.junit.Test

class BackupTest {
    @Test fun authenticatedBackupRoundTripsAndRejectsTamperingAndWrongPassword() {
        val payload = "synthetic ledger payload".encodeToByteArray()
        val password = "synthetic long phrase".toCharArray()
        val encrypted = BackupCipher.encrypt(payload, password)
        assertFalse(encrypted.decodeToString().contains(payload.decodeToString()))
        assertArrayEquals(payload, BackupCipher.decrypt(encrypted, password))
        assertFalse(encrypted.contentEquals(BackupCipher.encrypt(payload, password)))
        assertThrows(Exception::class.java) { BackupCipher.decrypt(encrypted, "incorrect phrase".toCharArray()) }
        assertThrows(Exception::class.java) { BackupCipher.decrypt(encrypted.dropLast(1).toByteArray(), password) }
        encrypted[encrypted.lastIndex] = encrypted.last().inc()
        assertThrows(Exception::class.java) { BackupCipher.decrypt(encrypted, password) }
    }

    @Test fun csvProtectsFormulaTextAndEscapesQuotes() {
        assertEquals("\"'  =SUM(A1)\"", CsvValue.escape("  =SUM(A1)"))
        assertEquals("\"'@test\"", CsvValue.escape("@test"))
        assertEquals("\"hello,\"\"world\"\"\"", CsvValue.escape("hello,\"world\""))
    }
}
