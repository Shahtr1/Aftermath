package com.example.aftermath.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.aftermath.domain.FinancialClock
import dagger.hilt.android.qualifiers.ApplicationContext
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.time.LocalDate
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class BackupCadence(val label: String) {
    WEEKLY("Weekly"), MONTHLY("Monthly"), YEARLY("Yearly");

    fun after(date: LocalDate): LocalDate = when (this) {
        WEEKLY -> date.plusWeeks(1)
        MONTHLY -> date.plusMonths(1)
        YEARLY -> date.plusYears(1)
    }
}

data class AutomaticBackupStatus(
    val cadence: BackupCadence? = null,
    val due: LocalDate? = null,
    val lastBackup: LocalDate? = null,
    val problem: String? = null,
    val hasPassword: Boolean = false
)

// This store is device-local. The portable archive never includes URI grants or the wrapped password.
private val Context.backupSchedule by preferencesDataStore("automatic_backup")
private val folderKey = stringPreferencesKey("folder")
private val cadenceKey = stringPreferencesKey("cadence")
private val secretKey = stringPreferencesKey("secret")
private val secretScopeKey = stringPreferencesKey("secret_scope")
private val dueKey = stringPreferencesKey("due")
private val completedKey = stringPreferencesKey("completed")
private val problemKey = stringPreferencesKey("problem")
private const val grantFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
private const val devicePasswordScope = "aftermath-backup-password-v2"

internal class BackupPasswordUnavailable(cause: Throwable? = null) :
    IllegalStateException("Set the backup password again in Backup and recovery.", cause)

@Singleton
class AutomaticBackups internal constructor(
    context: Context,
    private val archive: BackupFiles,
    private val clock: FinancialClock,
    private val store: DataStore<Preferences>
) {
    @Inject constructor(@ApplicationContext context: Context, archive: BackupFiles, clock: FinancialClock) :
        this(context, archive, clock, context.backupSchedule)

    private val resolver = context.contentResolver
    private val gate = Mutex()

    val status = store.data.map { settings ->
        AutomaticBackupStatus(
            settings[cadenceKey]?.let(BackupCadence::valueOf),
            settings[dueKey]?.let(LocalDate::parse),
            settings[completedKey]?.let(LocalDate::parse),
            settings[problemKey],
            settings[secretKey] != null && settings.passwordScope() != null
        )
    }

    suspend fun setPassword(password: CharArray) {
        try {
            withContext(Dispatchers.IO) {
                gate.withLock {
                    require(password.size in 12..200)
                    val wrapped = AutomaticBackupSecret.seal(devicePasswordScope, password)
                    store.edit {
                        it[secretKey] = wrapped
                        it[secretScopeKey] = devicePasswordScope
                        it.remove(problemKey)
                    }
                }
            }
        } finally {
            password.fill('\u0000')
        }
    }

    suspend fun exportWithSavedPassword(uri: Uri) = withSavedPassword { archive.export(uri, it) }

    suspend fun restoreWithSavedPassword(uri: Uri) = withSavedPassword { archive.restore(uri, it) }

    suspend fun configure(folder: Uri, cadence: BackupCadence, password: CharArray? = null) {
        try {
            withContext(Dispatchers.IO) {
                gate.withLock {
                    require(DocumentsContract.isTreeUri(folder) && (password == null || password.size in 12..200))
                    val address = folder.toString()
                    val settings = store.data.first()
                    val former = settings[folderKey]
                    val wrapped = password?.let { AutomaticBackupSecret.seal(devicePasswordScope, it) }
                    if (wrapped == null) openPassword(settings).fill('\u0000')
                    resolver.takePersistableUriPermission(folder, grantFlags)
                    try {
                        store.edit {
                            if (wrapped == null) it.retainPasswordScope()
                            else {
                                it[secretKey] = wrapped
                                it[secretScopeKey] = devicePasswordScope
                            }
                            it[folderKey] = address
                            it[cadenceKey] = cadence.name
                            it[dueKey] = cadence.after(clock.today()).toString()
                            it.remove(problemKey)
                        }
                    } catch (failure: Exception) {
                        if (former != address) release(address)
                        throw failure
                    }
                    if (former != null && former != address) release(former)
                }
            }
        } finally {
            password?.fill('\u0000')
        }
    }

    suspend fun setCadence(cadence: BackupCadence?) = withContext(Dispatchers.IO) {
        gate.withLock {
            val address = store.data.first()[folderKey]
            store.edit {
                if (cadence == null) {
                    it.retainPasswordScope()
                    it.remove(folderKey)
                    it.remove(cadenceKey)
                    it.remove(dueKey)
                    it.remove(problemKey)
                } else if (address != null && it[cadenceKey] != cadence.name) {
                    it[cadenceKey] = cadence.name
                    it[dueKey] = cadence.after(clock.today()).toString()
                }
            }
            if (cadence == null && address != null) release(address)
        }
    }

    suspend fun runWhenDue() = withContext(Dispatchers.IO) {
        gate.withLock {
            val settings = store.data.first()
            val due = settings[dueKey]?.let(LocalDate::parse) ?: return@withLock
            val today = clock.today()
            if (today < due) return@withLock
            val cadence = BackupCadence.valueOf(requireNotNull(settings[cadenceKey]))
            try {
                val address = requireNotNull(settings[folderKey])
                val folder = Uri.parse(address)
                val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
                val password = openPassword(settings)
                try {
                    val fileName = "aftermath-$today-${UUID.randomUUID().toString().take(8)}.afbackup"
                    val file = requireNotNull(DocumentsContract.createDocument(resolver, parent, "application/octet-stream", fileName))
                    try {
                        archive.export(file, password)
                    } catch (failure: Exception) {
                        runCatching { DocumentsContract.deleteDocument(resolver, file) }
                        throw failure
                    }
                } finally {
                    password.fill('\u0000')
                }
                store.edit {
                    it[completedKey] = today.toString()
                    it[dueKey] = cadence.after(today).toString()
                    it.remove(problemKey)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val message = when (failure) {
                    is BackupPasswordUnavailable -> requireNotNull(failure.message)
                    is SecurityException -> "Select the backup folder again to restore access."
                    else -> "Automatic backup failed. Check the backup folder and free space."
                }
                if (settings[problemKey] != message) store.edit { it[problemKey] = message }
            }
        }
    }

    private suspend fun withSavedPassword(action: suspend (CharArray) -> Unit) = withContext(Dispatchers.IO) {
        val password = openPassword(store.data.first())
        try {
            action(password)
        } finally {
            password.fill('\u0000')
        }
    }

    private fun openPassword(settings: Preferences): CharArray {
        val wrapped = settings[secretKey] ?: throw BackupPasswordUnavailable()
        val scope = settings.passwordScope() ?: throw BackupPasswordUnavailable()
        return try {
            AutomaticBackupSecret.open(scope, wrapped)
        } catch (failure: GeneralSecurityException) {
            throw BackupPasswordUnavailable(failure)
        } catch (failure: IllegalArgumentException) {
            throw BackupPasswordUnavailable(failure)
        } catch (failure: IllegalStateException) {
            throw BackupPasswordUnavailable(failure)
        }
    }

    private fun release(address: String) {
        runCatching { resolver.releasePersistableUriPermission(Uri.parse(address), grantFlags) }
    }
}

private fun Preferences.passwordScope(): String? = this[secretScopeKey] ?: this[folderKey]

private fun MutablePreferences.retainPasswordScope() {
    if (this[secretKey] != null && this[secretScopeKey] == null) {
        this[folderKey]?.let { this[secretScopeKey] = it }
    }
}

internal object AutomaticBackupSecret {
    private const val alias = "aftermath-automatic-backup-v1"
    private const val ivSize = 12

    fun seal(folder: String, password: CharArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.updateAAD(folder.encodeToByteArray())
        val bytes = Charsets.UTF_8.encode(CharBuffer.wrap(password))
        return try {
            val encrypted = cipher.doFinal(bytes.array(), bytes.arrayOffset() + bytes.position(), bytes.remaining())
            check(cipher.iv.size == ivSize)
            Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
        } finally {
            bytes.array().fill(0)
        }
    }

    fun open(folder: String, sealed: String): CharArray {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        require(bytes.size > ivSize + 16)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, bytes, 0, ivSize))
        cipher.updateAAD(folder.encodeToByteArray())
        val decrypted = cipher.doFinal(bytes, ivSize, bytes.size - ivSize)
        try {
            val characters = Charsets.UTF_8.decode(ByteBuffer.wrap(decrypted))
            return try {
                CharArray(characters.remaining()).also(characters::get)
            } finally {
                characters.array().fill('\u0000')
            }
        } finally {
            decrypted.fill(0)
        }
    }

    @Synchronized
    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        check(create) { "The automatic backup password must be entered again" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
}
