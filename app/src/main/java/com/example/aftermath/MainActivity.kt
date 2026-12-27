package com.example.aftermath

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.FinanceIcon
import com.example.aftermath.ui.FinanceNavigation
import com.example.aftermath.ui.FinancialPanel
import com.example.aftermath.ui.IconTile
import com.example.aftermath.ui.theme.AftermathTheme
import com.example.aftermath.widget.WIDGET_PAGE_ACTION
import dagger.hilt.android.AndroidEntryPoint
import java.time.YearMonth

private const val PENDING_WIDGET_ROUTE = "pendingWidgetRoute"

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    private val model: FinanceViewModel by viewModels()
    private var unlocked by mutableStateOf(false)
    private var pendingWidgetRoute by mutableStateOf<String?>(null)
    private var stoppedAt = 0L
    private var lockTimeoutMillis = 30_000L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingWidgetRoute = if (savedInstanceState == null) widgetRoute(intent)
            else savedInstanceState.getString(PENDING_WIDGET_ROUTE)
        enableEdgeToEdge()
        setContent {
            AftermathTheme {
                val prefs by model.prefs.collectAsStateWithLifecycle()
                val settings by model.preferences.values.collectAsStateWithLifecycle(initialValue = null)
                val secure = prefs[booleanPreferencesKey("screenshots")] ?: false
                SideEffect {
                    lockTimeoutMillis = (prefs[androidx.datastore.preferences.core.stringPreferencesKey("lock.delay")]
                        ?.toLongOrNull() ?: 30L) * 1_000
                    if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                    model.sync()
                }
                val notification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
                Surface(Modifier.fillMaxSize()) {
                    when {
                        settings == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        settings?.get(booleanPreferencesKey("lock")) == true && !unlocked -> {
                            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
                                    verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                                FinancialPanel {
                                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally) {
                                        IconTile(FinanceIcon.Shield)
                                        Text("Aftermath is locked", style = MaterialTheme.typography.titleLarge)
                                        val error by model.error.collectAsStateWithLifecycle()
                                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                                        Button(onClick = { authenticate { unlocked = true } }) { Text("Unlock") }
                                    }
                                }
                            }
                        }
                        else -> FinanceNavigation(model, {
                            request.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS))
                        }, { if (android.os.Build.VERSION.SDK_INT >= 33) notification.launch(Manifest.permission.POST_NOTIFICATIONS) },
                            { done -> authenticate(done) }, pendingWidgetRoute, { pendingWidgetRoute = null })
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        widgetRoute(intent)?.let { pendingWidgetRoute = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(PENDING_WIDGET_ROUTE, pendingWidgetRoute)
    }

    private fun widgetRoute(intent: Intent): String? {
        val uri = intent.data ?: return null
        if (intent.action != WIDGET_PAGE_ACTION || uri.scheme != "aftermath" || uri.host != "widget") return null
        return when (uri.path) {
            "/home" -> "home"
            "/budget" -> "budget"
            "/calendar" -> {
                val month = uri.getQueryParameter("month")?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
                if (month != null && month.year in 1..9999) "calendar?month=$month" else "calendar"
            }
            else -> null
        }
    }

    override fun onStart() {
        super.onStart()
        if (stoppedAt != 0L && android.os.SystemClock.elapsedRealtime() - stoppedAt >= lockTimeoutMillis) unlocked = false
        model.sync()
    }

    override fun onStop() {
        stoppedAt = android.os.SystemClock.elapsedRealtime()
        super.onStop()
    }

    private fun authenticate(onSuccess: () -> Unit) {
        val authenticators = androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or
            androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (androidx.biometric.BiometricManager.from(this).canAuthenticate(authenticators) !=
            androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS) {
            model.error.value = "Set up a device screen lock or supported biometrics first."
            return
        }
        val callback = object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: androidx.biometric.BiometricPrompt.AuthenticationResult) {
                unlocked = true
                onSuccess()
            }
        }
        androidx.biometric.BiometricPrompt(this, mainExecutor, callback).authenticate(
            androidx.biometric.BiometricPrompt.PromptInfo.Builder().setTitle("Unlock Aftermath")
                .setAllowedAuthenticators(authenticators).build()
        )
    }
}
