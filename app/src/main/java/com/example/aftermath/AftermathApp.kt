package com.example.aftermath

import android.app.Application
import com.example.aftermath.data.Ledger
import com.example.aftermath.data.sms.IciciParser
import com.example.aftermath.data.sms.SmsSync
import com.example.aftermath.data.sms.SyncSchedule
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import com.example.aftermath.core.Preferences
import com.example.aftermath.data.Notifications
import com.example.aftermath.widget.FinanceWidget
import androidx.glance.appwidget.updateAll

@HiltAndroidApp
class AftermathApp : Application() {
    @Inject lateinit var sync: SmsSync
    @Inject lateinit var icici: IciciParser
    @Inject lateinit var ledger: Ledger
    @Inject lateinit var preferences: Preferences
    @Inject lateinit var notifications: Notifications

    override fun onCreate() {
        super.onCreate()
        SyncSchedule.periodic(this)
        Notifications.schedule(this)
    }

    suspend fun refreshSurfaces(live: Boolean = false) {
        FinanceWidget().updateAll(this)
        notifications.evaluate(live)
    }
}
