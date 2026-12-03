package com.example.aftermath.feature

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.aftermath.AftermathApp
import com.example.aftermath.core.Preferences
import com.example.aftermath.data.Ledger
import com.example.aftermath.data.backup.AutomaticBackups
import com.example.aftermath.data.backup.BackupPasswordUnavailable
import com.example.aftermath.data.sms.*
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

@HiltViewModel
class FinanceViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    val ledger: Ledger,
    val preferences: Preferences,
    val inbox: Inbox,
    val diagnostics: Diagnostics,
    val ingestor: SmsIngestor,
    val backup: com.example.aftermath.data.backup.BackupFiles,
    val automaticBackups: AutomaticBackups
) : ViewModel() {
    private val refresh = MutableStateFlow(0L)
    private val started = SharingStarted.WhileSubscribed(5_000)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val dashboard = refresh.flatMapLatest { ledger.observeDashboard() }
        .stateIn(viewModelScope, started, null)
    val accounts = ledger.dao.observeAccounts().stateIn(viewModelScope, started, emptyList())
    val reviews = ledger.dao.reviews().stateIn(viewModelScope, started, emptyList())
    val sync = ledger.dao.observeSync().stateIn(viewModelScope, started, null)
    val prefs = preferences.values.stateIn(viewModelScope, started, androidx.datastore.preferences.core.emptyPreferences())
    val error = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val diagnosticPatterns = MutableStateFlow<List<DiagnosticPattern>?>(null)

    fun refresh() { refresh.update { it + 1 } }
    fun sync(full: Boolean = false) { SyncSchedule.request(context, full); refresh() }

    fun setSectionExpanded(key: String, expanded: Boolean) {
        viewModelScope.launch {
            try {
                preferences.set("section.$key", expanded)
            } catch (_: IOException) {
                error.value = "Could not save the display preference."
            }
        }
    }

    fun action(after: () -> Unit = {}, block: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                block()
                refresh()
                after()
                (context as AftermathApp).refreshSurfaces()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                this@FinanceViewModel.error.value =
                    if (error is BackupPasswordUnavailable ||
                        (error is IllegalStateException && error.message == "This transaction changed. Reopen it before editing."))
                        error.message
                    else "Couldn’t complete the action. Check the inputs and try again."
            } finally { busy.value = false }
        }
    }
}
