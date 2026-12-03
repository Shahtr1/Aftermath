package com.example.aftermath.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aftermath.data.Notice
import com.example.aftermath.feature.FinanceViewModel

@Composable
fun NotificationSettings(vm: FinanceViewModel, grant: () -> Unit) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    Toggle("Enable notifications", prefs[booleanPreferencesKey("notify.enabled")] == true) { enabled ->
        if (enabled) grant()
        vm.action { vm.preferences.set("notify.enabled", enabled) }
    }
    Toggle("Hide financial amounts", prefs[booleanPreferencesKey("notify.private")] != false) {
        vm.action { vm.preferences.set("notify.private", it) }
    }
    var time by remember { mutableStateOf<String?>(null) }
    val shown = time ?: prefs[stringPreferencesKey("notify.time")] ?: "08:00"
    val valid = Regex("""(?:[01]\d|2[0-3]):[0-5]\d""").matches(shown)
    OutlinedTextField(shown, { time = it.take(5) }, Modifier.fillMaxWidth(),
        label = { Text("Morning time · HH:mm") }, singleLine = true, isError = !valid)
    TextButton(enabled = valid && time != null, onClick = {
        vm.action(after = { time = null }) { vm.preferences.setText("notify.time", shown) }
    }) { Text("Save morning time") }
    HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Text("Notify me about", style = MaterialTheme.typography.titleMedium)
    Notice.entries.forEach { type ->
        Toggle(type.title, prefs[booleanPreferencesKey("notify.${type.name}")] == true) {
            vm.action { vm.preferences.set("notify.${type.name}", it) }
        }
    }
}
