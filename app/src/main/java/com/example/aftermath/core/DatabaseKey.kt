package com.example.aftermath.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object DatabaseKey {
    private const val alias = "aftermath-ledger-key-v1"
    private const val ivSize = 12

    @Synchronized
    fun load(context: Context, database: String): ByteArray {
        val wrapped = AtomicFile(File(context.noBackupFilesDir, "$database.key"))
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existingKey = store.getKey(alias, null) as? SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.unwrap(database, existingKey, wrapped)?.let { return it }
        check(!context.getDatabasePath(database).exists()) { "Encrypted ledger key is missing" }
        val key = existingKey ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
        val clear = ByteArray(32).also(SecureRandom()::nextBytes)
        try {
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(database.encodeToByteArray())
            check(cipher.iv.size == ivSize)
            val bytes = cipher.iv + cipher.doFinal(clear)
            val output = wrapped.startWrite()
            try {
                output.write(bytes)
                wrapped.finishWrite(output)
            } catch (failure: Exception) {
                wrapped.failWrite(output)
                throw failure
            }
            return clear
        } catch (failure: Exception) {
            clear.fill(0)
            throw failure
        }
    }

    private fun Cipher.unwrap(
        database: String, key: SecretKey?, wrapped: AtomicFile
    ): ByteArray? {
        if (!wrapped.baseFile.exists()) return null
        val bytes = wrapped.readFully()
        check(bytes.size == ivSize + 32 + 16 && key != null) { "Encrypted ledger key cannot be read" }
        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, ivSize))
        updateAAD(database.encodeToByteArray())
        return doFinal(bytes, ivSize, bytes.size - ivSize)
    }
}
