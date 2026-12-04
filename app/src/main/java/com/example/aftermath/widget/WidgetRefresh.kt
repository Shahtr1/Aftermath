package com.example.aftermath.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import com.example.aftermath.AftermathApp
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

private val Context.widgetRefreshState by preferencesDataStore("widget_refresh_state")
private val refreshPendingKey = booleanPreferencesKey("pending")
private val refreshRequestedAtKey = longPreferencesKey("requested_at")
private val lastAlertIdKey = stringPreferencesKey("last_alert_id")
private const val widgetRefreshWorkName = "refresh-home-screen-widgets"

internal class WidgetRefresh(
    private val state: DataStore<Preferences>,
    private val scheduleRecovery: suspend () -> Unit,
    private val dispatch: suspend () -> Boolean,
    private val reportError: (String, Exception) -> Unit
) {
    private val mutex = Mutex()

    fun observeRequestedAt() = state.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map { it[refreshRequestedAtKey] }
        .distinctUntilChanged()

    suspend fun request(alertId: String? = null): Unit = mutex.withLock {
        var recoveryScheduled = false
        try {
            if (alertId != null && state.data.first()[lastAlertIdKey] == alertId) return@withLock
            state.edit { it[refreshPendingKey] = true }
            scheduleRecovery()
            recoveryScheduled = true
            if (alertId != null) state.edit { it[lastAlertIdKey] = alertId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            reportError("Could not schedule widget refresh recovery", error)
        }

        val dispatched = try {
            withTimeoutOrNull(3_000L) { dispatchAndComplete(alertId) } != null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            reportError("Could not request widget refresh", error)
            false
        }
        if (!dispatched && !recoveryScheduled) throw IOException("Could not dispatch or schedule a widget update")
    }

    suspend fun recover(): Boolean = mutex.withLock {
        try {
            if (state.data.first()[refreshPendingKey] == true) dispatchAndComplete()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            reportError("Could not retry widget refresh", error)
            false
        }
    }

    private suspend fun dispatchAndComplete(alertId: String? = null) {
        val requested = dispatch()
        state.edit {
            it.remove(refreshPendingKey)
            if (requested) {
                it[refreshRequestedAtKey] = System.currentTimeMillis()
                if (alertId != null) it[lastAlertIdKey] = alertId
            }
        }
    }
}

internal fun widgetRefreshFor(app: AftermathApp) = WidgetRefresh(
    state = app.widgetRefreshState,
    scheduleRecovery = {
        val recovery = OneTimeWorkRequestBuilder<WidgetRefreshWorker>()
            .setInitialDelay(5, TimeUnit.SECONDS)
            .build()
        // A newer request refreshes the same widgets from the latest ledger state.
        WorkManager.getInstance(app)
            .enqueueUniqueWork(widgetRefreshWorkName, ExistingWorkPolicy.REPLACE, recovery)
            .await()
    },
    dispatch = {
        val hasWidgets = hasAftermathWidgets(app)
        if (hasWidgets) app.dispatchWidgetRefresh()
        hasWidgets
    },
    reportError = { message, error -> Log.w("AftermathWidgets", message, error) }
)

internal fun hasAftermathWidgets(context: Context): Boolean {
    val manager = AppWidgetManager.getInstance(context)
    return manager.getAppWidgetIds(ComponentName(context, FinanceWidgetReceiver::class.java)).isNotEmpty() ||
        manager.getAppWidgetIds(ComponentName(context, SpendingHeatWidgetReceiver::class.java)).isNotEmpty()
}

class WidgetRefreshWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result =
        if ((applicationContext as AftermathApp).widgetRefresh.recover()) Result.success() else Result.retry()
}
