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

class Inbox @Inject constructor(@ApplicationContext private val context: Context) {
    fun canRead(): Boolean = granted(Manifest.permission.READ_SMS)
    fun canReceive(): Boolean = granted(Manifest.permission.RECEIVE_SMS)
    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    suspend fun scan(after: Long, process: suspend (BankSms) -> Unit) = withContext(Dispatchers.IO) {
        val columns = arrayOf("_id", "address", "body", "date", "date_sent")
        val cursor = context.contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, columns,
            "_id > ?", arrayOf(after.toString()), "_id ASC") ?: error("SMS provider unavailable")
        cursor.use {
            while (it.moveToNext()) {
                coroutineContext.ensureActive()
                if (!canRead()) throw SecurityException("SMS access interrupted")
                process(BankSms(it.getLong(0), it.getString(1).orEmpty(), it.getString(2).orEmpty(),
                    it.getLong(3), it.getLong(4).takeIf { timestamp -> timestamp > 0 }))
            }
        }
    }
}
