package com.example.aftermath.data.backup

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object BackupCipher {
    private val header = "AFTERMATH\u0001".encodeToByteArray()
    private const val SALT = 16
    private const val IV = 12
    private const val ROUNDS = 600_000

    fun encrypt(payload: ByteArray, password: CharArray): ByteArray {
        require(password.size >= 12)
        val random = SecureRandom()
        val salt = ByteArray(SALT).also(random::nextBytes)
        val iv = ByteArray(IV).also(random::nextBytes)
        val prefix = header + salt + iv
        val cipher = cipher(Cipher.ENCRYPT_MODE, password, salt, iv)
        cipher.updateAAD(prefix)
        return prefix + cipher.doFinal(payload)
    }

    fun decrypt(file: ByteArray, password: CharArray): ByteArray {
        val prefixLength = header.size + SALT + IV
        require(file.size >= prefixLength + 16 && file.copyOfRange(0, header.size).contentEquals(header))
        val salt = file.copyOfRange(header.size, header.size + SALT)
        val iv = file.copyOfRange(header.size + SALT, prefixLength)
        return cipher(Cipher.DECRYPT_MODE, password, salt, iv).apply {
            updateAAD(file, 0, prefixLength)
        }.doFinal(file, prefixLength, file.size - prefixLength)
    }

    private fun cipher(mode: Int, password: CharArray, salt: ByteArray, iv: ByteArray): Cipher {
        val spec = PBEKeySpec(password, salt, ROUNDS, 256)
        try {
            val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try {
                return Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
                }
            } finally { key.fill(0) }
        } finally { spec.clearPassword() }
    }
}

object CsvValue {
    fun escape(value: String): String {
        val risk = value.trimStart().firstOrNull() in listOf('=', '+', '-', '@') ||
            value.firstOrNull() in listOf('\t', '\r', '\n')
        val safe = if (risk) "'$value" else value
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }
}
