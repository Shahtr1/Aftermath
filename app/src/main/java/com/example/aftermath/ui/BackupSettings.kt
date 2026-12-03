package com.example.aftermath.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.example.aftermath.feature.FinanceViewModel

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
    TextButton(onClick = { csvWarning = true }) { Text("Export transactions as CSV") }
    if (csvWarning) Confirm("Export sensitive data?", "CSV exports contain unencrypted financial records.",
        "Choose export location", { csvWarning = false }) { csv.launch("aftermath-transactions.csv") }
    operation?.let { (uri, restoring) ->
        val cancel = { operation = null; password = "" }
        AlertDialog(onDismissRequest = cancel,
            title = { Text(if (restoring) "Replace Aftermath data?" else "Encrypt backup") },
            text = {
                if (restoring) Text("Restoring replaces the ledger and app preferences. Enter the backup password to confirm.")
                else Text("Use at least 12 characters. Keep this password to recover the backup.")
                OutlinedTextField(password, { password = it.take(200) }, label = { Text("Backup password") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation())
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
