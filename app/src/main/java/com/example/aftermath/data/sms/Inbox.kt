package com.example.aftermath.data.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.coroutines.coroutineContext

interface SmsInbox {
    fun canRead(): Boolean
    suspend fun scan(after: Long, process: suspend (BankSms) -> Unit)
    suspend fun scanRecent(since: Long, process: suspend (BankSms) -> Unit)
}

class Inbox @Inject constructor(@ApplicationContext private val context: Context) : SmsInbox {
    override fun canRead(): Boolean = granted(Manifest.permission.READ_SMS)
    fun canReceive(): Boolean = granted(Manifest.permission.RECEIVE_SMS)
    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    override suspend fun scan(after: Long, process: suspend (BankSms) -> Unit) =
        scanRows("_id > ?", after, "_id ASC", Int.MAX_VALUE, process)

    override suspend fun scanRecent(since: Long, process: suspend (BankSms) -> Unit) =
        scanRows("date >= ?", since, "_id DESC", 64, process)

    private suspend fun scanRows(
        selection: String, value: Long, order: String, limit: Int, process: suspend (BankSms) -> Unit
    ) = withContext(Dispatchers.IO) {
        val columns = arrayOf("_id", "address", "body", "date", "date_sent")
        val cursor = context.contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, columns,
            selection, arrayOf(value.toString()), order) ?: error("SMS provider unavailable")
        cursor.use {
            var remaining = limit
            while (remaining > 0 && it.moveToNext()) {
                coroutineContext.ensureActive()
                if (!canRead()) throw SecurityException("SMS access interrupted")
                process(BankSms(it.getLong(0), it.getString(1).orEmpty(), it.getString(2).orEmpty(),
                    it.getLong(3), it.getLong(4).takeIf { timestamp -> timestamp > 0 }))
                remaining--
            }
        }
    }
}
