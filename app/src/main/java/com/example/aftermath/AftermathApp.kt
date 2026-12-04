package com.example.aftermath

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import com.example.aftermath.data.Ledger
import com.example.aftermath.data.sms.IciciParser
import com.example.aftermath.data.sms.SmsSync
import com.example.aftermath.data.sms.SyncSchedule
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import com.example.aftermath.core.Preferences
import com.example.aftermath.data.Notifications
import com.example.aftermath.data.backup.AutomaticBackups
import com.example.aftermath.widget.FinanceWidget
import com.example.aftermath.widget.SpendingHeatWidget
import com.example.aftermath.widget.WidgetRefreshReceiver
import com.example.aftermath.widget.hasAftermathWidgets
import com.example.aftermath.widget.widgetRefreshFor
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltAndroidApp
class AftermathApp : Application() {
    @Inject lateinit var sync: SmsSync
    @Inject lateinit var icici: IciciParser
    @Inject lateinit var ledger: Ledger
    @Inject lateinit var preferences: Preferences
    @Inject lateinit var notifications: Notifications
    @Inject lateinit var automaticBackups: AutomaticBackups

    private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val widgetRefreshes = MutableStateFlow(0L)
    internal val widgetRefresh by lazy { widgetRefreshFor(this) }

    fun observeWidgetDate() = widgetRefreshes.map { ledger.today() }.distinctUntilChanged()

    fun observeWidgetPrivacy() = preferences.values
        .map { it[booleanPreferencesKey("widget.private")] != false }
        .distinctUntilChanged()

    fun observeWidgetRefreshRequestedAt() = widgetRefresh.observeRequestedAt()

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        SyncSchedule.periodic(this)
        Notifications.schedule(this)
        ContextCompat.registerReceiver(this, WidgetRefreshReceiver(), IntentFilter(Intent.ACTION_DATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        widgetScope.launch {
            // Coalesce commits from bulk imports before waking the launcher widgets.
            merge(ledger.observeFinancialChanges().map { Unit }, observeWidgetPrivacy().map { Unit })
                .debounce(200)
                .catch { Log.w("AftermathWidgets", "Could not observe widget data", it) }
                .collect {
                    try {
                        refreshWidgets()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.w("AftermathWidgets", "Could not refresh home screen widgets", error)
                    }
                }
        }
    }

    internal suspend fun refreshWidgets(alertId: String? = null) {
        if (hasAftermathWidgets(this)) widgetRefresh.request(alertId)
    }

    internal suspend fun dispatchWidgetRefresh() {
        widgetRefreshes.update { it + 1 }
        FinanceWidget().updateAll(this)
        SpendingHeatWidget().updateAll(this)
    }

    suspend fun refreshSurfaces(live: Boolean = false) {
        refreshWidgets()
        notifications.evaluate(live)
    }
}
