package com.example.aftermath

import android.Manifest
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.aftermath.data.sms.reconcileReceivedSms
import com.example.aftermath.widget.FinanceWidgetReceiver
import com.example.aftermath.widget.SpendingHeatWidgetReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackgroundSmsWidgetTest {
    @Test fun smsSyncPublishesBothWidgetsWithoutLaunchingAnActivity(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<AftermathApp>()
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.grantRuntimePermission(app.packageName, Manifest.permission.READ_SMS)
        val manager = AppWidgetManager.getInstance(app)
        val host = object : AppWidgetHost(app, 24681) {
            override fun onCreateView(
                context: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo
            ): AppWidgetHostView = RecordingWidgetView(context)
        }
        val ids = mutableListOf<Int>()
        try {
            automation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
            try {
                for (provider in listOf(FinanceWidgetReceiver::class.java, SpendingHeatWidgetReceiver::class.java)) {
                    val id = host.allocateAppWidgetId()
                    ids += id
                    assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(app, provider)))
                }
            } finally {
                automation.dropShellPermissionIdentity()
            }
            val views = withContext(Dispatchers.Main) {
                ids.map { id ->
                    host.createView(app, id, requireNotNull(manager.getAppWidgetInfo(id))) as RecordingWidgetView
                }.also { host.startListening() }
            }
            withTimeout(15_000) {
                while (withContext(Dispatchers.Main) { views.any { it.updates == 0 } }) delay(50)
            }

            // Use the same reconciliation path as SmsReceiver. Android reserves the SMS broadcast
            // for telephony, so the test uses the existing inbox without inserting a message.
            val previousUpdates = withContext(Dispatchers.Main) { views.map { it.updates } }
            val previousSync = app.ledger.dao.sync()?.lastSuccess
            assertTrue(app.reconcileReceivedSms())
            assertTrue((app.ledger.dao.sync()?.lastSuccess ?: 0L) > (previousSync ?: 0L))
            withTimeout(15_000) {
                while (withContext(Dispatchers.Main) {
                    views.indices.any { views[it].updates <= previousUpdates[it] }
                }) delay(50)
            }
        } finally {
            withContext(Dispatchers.Main) {
                host.stopListening()
                ids.forEach(host::deleteAppWidgetId)
            }
        }
    }

    private class RecordingWidgetView(context: Context) : AppWidgetHostView(context) {
        var updates = 0
            private set

        override fun updateAppWidget(remoteViews: RemoteViews?) {
            super.updateAppWidget(remoteViews)
            if (remoteViews != null) updates++
        }
    }
}
