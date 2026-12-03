package com.example.aftermath.data.sms

import android.content.Context
import androidx.work.*
import com.example.aftermath.AftermathApp
import com.example.aftermath.core.database.LedgerDatabase
import com.example.aftermath.core.database.SyncState
import com.example.aftermath.data.Ledger
import com.example.aftermath.domain.FinancialClock
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock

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
        if (!app.sync.run(inputData.getBoolean("full", false))) return Result.retry()
        app.ledger.initializePeriods()
        app.refreshSurfaces(inputData.getBoolean("live", false))
        return Result.success()
    }
}

object SyncSchedule {
    fun request(context: Context, full: Boolean = false, delaySeconds: Long = 0) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setInputData(workDataOf("full" to full, "live" to (delaySeconds > 0))).build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "sms-reconciliation", ExistingWorkPolicy.APPEND_OR_REPLACE, request
        )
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
