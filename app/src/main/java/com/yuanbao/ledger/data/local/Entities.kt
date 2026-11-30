package com.yuanbao.ledger.data.local

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate

enum class TransactionType { EXPENSE, INCOME }
enum class AssetKind { ASSET, LIABILITY }

enum class AccountType(val label: String, val defaultKind: AssetKind = AssetKind.ASSET) {
    CASH("现金"), SAVINGS_CARD("储蓄卡"), CREDIT_CARD("信用卡", AssetKind.LIABILITY),
    VIRTUAL("虚拟账户"), INVESTMENT("投资账户"), DEBT("负债", AssetKind.LIABILITY),
    RECEIVABLE("债权"), CUSTOM("自定义资产");

    companion object {
        fun legacy(kind: AssetKind) = if (kind == AssetKind.LIABILITY) DEBT else CUSTOM
    }
}

@Entity(tableName = "ledgers")
data class LedgerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val note: String = "",
    val coverColor: Long = 0xFFFFC107,
    val currencyCode: String = "CNY",
    val isSelected: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "categories",
    foreignKeys = [ForeignKey(
        entity = LedgerEntity::class,
        parentColumns = ["id"], childColumns = ["ledgerId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("ledgerId")]
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ledgerId: Long? = null,
    val name: String,
    val type: TransactionType,
    val iconKey: String,
    val sortOrder: Int,
    val isCustom: Boolean = false,
    val isEnabled: Boolean = true
)

internal const val TRANSACTION_LEDGER_DATE_INDEX = "index_transactions_ledgerId_occurredAt_createdAt"

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(entity = LedgerEntity::class, parentColumns = ["id"], childColumns = ["ledgerId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [
        Index("ledgerId"), Index("categoryId"), Index("occurredAt"),
        Index(
            value = ["ledgerId", "occurredAt", "createdAt"],
            orders = [Index.Order.ASC, Index.Order.DESC, Index.Order.DESC],
            name = TRANSACTION_LEDGER_DATE_INDEX
        )
    ]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ledgerId: Long,
    val categoryId: Long,
    val type: TransactionType,
    /** Amount stored in fen to avoid floating point errors. */
    val amountInFen: Long,
    val note: String = "",
    val occurredAt: LocalDate,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "memo_history",
    indices = [Index(value = ["ledgerId", "categoryId", "content"], unique = true)]
)
data class MemoHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ledgerId: Long,
    val categoryId: Long,
    val content: String,
    val lastUsedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "budgets",
    foreignKeys = [ForeignKey(entity = LedgerEntity::class, parentColumns = ["id"], childColumns = ["ledgerId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["ledgerId", "month"])]
)
data class BudgetEntity(
    @PrimaryKey val id: String,
    val ledgerId: Long,
    /** ISO year-month format, for example 2026-10. */
    val month: String,
    val categoryId: Long? = null,
    val amountInFen: Long
)

@Entity(
    tableName = "assets",
    foreignKeys = [ForeignKey(entity = LedgerEntity::class, parentColumns = ["id"], childColumns = ["ledgerId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("ledgerId")]
)
data class AssetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ledgerId: Long,
    val name: String,
    val kind: AssetKind,
    val balanceInFen: Long,
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "'CUSTOM'")
    val accountType: AccountType = AccountType.legacy(kind)
)

@Entity(
    tableName = "asset_snapshots",
    foreignKeys = [ForeignKey(entity = LedgerEntity::class, parentColumns = ["id"], childColumns = ["ledgerId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("ledgerId", "capturedAt")]
)
data class AssetSnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ledgerId: Long,
    val capturedAt: Long,
    val totalAssetsInFen: Long,
    val totalLiabilitiesInFen: Long
)
