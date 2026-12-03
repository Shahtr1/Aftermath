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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.aftermath.data.backup.AutomaticBackupStatus
import com.example.aftermath.data.backup.BackupCadence
import com.example.aftermath.feature.FinanceViewModel
import com.example.aftermath.ui.theme.Signal

@Composable
fun BackupSettings(vm: FinanceViewModel) {
    var operation by remember { mutableStateOf<Pair<Uri, Boolean>?>(null) }
    var csvWarning by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        if (it != null) operation = it to false
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) operation = it to true
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) {
        if (it != null) vm.action { vm.backup.csv(it) }
    }
    TextButton(onClick = { export.launch("aftermath.afbackup") }) { Text("Create encrypted backup") }
    TextButton(onClick = { import.launch(arrayOf("application/octet-stream", "*/*")) }) { Text("Restore encrypted backup") }
    AutomaticBackupSettings(vm)
    TextButton(onClick = { csvWarning = true }) { Text("Export transactions as CSV") }
    if (csvWarning) Confirm("Export sensitive data?", "CSV exports contain unencrypted financial records.",
        "Choose export location", { csvWarning = false }) { csv.launch("aftermath-transactions.csv") }
    operation?.let { (uri, restoring) ->
        val cancel = { operation = null; password = "" }
        AlertDialog(onDismissRequest = cancel,
            title = { Text(if (restoring) "Replace Aftermath data?" else "Encrypt backup") },
            text = {
                BackupPasswordContent(
                    instructions = if (restoring) "Restoring replaces the ledger and app preferences. Enter the backup password to confirm."
                        else "Use at least 12 characters. Keep this password to recover the backup.",
                    password = password,
                    onPasswordChange = { password = it }
                )
            },
            dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } },
            confirmButton = {
                Button(enabled = password.length >= 12, onClick = {
                    val secret = password.toCharArray()
                    cancel()
                    vm.action(after = { if (restoring) vm.sync(true) }) {
                        if (restoring) vm.backup.restore(uri, secret) else vm.backup.export(uri, secret)
                    }
                }) { Text(if (restoring) "Replace data" else "Create backup") }
            })
    }
}

@Composable
private fun AutomaticBackupSettings(vm: FinanceViewModel) {
    val state by vm.automaticBackups.status.collectAsStateWithLifecycle(AutomaticBackupStatus())
    val busy by vm.busy.collectAsStateWithLifecycle()
    var selecting by rememberSaveable { mutableStateOf<BackupCadence?>(null) }
    var setup by remember { mutableStateOf<Pair<Uri, BackupCadence>?>(null) }
    var password by remember { mutableStateOf("") }
    var choices by remember { mutableStateOf(false) }
    val localFolder = remember {
        object : ActivityResultContracts.OpenDocumentTree() {
            override fun createIntent(context: Context, input: Uri?): Intent =
                super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }
    }
    val chooseFolder = rememberLauncherForActivityResult(localFolder) { folder ->
        if (folder != null) selecting?.let { setup = folder to it }
        selecting = null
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
        }) { Text("Set backup folder and password") }
    }
    setup?.let { (folder, cadence) ->
        val cancel = { setup = null; password = "" }
        AlertDialog(
            onDismissRequest = cancel,
            title = { Text("Enable ${cadence.label.lowercase()} backups") },
            text = {
                BackupPasswordContent(
                    instructions = "Choose a password of at least 12 characters. Keep it to restore your backups. Android may run backups after the due date.",
                    password = password,
                    onPasswordChange = { password = it }
                )
            },
            dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } },
            confirmButton = {
                Button(enabled = !busy && password.length >= 12, onClick = {
                    val secret = password.toCharArray()
                    cancel()
                    vm.action { vm.automaticBackups.configure(folder, cadence, secret) }
                }) { Text("Enable backups") }
            }
        )
    }
}

@Composable
internal fun BackupPasswordContent(instructions: String, password: String, onPasswordChange: (String) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(instructions)
        OutlinedTextField(
            value = password,
            onValueChange = { onPasswordChange(it.take(200)) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Backup password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation()
        )
    }
}
