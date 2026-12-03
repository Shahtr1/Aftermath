package com.example.aftermath.data.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.example.aftermath.AftermathApp

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent).filterNotNull()
        val sender = parts.firstOrNull()?.originatingAddress ?: return
        val app = context.applicationContext as AftermathApp
        if (!app.icici.supports(sender) || parts.any { it.originatingAddress != sender }) return
        // The provider owns multipart assembly and the authoritative received timestamp.
        SyncSchedule.request(context, delaySeconds = 4)
    }
}
