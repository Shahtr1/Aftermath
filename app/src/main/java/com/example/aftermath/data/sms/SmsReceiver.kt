package com.example.aftermath.data.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Telephony
import android.util.Log
import com.example.aftermath.AftermathApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent).filterNotNull()
        val sender = parts.firstOrNull()?.originatingAddress ?: return
        val app = context.applicationContext as AftermathApp
        if (!app.icici.supports(sender) || parts.any { it.originatingAddress != sender }) return
        val body = parts.joinToString("") { it.messageBody.orEmpty() }
        val sentAt = parts.first().timestampMillis.takeIf { it > 0 }
        val receivedAt = System.currentTimeMillis()
        val startedAt = SystemClock.elapsedRealtime()
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                app.reconcileReceivedSms(sender, body, sentAt, receivedAt, startedAt)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("AftermathSms", "Could not finish the SMS receiver sync", error)
            } finally {
                pending.finish()
            }
        }
    }
}
