package com.example.aftermath.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.aftermath.domain.Direction

@Entity(tableName = "accounts", indices = [Index("bank", "kind", "suffix")])
data class Account(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bank: String,
    val kind: String,
    val suffix: String,
    val name: String
)

@Entity(tableName = "sms", indices = [Index("fingerprint", unique = true), Index("providerId")])
data class SmsRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val providerId: Long?,
    val fingerprint: String,
    val sender: String,
    val body: String,
    val receivedAt: Long,
    val sentAt: Long?
)

@Entity(
    tableName = "entries",
    foreignKeys = [
        ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"]),
        ForeignKey(entity = SmsRecord::class, parentColumns = ["id"], childColumns = ["smsId"])
    ],
    indices = [Index("smsId", unique = true), Index("accountId", "day"), Index("day"),
        Index("accountId", "reference", "direction", "amount")]
)
data class Entry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val smsId: Long?,
    val amount: Long,
    val direction: Direction,
    val day: Long,
    val occurredAt: Long?,
    val receivedAt: Long?,
    val description: String,
    val method: String?,
    val reference: String?,
    val balance: Long?,
    val category: String?,
    val included: Boolean = true,
    val deletedAt: Long? = null,
    val edited: Boolean = false,
    val createdAt: Long,
    val modifiedAt: Long,
    val parserVersion: Int? = null
)

@Entity(
    tableName = "entry_revisions",
    foreignKeys = [ForeignKey(entity = Entry::class, parentColumns = ["id"],
        childColumns = ["entryId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("entryId")]
)
data class EntryRevision(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val entryId: Long,
    val changedAt: Long,
    val action: String,
    val beforeJson: String
)

@Entity(
    tableName = "review",
    foreignKeys = [ForeignKey(entity = SmsRecord::class, parentColumns = ["id"],
        childColumns = ["smsId"], onDelete = ForeignKey.CASCADE)]
)
data class Review(
    @PrimaryKey val smsId: Long,
    val reason: String,
    val parserVersion: Int,
    val status: String = "OPEN"
)

@Entity(tableName = "tombstones")
data class Tombstone(@PrimaryKey val fingerprint: String)

@Entity(
    tableName = "periods",
    foreignKeys = [ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"])],
    indices = [Index("accountId")]
)
data class BudgetPeriod(@PrimaryKey val month: String, val accountId: Long, val amount: Long)

@Entity(
    tableName = "planned_bills",
    foreignKeys = [ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"])],
    indices = [Index("accountId")]
)
data class PlannedBill(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val name: String,
    val amount: Long,
    val matchDescription: String? = null
)

@Entity(
    tableName = "planned_bill_payments",
    foreignKeys = [
        ForeignKey(entity = PlannedBill::class, parentColumns = ["id"], childColumns = ["billId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Entry::class, parentColumns = ["id"], childColumns = ["entryId"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index("billId")]
)
data class PlannedBillPayment(@PrimaryKey val entryId: Long, val billId: Long)

@Entity(tableName = "budget_revisions", indices = [Index("month")])
data class BudgetRevision(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val month: String,
    val accountId: Long,
    val previousAccountId: Long?,
    val oldAmount: Long?,
    val amount: Long,
    val at: Long,
    val action: String
)

@Entity(tableName = "configuration")
data class Configuration(
    @PrimaryKey val id: Int = 1,
    val accountId: Long? = null,
    val recurring: Long? = null,
    val initializedThrough: String? = null
)

@Entity(tableName = "sync_state")
data class SyncState(
    @PrimaryKey val id: Int = 1,
    val cursor: Long = 0,
    val scanned: Long = 0,
    val imported: Long = 0,
    val reviewed: Long = 0,
    val duplicates: Long = 0,
    val status: String = "Waiting for SMS access",
    val lastSuccess: Long? = null
)

@Entity(
    tableName = "sms_alerts",
    indices = [Index("receivedAt"), Index("providerId")]
)
data class PendingSmsAlert(
    @PrimaryKey val id: String,
    val contentKey: String,
    val sentAt: Long?,
    val receivedAt: Long,
    val status: String = "PENDING",
    val updatedAt: Long,
    val providerId: Long? = null
)
