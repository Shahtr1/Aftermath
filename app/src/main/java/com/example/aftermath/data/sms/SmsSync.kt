package com.example.aftermath.data.sms

import android.content.Context
import androidx.work.*
import com.example.aftermath.AftermathApp
import com.example.aftermath.core.database.LedgerDatabase
import com.example.aftermath.core.database.SyncState
import com.example.aftermath.data.Ledger
import com.example.aftermath.domain.FinancialClock
import java.util.concurrent.TimeUnit
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

private const val SMS_PROVIDER_SETTLE_MILLIS = 4_000L
private const val SMS_PROVIDER_READY_AT = "smsProviderReadyAt"

@Singleton
class SmsSync @Inject constructor(
    private val db: LedgerDatabase, private val inbox: Inbox, private val ingestor: SmsIngestor,
    private val clock: FinancialClock, private val barrier: SyncBarrier
) {
    suspend fun run(full: Boolean): Boolean = barrier.mutex.withLock { scan(full) }

    private suspend fun scan(full: Boolean): Boolean {
        val dao = db.ledger()
        var state = dao.sync() ?: SyncState()
        if (!inbox.canRead()) {
            dao.saveSync(state.copy(status = "SMS read permission unavailable"))
            return true
        }
        if (full) state = state.copy(cursor = 0, scanned = 0, imported = 0, reviewed = 0, duplicates = 0)
        state = state.copy(status = "Scanning inbox")
        dao.saveSync(state)
        return try {
            var importedPayment = false
            inbox.scan(state.cursor) { sms ->
                val outcome = ingestor.ingest(sms)
                importedPayment = importedPayment || outcome == IngestOutcome.IMPORTED
                state = state.copy(
                    cursor = requireNotNull(sms.providerId), scanned = state.scanned + 1,
                    imported = state.imported + if (outcome == IngestOutcome.IMPORTED) 1 else 0,
                    reviewed = state.reviewed + if (outcome == IngestOutcome.REVIEW) 1 else 0,
                    duplicates = state.duplicates + if (outcome == IngestOutcome.DUPLICATE) 1 else 0
                )
                if (state.scanned % 25 == 0L) dao.saveSync(state)
            }
            ingestor.upgradeOpenReviews(retryPendingNeft = full || importedPayment)
            dao.saveSync(state.copy(status = "Up to date", lastSuccess = clock.now()))
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            dao.saveSync(state.copy(status = "SMS read permission interrupted"))
            true
        } catch (_: Exception) {
            dao.saveSync(state.copy(status = "Synchronization failed. A retry is scheduled."))
            false
        }
    }
}

class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as AftermathApp
        waitForSmsProvider(inputData.getLong(SMS_PROVIDER_READY_AT, 0))
        return if (app.reconcileInbox(inputData.getBoolean("full", false), inputData.getBoolean("live", false))) {
            Result.success()
        } else {
            Result.retry()
        }
    }
}

internal suspend fun AftermathApp.reconcileReceivedSms(): Boolean {
    val workManager = WorkManager.getInstance(this)
    val fallback = SyncSchedule.scheduleSmsFallback(this)
    val completed = withTimeoutOrNull(8_000L) {
        // Let the SMS provider finish assembling and saving the message before reading the inbox.
        delay(SMS_PROVIDER_SETTLE_MILLIS)
        reconcileInbox(full = false, live = true)
    } == true
    if (completed) workManager.cancelWorkById(fallback)
    return completed
}

private suspend fun waitForSmsProvider(readyAt: Long) {
    if (readyAt > 0) delay((readyAt - System.currentTimeMillis()).coerceIn(0L, SMS_PROVIDER_SETTLE_MILLIS))
}

private suspend fun AftermathApp.reconcileInbox(full: Boolean, live: Boolean): Boolean {
    if (!sync.run(full)) return false
    ledger.initializePeriods()
    refreshSurfaces(live)
    return true
}

object SyncSchedule {
    fun request(context: Context, full: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInputData(workDataOf("full" to full)).build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "sms-reconciliation", ExistingWorkPolicy.APPEND_OR_REPLACE, request
        )
    }

    internal fun scheduleSmsFallback(context: Context): UUID {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInitialDelay(10, TimeUnit.SECONDS)
            .setInputData(workDataOf("live" to true))
            .build()
        // Let the receiver finish first. Keep a persistent recovery path if it times out or is interrupted.
        WorkManager.getInstance(context).enqueueUniqueWork(
            "sms-live-reconciliation", ExistingWorkPolicy.APPEND_OR_REPLACE, request
        )
        return request.id
    }

    fun periodic(context: Context) {
        val trigger = PeriodicWorkRequestBuilder<ReconciliationTrigger>(12, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "schedule-sms-reconciliation", ExistingPeriodicWorkPolicy.KEEP, trigger
        )
    }
}

class ReconciliationTrigger(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        SyncSchedule.request(applicationContext, full = true)
        return Result.success()
    }
}
