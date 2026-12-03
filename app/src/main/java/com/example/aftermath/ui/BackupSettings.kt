package com.example.aftermath.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aftermath.data.backup.AutomaticBackupStatus
import com.example.aftermath.data.backup.BackupCadence
import com.example.aftermath.data.backup.BackupPasswordUnavailable
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.theme.Signal
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.CancellationException

private enum class PasswordSetup { CREATE_BACKUP, CHANGE_PASSWORD }

@Composable
fun BackupSettings(vm: FinanceViewModel) {
    val state by vm.automaticBackups.status.collectAsStateWithLifecycle(initialValue = null)
    val busy by vm.busy.collectAsStateWithLifecycle()
    var setup by remember { mutableStateOf<PasswordSetup?>(null) }
    var restoreFile by remember { mutableStateOf<Uri?>(null) }
    var csvWarning by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) vm.action { vm.automaticBackups.exportWithSavedPassword(uri) }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) restoreFile = uri
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) {
        if (it != null) vm.action { vm.backup.csv(it) }
    }

    Button(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), enabled = state != null && !busy, onClick = {
        if (state?.hasPassword == true) export.launch("aftermath.afbackup")
        else setup = PasswordSetup.CREATE_BACKUP
    }) { Text("Create encrypted backup") }
    OutlinedButton(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), enabled = state != null && !busy,
        onClick = { import.launch(arrayOf("application/octet-stream", "*/*")) }) {
        Text("Restore encrypted backup")
    }
    state?.let { status ->
        TextButton(enabled = !busy, onClick = { setup = PasswordSetup.CHANGE_PASSWORD }) {
            Text(if (status.hasPassword) "Change backup password" else "Set backup password")
        }
        HorizontalDivider(Modifier.padding(vertical = 9.dp), color = MaterialTheme.colorScheme.outlineVariant)
        AutomaticBackupSettings(vm, status, busy)
    }
    TextButton(enabled = !busy, onClick = { csvWarning = true }) { Text("Export transactions as CSV") }
    if (csvWarning) Confirm("Export sensitive data?", "CSV exports contain unencrypted financial records.",
        "Choose export location", { csvWarning = false }) { csv.launch("aftermath-transactions.csv") }

    setup?.let { intent ->
        val changing = state?.hasPassword == true
        SetBackupPasswordDialog(changing, busy, close = { setup = null }) { password ->
            vm.action(after = {
                setup = null
                if (intent == PasswordSetup.CREATE_BACKUP) export.launch("aftermath.afbackup")
            }) { vm.automaticBackups.setPassword(password.toCharArray()) }
        }
    }
    restoreFile?.let { uri ->
        RestoreBackupDialog(vm, uri, state?.hasPassword == true, busy) { restoreFile = null }
    }
}

@Composable
private fun SetBackupPasswordDialog(changing: Boolean, busy: Boolean, close: () -> Unit, save: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(if (changing) "Change backup password" else "Set backup password") },
        text = {
            BackupPasswordContent(
                instructions = if (changing) "Use at least 12 characters. Keep your previous password for backups you’ve already made."
                    else "Use at least 12 characters. Aftermath saves it on this phone for future backups. Keep a copy for restoring on another phone.",
                password = password,
                onPasswordChange = { password = it },
                enabled = !busy
            )
        },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("Cancel") } },
        confirmButton = { Button(enabled = !busy && password.length >= 12, onClick = { save(password) }) { Text("Save password") } }
    )
}

@Composable
private fun RestoreBackupDialog(vm: FinanceViewModel, file: Uri, hasPassword: Boolean, busy: Boolean, close: () -> Unit) {
    var useDifferentPassword by remember(file) { mutableStateOf(false) }
    var password by remember(file) { mutableStateOf("") }
    var problem by remember(file) { mutableStateOf<String?>(null) }
    val useSaved = hasPassword && !useDifferentPassword

    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("Replace Aftermath data?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Restoring replaces the ledger and app preferences.")
                if (useSaved) {
                    Text("This will use the backup password saved on your phone.")
                    TextButton(enabled = !busy, onClick = { useDifferentPassword = true }) { Text("Use a different password") }
                } else {
                    BackupPasswordField(password, enabled = !busy) { password = it }
                }
                problem?.let { Text(it, color = Signal) }
            }
        },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("Cancel") } },
        confirmButton = {
            Button(enabled = !busy && (useSaved || password.length >= 12), onClick = {
                val entered = password
                problem = null
                vm.action {
                    try {
                        if (useSaved) vm.automaticBackups.restoreWithSavedPassword(file)
                        else vm.backup.restore(file, entered.toCharArray())
                    } catch (_: AEADBadTagException) {
                        useDifferentPassword = true
                        password = ""
                        problem = "Enter the password you used to create this backup."
                        return@action
                    } catch (_: BackupPasswordUnavailable) {
                        useDifferentPassword = true
                        problem = "Enter the password you used to create this backup."
                        return@action
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        problem = "Couldn’t restore this backup. Check the file and try again."
                        return@action
                    }
                    close()
                    vm.sync(true)
                }
            }) { Text("Replace data") }
        }
    )
}

@Composable
private fun AutomaticBackupSettings(vm: FinanceViewModel, state: AutomaticBackupStatus, busy: Boolean) {
    var selecting by rememberSaveable { mutableStateOf<BackupCadence?>(null) }
    var setup by remember { mutableStateOf<Pair<Uri, BackupCadence>?>(null) }
    var choices by remember { mutableStateOf(false) }
    val localFolder = remember {
        object : ActivityResultContracts.OpenDocumentTree() {
            override fun createIntent(context: Context, input: Uri?): Intent =
                super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }
    }
    val chooseFolder = rememberLauncherForActivityResult(localFolder) { folder ->
        val cadence = selecting
        selecting = null
        if (folder != null && cadence != null) {
            if (state.hasPassword) vm.action { vm.automaticBackups.configure(folder, cadence) }
            else setup = folder to cadence
        }
    }
    Box {
        OutlinedButton(onClick = { choices = true }, enabled = !busy) {
            Text("Automatic backups · ${state.cadence?.label ?: "None"}")
        }
        DropdownMenu(expanded = choices, onDismissRequest = { choices = false }) {
            DropdownMenuItem(text = { Text("None") }, onClick = {
                choices = false
                vm.action { vm.automaticBackups.setCadence(null) }
            })
            BackupCadence.entries.forEach { cadence ->
                DropdownMenuItem(text = { Text(cadence.label) }, onClick = {
                    choices = false
                    if (state.cadence == null) {
                        selecting = cadence
                        chooseFolder.launch(null)
                    } else vm.action { vm.automaticBackups.setCadence(cadence) }
                })
            }
        }
    }
    state.lastBackup?.let { Metric("Last automatic backup", it.format(dateFormat)) }
    state.due?.let { Metric("Next backup due", it.format(dateFormat)) }
    state.problem?.let { Text(it, color = Signal) }
    state.cadence?.let { cadence ->
        TextButton(enabled = !busy, onClick = {
            selecting = cadence
            chooseFolder.launch(null)
        }) { Text("Change backup folder") }
    }
    setup?.let { (folder, cadence) ->
        SetBackupPasswordDialog(changing = false, busy = busy, close = { setup = null }) { password ->
            vm.action(after = { setup = null }) { vm.automaticBackups.configure(folder, cadence, password.toCharArray()) }
        }
    }
}

@Composable
internal fun BackupPasswordContent(instructions: String, password: String, onPasswordChange: (String) -> Unit,
                                   enabled: Boolean = true) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(instructions)
        BackupPasswordField(password, enabled, onPasswordChange)
    }
}

@Composable
private fun BackupPasswordField(password: String, enabled: Boolean, onPasswordChange: (String) -> Unit) {
    OutlinedTextField(
        value = password,
        onValueChange = { onPasswordChange(it.take(200)) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Backup password") },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation()
    )
}
