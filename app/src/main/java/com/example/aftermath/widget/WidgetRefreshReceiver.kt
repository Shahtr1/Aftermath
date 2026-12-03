package com.example.aftermath.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import com.example.aftermath.AftermathApp
import com.example.aftermath.domain.financialZone
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal fun nextWidgetMidnight(now: Instant): Instant =
    now.atZone(financialZone).toLocalDate().plusDays(1).atStartOfDay(financialZone).toInstant()

class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in refreshActions) return
        if (!schedule(context)) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                (context.applicationContext as AftermathApp).refreshWidgets()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("AftermathWidgets", "Could not refresh widgets after a date or clock event", error)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val MIDNIGHT = "com.example.aftermath.widget.MIDNIGHT"
        private const val IDLE_MIDNIGHT = "com.example.aftermath.widget.IDLE_MIDNIGHT"
        private val refreshActions = setOf(
            MIDNIGHT, IDLE_MIDNIGHT, Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED
        )

        internal fun schedule(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            val hasWidgets = manager.getAppWidgetIds(ComponentName(context, FinanceWidgetReceiver::class.java)).isNotEmpty() ||
                manager.getAppWidgetIds(ComponentName(context, SpendingHeatWidgetReceiver::class.java)).isNotEmpty()
            val alarm = context.getSystemService(AlarmManager::class.java)
            val midnight = alarmOperation(context, MIDNIGHT)
            val idleMidnight = alarmOperation(context, IDLE_MIDNIGHT)
            if (hasWidgets) {
                val triggerAt = nextWidgetMidnight(Instant.now()).toEpochMilli()
                // The narrow window covers normal use. The idle alarm covers Doze.
                // Delivery of either alarm moves both pending intents to the following midnight.
                alarm.setWindow(AlarmManager.RTC, triggerAt, TimeUnit.MINUTES.toMillis(10), midnight)
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, idleMidnight)
            } else {
                alarm.cancel(midnight)
                alarm.cancel(idleMidnight)
            }
            return hasWidgets
        }

        private fun alarmOperation(context: Context, action: String): PendingIntent =
            PendingIntent.getBroadcast(context, 0,
                Intent(context, WidgetRefreshReceiver::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE)
    }
}

abstract class DateAwareWidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        WidgetRefreshReceiver.schedule(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetRefreshReceiver.schedule(context)
    }
}
