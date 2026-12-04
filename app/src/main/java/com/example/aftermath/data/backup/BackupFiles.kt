package com.example.aftermath.data.backup

import android.content.Context
import android.database.Cursor
import android.net.Uri
import androidx.room.withTransaction
import com.example.aftermath.core.Preferences
import com.example.aftermath.core.database.LedgerDatabase
import com.example.aftermath.data.sms.SyncBarrier
import kotlinx.coroutines.sync.withLock
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class BackupFiles @Inject constructor(
    @ApplicationContext private val context: Context, private val db: LedgerDatabase,
    private val preferences: Preferences, private val barrier: SyncBarrier
) {
    private val tables = listOf("accounts", "sms", "entries", "entry_revisions", "review", "tombstones",
        "periods", "budget_revisions", "configuration", "planned_bills", "planned_bill_payments")
    private val maxBytes = 64 * 1024 * 1024

    suspend fun export(uri: Uri, password: CharArray) = withContext(Dispatchers.IO) {
        try {
            val settings = JSONObject()
            preferences.values.first().asMap().forEach { (key, value) ->
                if (!key.name.startsWith("notice.") && (value is String || value is Boolean)) settings.put(key.name, value)
            }
            val payload = db.withTransaction {
                JSONObject().put("version", 2).put("preferences", settings).also { document ->
                    val sql = db.openHelper.writableDatabase
                    tables.forEach { table ->
                        val data = JSONArray()
                        sql.query("SELECT * FROM $table ORDER BY rowid").use { cursor ->
                            while (cursor.moveToNext()) {
                                val row = JSONObject()
                                cursor.columnNames.forEachIndexed { index, name ->
                                    row.put(name, when (cursor.getType(index)) {
                                        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                                        Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
                                        Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
                                        else -> error("Unsupported database field")
                                    })
                                }
                                data.put(row)
                            }
                        }
                        document.put(table, data)
                    }
                }
            }.toString().encodeToByteArray()
            try {
                require(payload.size < maxBytes - 128)
                val encrypted = BackupCipher.encrypt(payload, password)
                requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(encrypted) }
            } finally { payload.fill(0) }
        } finally { password.fill('\u0000') }
    }

    suspend fun restore(uri: Uri, password: CharArray) = barrier.mutex.withLock { restoreLocked(uri, password) }

    private suspend fun restoreLocked(uri: Uri, password: CharArray) = withContext(Dispatchers.IO) {
        val document = try {
            val input = requireNotNull(context.contentResolver.openInputStream(uri))
            val data = input.use {
                val buffer = ByteArray(16_384)
                val output = ByteArrayOutputStream()
                while (true) {
                    val count = it.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= maxBytes)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val decoded = BackupCipher.decrypt(data, password)
            try { JSONObject(decoded.decodeToString(throwOnInvalidSequence = true)) } finally { decoded.fill(0) }
        } finally { password.fill('\u0000') }
        val version = document.getInt("version")
        require(version in 1..2)
        val settings = document.getJSONObject("preferences")
        val parsedSettings = settings.keys().asSequence().associateWith { settings.get(it) }
        require(parsedSettings.values.all { it is Boolean || it is String })
        require(parsedSettings.keys.all { it.length in 1..150 && !it.startsWith("notice.") })
        db.withTransaction {
            val sql = db.openHelper.writableDatabase
            val columns = tables.associateWith { table ->
                sql.query("SELECT * FROM $table LIMIT 0").use { it.columnNames.toList() }
            }
            tables.asReversed().forEach { sql.execSQL("DELETE FROM $it") }
            sql.execSQL("DELETE FROM sync_state")
            // The restored ledger can reclassify completed alerts while pending receipts stay queued.
            db.ledger().deleteFinishedSmsAlerts(Long.MAX_VALUE)
            tables.forEach { table ->
                val names = columns.getValue(table)
                val insert = "INSERT INTO $table (${names.joinToString(",")}) VALUES (${names.joinToString(",") { "?" }})"
                    val records = if (version == 1 && table in setOf("planned_bills", "planned_bill_payments")) JSONArray()
                        else document.getJSONArray(table)
                for (index in 0 until records.length()) {
                    val row = records.getJSONObject(index)
                    require(row.keys().asSequence().toSet() == names.toSet())
                    validate(table, row)
                    val arguments = names.map { key ->
                        when (val value = row.get(key)) {
                            JSONObject.NULL -> null
                            is Int, is Long, is String -> value
                            else -> error("Invalid backup value")
                        }
                    }.toTypedArray<Any?>()
                    sql.execSQL(insert, arguments)
                }
            }
            sql.query("PRAGMA foreign_key_check").use { check(!it.moveToFirst()) }
        }
        preferences.restore(parsedSettings)
    }

    suspend fun csv(uri: Uri) = withContext(Dispatchers.IO) {
        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { output ->
            output.write("date,account,direction,amount_inr,status,source,description,category,reference\r\n")
            db.withTransaction {
                db.openHelper.writableDatabase.query(
                    "SELECT e.day,a.name,e.direction,e.amount,e.deletedAt,e.included,e.smsId,e.description,e.category,e.reference " +
                        "FROM entries e JOIN accounts a ON a.id=e.accountId ORDER BY e.day DESC,e.id DESC"
                ).use {
                    while (it.moveToNext()) {
                        val fields = listOf(
                            LocalDate.ofEpochDay(it.getLong(0)).toString(), it.getString(1), it.getString(2),
                            java.math.BigDecimal.valueOf(it.getLong(3), 2).toPlainString(),
                            if (!it.isNull(4)) "Deleted" else if (it.getInt(5) == 1) "Included" else "Excluded",
                            if (it.isNull(6)) "Manual" else "SMS",
                            it.getString(7), it.getString(8).orEmpty(), it.getString(9).orEmpty()
                        )
                        output.write(fields.joinToString(",") { field -> CsvValue.escape(field) } + "\r\n")
                    }
                }
            }
        }
    }

    private fun validate(table: String, row: JSONObject) {
        when (table) {
            "entries" -> {
                require(row.get("amount") is Number && row.getLong("amount") > 0)
                require(row.getString("direction") in setOf("DEBIT", "CREDIT"))
                require(row.getInt("included") in 0..1 && row.getInt("edited") in 0..1)
                LocalDate.ofEpochDay(row.getLong("day"))
            }
            "periods", "budget_revisions" -> {
                require(row.get("amount") is Number && row.getLong("amount") >= 0)
                YearMonth.parse(row.getString("month"))
            }
            "planned_bills" -> {
                require(row.get("name") is String && row.getString("name").trim().length in 1..80)
                require(row.get("amount") is Number && row.getLong("amount") > 0)
                require(row.isNull("matchDescription") || (row.get("matchDescription") is String &&
                    row.getString("matchDescription").trim().length in 3..200))
            }
            "configuration" -> {
                require(row.getInt("id") == 1 && (row.isNull("recurring") || row.getLong("recurring") >= 0))
                if (!row.isNull("initializedThrough")) YearMonth.parse(row.getString("initializedThrough"))
            }
            "sms", "tombstones" -> require(row.getString("fingerprint").matches(Regex("[a-f0-9]{64}")))
            "review" -> require(row.getString("status") in setOf("OPEN", "RESOLVED", "IGNORED"))
        }
    }
}
