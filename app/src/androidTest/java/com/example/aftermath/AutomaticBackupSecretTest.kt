package com.example.aftermath

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aftermath.data.backup.AutomaticBackupSecret
import com.example.aftermath.data.backup.BackupCipher
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutomaticBackupSecretTest {
    @Test fun wrappedPasswordIsScopedToTheFolderAndCanCreateAPortableArchive() {
        val folder = "content://backup.test/tree/local"
        val password = "portable test password".toCharArray()
        val wrapped = AutomaticBackupSecret.seal(folder, password)
        assertFalse(wrapped.contains(password.concatToString()))
        assertTrue(runCatching { AutomaticBackupSecret.open("$folder/other", wrapped) }.isFailure)
        val unlocked = AutomaticBackupSecret.open(folder, wrapped)
        try {
            assertArrayEquals(password, unlocked)
            val payload = "Synthetic backup".encodeToByteArray()
            val archive = BackupCipher.encrypt(payload, unlocked)
            assertArrayEquals(payload, BackupCipher.decrypt(archive, password))
        } finally {
            unlocked.fill('\u0000')
            password.fill('\u0000')
        }
    }
}
