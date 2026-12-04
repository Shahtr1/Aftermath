package com.example.aftermath.data.sms

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.room.withTransaction
import androidx.work.*
import com.example.aftermath.AftermathApp
import com.example.aftermath.core.database.LedgerDatabase
import com.example.aftermath.core.database.PendingSmsAlert
import com.example.aftermath.core.database.SyncState
import com.example.aftermath.domain.FinancialClock
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

private const val SMS_PROVIDER_SETTLE_MILLIS = 4_000L
private const val SMS_RECEIVER_BUDGET_MILLIS = 8_000L
private const val SMS_PROVIDER_READY_AT = "smsProviderReadyAt"
private const val ALERT_ID = "alertId"
private const val RECOVER_RECENT = "recoverRecent"
private val recentWindowMillis = TimeUnit.DAYS.toMillis(1)
private val receiptToleranceMillis = TimeUnit.MINUTES.toMillis(2)
private val diagnosticsRetentionMillis = TimeUnit.DAYS.toMillis(7)
private val pendingAlertStatuses = setOf("PENDING", "WAITING_FOR_INBOX", "BLOCKED_PERMISSION", "RETRYING")
private val widgetAlertStatuses = setOf("IMPORTED", "REVIEW", "DUPLICATE")

internal enum class AlertWorkResult { COMPLETE, RETRY, BLOCKED }

private enum class InboxScanResult { CHECKED, RETRY, BLOCKED }

private val PendingSmsAlert.pending: Boolean get() = status in pendingAlertStatuses

private fun contentKey(sender: String, body: String): String =
    digest("${sender.trim().uppercase(Locale.ROOT)}\u0000${body.replace("\r\n", "\n").trim()}")

private fun digest(value: String) =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).toHexString()

@Singleton
class SmsSync internal constructor(
    private val db: LedgerDatabase, private val inbox: SmsInbox, private val ingestor: SmsIngestor,
    private val clock: FinancialClock, private val barrier: SyncBarrier
) {
    @Inject constructor(
        db: LedgerDatabase, inbox: Inbox, ingestor: SmsIngestor, clock: FinancialClock, barrier: SyncBarrier
    ) : this(db, inbox as SmsInbox, ingestor, clock, barrier)

    private val dao get() = db.ledger()

    internal suspend fun recordAlert(sender: String, body: String, sentAt: Long?, receivedAt: Long): String {
        val key = contentKey(sender, body)
        val id = digest("$key:${sentAt ?: receivedAt}")
        dao.insertSmsAlert(PendingSmsAlert(id = id, contentKey = key, sentAt = sentAt,
            receivedAt = receivedAt, updatedAt = receivedAt))
        return id
    }

    internal suspend fun alert(id: String): PendingSmsAlert? = dao.smsAlert(id)

    suspend fun run(full: Boolean, recoverRecent: Boolean = false): Boolean = barrier.mutex.withLock {
        scan(full, recoverRecent) != InboxScanResult.RETRY
    }

    internal suspend fun reconcileAlert(id: String): AlertWorkResult = barrier.mutex.withLock {
        val initial = alert(id)
        if (initial?.pending != true) return@withLock AlertWorkResult.COMPLETE
        val result = scan(full = false, target = initial)
        val current = alert(id)
        if (current?.pending != true) return@withLock AlertWorkResult.COMPLETE
        val status = when (result) {
            InboxScanResult.CHECKED -> "WAITING_FOR_INBOX"
            InboxScanResult.RETRY -> "RETRYING"
            InboxScanResult.BLOCKED -> "BLOCKED_PERMISSION"
        }
        dao.updateSmsAlert(current.copy(status = status, updatedAt = clock.now()))
        if (result == InboxScanResult.BLOCKED) AlertWorkResult.BLOCKED else AlertWorkResult.RETRY
    }

    private suspend fun scan(
        full: Boolean, recoverRecent: Boolean = false, target: PendingSmsAlert? = null
    ): InboxScanResult {
        var state = dao.sync() ?: SyncState()
        if (!inbox.canRead()) {
            dao.saveSync(state.copy(status = "SMS read permission unavailable"))
            return InboxScanResult.BLOCKED
        }
        if (full) state = state.copy(cursor = 0, scanned = 0, imported = 0, reviewed = 0, duplicates = 0)
        val checkpoint = state.cursor
        state = state.copy(status = "Scanning inbox")
        dao.saveSync(state)
        return try {
            var importedPayment = false
            val pending = dao.pendingSmsAlerts().groupBy(PendingSmsAlert::contentKey)
            val matched = mutableSetOf<String>()
            suspend fun process(sms: BankSms, historical: Boolean) {
                val candidates = if (pending.isEmpty() || !ingestor.supports(sms.sender)) emptyList()
                    else pending[contentKey(sms.sender, sms.body)].orEmpty()
                val alert = candidates.forMessage(sms, matched)
                if (historical && !recoverRecent && alert == null) return
                val outcome = if (alert == null) {
                    ingestor.ingest(sms)
                } else {
                    db.withTransaction {
                        ingestor.ingest(sms).also {
                            dao.updateSmsAlert(alert.copy(status = it.name, updatedAt = clock.now(),
                                providerId = sms.providerId))
                        }
                    }.also { matched += alert.id }
                }
                importedPayment = importedPayment || outcome == IngestOutcome.IMPORTED
                if (historical && outcome != IngestOutcome.IMPORTED && outcome != IngestOutcome.REVIEW) return
                state = state.copy(
                    cursor = maxOf(state.cursor, requireNotNull(sms.providerId)), scanned = state.scanned + 1,
                    imported = state.imported + if (outcome == IngestOutcome.IMPORTED) 1 else 0,
                    reviewed = state.reviewed + if (outcome == IngestOutcome.REVIEW) 1 else 0,
                    duplicates = state.duplicates + if (outcome == IngestOutcome.DUPLICATE) 1 else 0
                )
                if (state.scanned % 25 == 0L) dao.saveSync(state)
            }
            inbox.scan(checkpoint) { process(it, historical = false) }
            if (checkpoint > 0 && (recoverRecent || (target != null && target.id !in matched))) {
                val windowStart = clock.now() - recentWindowMillis
                val since = if (recoverRecent || target == null) windowStart
                    else maxOf(windowStart, target.receivedAt - receiptToleranceMillis)
                inbox.scanRecent(since) { sms ->
                    if (requireNotNull(sms.providerId) <= checkpoint) process(sms, historical = true)
                }
            }
            ingestor.upgradeOpenReviews(retryPendingNeft = full || importedPayment)
            val checkedAt = clock.now()
            dao.saveSync(state.copy(status = "Up to date", lastSuccess = checkedAt))
            if (full || recoverRecent) dao.deleteFinishedSmsAlerts(checkedAt - diagnosticsRetentionMillis)
            if (full) dao.markUnavailableSmsAlerts(checkedAt - diagnosticsRetentionMillis, checkedAt)
            InboxScanResult.CHECKED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            dao.saveSync(state.copy(status = "SMS read permission interrupted"))
            InboxScanResult.BLOCKED
        } catch (_: Exception) {
            dao.saveSync(state.copy(status = "Synchronization failed. A retry is scheduled."))
            InboxScanResult.RETRY
        }
    }

    private suspend fun List<PendingSmsAlert>.forMessage(sms: BankSms, matched: Set<String>): PendingSmsAlert? {
        val candidate = asSequence().filter { it.id !in matched && it.matchesTime(sms) }
            .minByOrNull { abs(sms.receivedAt - it.receivedAt) } ?: return null
        val claimed = sms.providerId?.let { dao.completedSmsAlertForProvider(it) }
        return candidate.takeUnless {
            claimed != null && claimed.contentKey == candidate.contentKey && claimed.matchesTime(sms)
        }
    }

    private fun PendingSmsAlert.matchesTime(sms: BankSms): Boolean =
        if (sms.sentAt != null && sentAt != null) sms.sentAt / 1_000 == sentAt / 1_000
        else abs(sms.receivedAt - receivedAt) <= receiptToleranceMillis
}

class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as AftermathApp
        try {
            inputData.getString(ALERT_ID)?.let { id ->
                val outcome = app.reconcileAlert(id)
                // The lightweight catch-up still watches pending alerts after these immediate retries.
                return if (outcome == AlertWorkResult.RETRY && runAttemptCount < 7) Result.retry()
                    else Result.success()
            }
            waitForSmsProvider(inputData.getLong(SMS_PROVIDER_READY_AT, 0))
            val recoverRecent = inputData.getBoolean(RECOVER_RECENT, false)
            if (!app.sync.run(inputData.getBoolean("full", false), recoverRecent)) return Result.retry()
            if (!recoverRecent) {
                app.ledger.initializePeriods()
                app.refreshWidgets()
                app.evaluateSyncNotifications(inputData.getBoolean("live", false))
            }
            return Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("AftermathSms", "Could not complete background inbox work", error)
            return Result.retry()
        }
    }
}

internal suspend fun AftermathApp.reconcileReceivedSms(
    sender: String, body: String, sentAt: Long?, receivedAt: Long, startedAt: Long
) {
    val remaining = (SMS_RECEIVER_BUDGET_MILLIS - (SystemClock.elapsedRealtime() - startedAt)).coerceAtLeast(0L)
    withTimeoutOrNull(remaining) {
        val id = sync.recordAlert(sender, body, sentAt, receivedAt)
        if (sync.alert(id)?.pending == true) {
            SyncSchedule.scheduleSmsFallback(this@reconcileReceivedSms, id)
        }
        reconcileAlert(id)
    }
}

private suspend fun waitForSmsProvider(readyAt: Long) {
    if (readyAt > 0) delay((readyAt - System.currentTimeMillis()).coerceIn(0L, SMS_PROVIDER_SETTLE_MILLIS))
}

private suspend fun AftermathApp.reconcileAlert(id: String): AlertWorkResult {
    val result = sync.reconcileAlert(id)
    if (result == AlertWorkResult.COMPLETE) {
        val alert = sync.alert(id)
        if (alert != null && alert.status in widgetAlertStatuses) {
            refreshWidgets(alertId = id)
            evaluateSyncNotifications(live = true)
        }
    }
    return result
}

private suspend fun AftermathApp.evaluateSyncNotifications(live: Boolean) {
    try {
        notifications.evaluate(live)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w("AftermathSms", "Could not evaluate notifications after inbox sync", error)
    }
}

object SyncSchedule {
    fun request(context: Context, full: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInputData(workDataOf("full" to full)).build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "sms-reconciliation", ExistingWorkPolicy.APPEND_OR_REPLACE, request
        )
    }

    internal suspend fun scheduleSmsFallback(context: Context, alertId: String) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInitialDelay(10, TimeUnit.SECONDS).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .setInputData(workDataOf(ALERT_ID to alertId))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "sms-alert-$alertId", ExistingWorkPolicy.KEEP, request
        ).await()
    }

    fun periodic(context: Context) {
        val trigger = PeriodicWorkRequestBuilder<ReconciliationTrigger>(12, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "schedule-sms-reconciliation", ExistingPeriodicWorkPolicy.KEEP, trigger
        )
        val catchUp = PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES)
            .setInitialDelay(30, TimeUnit.MINUTES)
            .setInputData(workDataOf(RECOVER_RECENT to true)).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "sms-recent-catch-up", ExistingPeriodicWorkPolicy.KEEP, catchUp
        )
    }
}

class ReconciliationTrigger(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        SyncSchedule.request(applicationContext, full = true)
        return Result.success()
    }
}
