package com.example.aftermath.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.work.*
import com.example.aftermath.AftermathApp
import com.example.aftermath.MainActivity
import com.example.aftermath.core.Preferences
import com.example.aftermath.domain.Direction
import com.example.aftermath.domain.Money
import com.example.aftermath.domain.financialZone
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.flow.first

enum class Notice(val title: String) {
    MORNING("Morning allowance"), DEBIT("New debit"), CREDIT("New credit"),
    DAILY_LIMIT("Daily allowance exceeded"), MONTH_WARNING("Monthly budget warning"),
    EXHAUSTED("Monthly budget exhausted"), MONTH_END("Month-end summary"),
    NEW_MONTH("New monthly budget"), REVIEW("Transactions to review"),
    SYNC_FAILURE("SMS synchronization issue"), PERMISSION("SMS permission issue")
}

class Notifications @Inject constructor(
    @ApplicationContext private val context: Context, private val prefs: Preferences, private val ledger: Ledger
) {
    suspend fun evaluate(live: Boolean = false) {
        val state = prefs.values.first()
        if (state[booleanPreferencesKey("notify.enabled")] != true) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val dashboard = ledger.dashboard()
        val date = dashboard.day
        val month = YearMonth.from(date)
        val allowance = dashboard.allowance
        val hidden = state[booleanPreferencesKey("notify.private")] != false
        suspend fun send(type: Notice, key: String, body: String) {
            if (state[booleanPreferencesKey("notify.${type.name}")] != true) return
            if (!prefs.claim("notice.${type.name}", key)) return
            manager.createNotificationChannel(NotificationChannel("budget", "Financial updates", NotificationManager.IMPORTANCE_DEFAULT))
            val target = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            @Suppress("MissingPermission")
            manager.notify(type.ordinal, NotificationCompat.Builder(context, "budget")
                .setContentTitle(type.title).setContentText(if (hidden) "Open Aftermath for details" else body)
                .setSmallIcon(android.R.drawable.ic_dialog_info).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(target).setAutoCancel(true).build())
        }
        val time = state[stringPreferencesKey("notify.time")]?.let {
            try { LocalTime.parse(it) } catch (_: java.time.DateTimeException) { null }
        } ?: LocalTime.of(8, 0)
        val now = ZonedDateTime.now(financialZone)
        if (allowance != null && now.toLocalTime() >= time) {
            send(Notice.MORNING, date.toString(), "Available today ${Money.display(allowance.availableToday)}")
        }
        if (allowance != null) {
            val budget = requireNotNull(dashboard.period).amount.toBigInteger()
            if (allowance.remainingToday.signum() < 0) send(Notice.DAILY_LIMIT, date.toString(), Money.display(allowance.remainingToday))
            if (allowance.remaining.signum() <= 0) send(Notice.EXHAUSTED, month.toString(), Money.display(allowance.remaining))
            else if (budget.signum() > 0 && allowance.remaining * 5.toBigInteger() <= budget) {
                send(Notice.MONTH_WARNING, month.toString(), "Remaining ${Money.display(allowance.remaining)}")
            }
            if (date.dayOfMonth <= 3) send(Notice.NEW_MONTH, month.toString(), Money.display(budget))
            if (allowance.daysLeft == 1 && now.toLocalTime() >= LocalTime.of(20, 0)) {
                send(Notice.MONTH_END, month.toString(), "Month-end remaining ${Money.display(allowance.remaining)}")
            }
        }
        if (live) dashboard.recent.firstOrNull { row ->
            row.smsId != null && row.receivedAt?.let { it in (now.toInstant().toEpochMilli() - 180_000)..now.toInstant().toEpochMilli() } == true
        }?.let { row ->
            send(if (row.direction == Direction.DEBIT) Notice.DEBIT else Notice.CREDIT, row.id.toString(), Money.display(row.amount))
        }
        if (dashboard.reviewCount > 0) send(Notice.REVIEW, date.toString(), "${dashboard.reviewCount} awaiting review")
        val sync = ledger.dao.sync()?.status.orEmpty()
        if (sync.startsWith("Synchronization failed")) send(Notice.SYNC_FAILURE, date.toString(), sync)
        if (sync.startsWith("SMS read permission")) send(Notice.PERMISSION, date.toString(), "Review Android app permissions")
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<FinanceTick>(1, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("finance-tick", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

class FinanceTick(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as AftermathApp
        app.automaticBackups.runWhenDue()
        app.refreshSurfaces()
        return Result.success()
    }
}
