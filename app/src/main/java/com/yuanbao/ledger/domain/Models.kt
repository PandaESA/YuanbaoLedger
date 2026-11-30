package com.yuanbao.ledger.domain

import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.data.local.AccountType
import java.time.LocalDate

data class Ledger(val id: Long, val name: String, val note: String, val coverColor: Long, val currencyCode: String, val isSelected: Boolean)
data class LedgerInput(val name: String, val note: String = "", val coverColor: Long = 0xFFFFC107, val currencyCode: String = "CNY")
data class Category(val id: Long, val name: String, val iconKey: String, val type: TransactionType, val isEnabled: Boolean = true, val isCustom: Boolean = false)
data class TransactionDetail(
    val id: Long, val categoryId: Long, val categoryName: String, val iconKey: String, val type: TransactionType,
    val amountInFen: Long, val note: String, val occurredAt: LocalDate
)
data class TransactionInput(
    val ledgerId: Long, val categoryId: Long, val type: TransactionType,
    val amountInFen: Long, val note: String, val occurredAt: LocalDate
)
data class BudgetState(val amountInFen: Long? = null, val spentInFen: Long = 0)
data class BudgetOverview(
    val total: BudgetState,
    val categoryBudgets: List<CategoryBudget>,
    val availableCategories: List<Category>
)
data class YearBillSummary(val year: Int, val incomeInFen: Long, val expenseInFen: Long) {
    val balanceInFen: Long get() = incomeInFen - expenseInFen
}
data class CategoryBudget(val categoryId: Long, val name: String, val amountInFen: Long, val spentInFen: Long)
fun calculateCategoryBudgets(
    limits: List<Pair<Long, Long>>,
    categories: List<Category>,
    transactions: List<TransactionDetail>
): List<CategoryBudget> = limits.mapNotNull { (categoryId, amountInFen) ->
    categories.firstOrNull { it.id == categoryId }?.let { category ->
        CategoryBudget(
            categoryId,
            category.name,
            amountInFen,
            transactions.filter { it.categoryId == categoryId && it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen }
        )
    }
}
data class Asset(
    val id: Long,
    val name: String,
    val kind: AssetKind,
    val balanceInFen: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val accountType: AccountType = AccountType.legacy(kind)
)
data class AssetSnapshot(val capturedAt: Long, val totalAssetsInFen: Long, val totalLiabilitiesInFen: Long)
data class AssetState(val assets: List<Asset> = emptyList(), val history: List<AssetSnapshot> = emptyList()) {
    val totalAssets: Long get() = assets.filter { it.kind == AssetKind.ASSET }.sumOf { it.balanceInFen }
    val totalLiabilities: Long get() = assets.filter { it.kind == AssetKind.LIABILITY }.sumOf { it.balanceInFen }
    val netWorth: Long get() = totalAssets - totalLiabilities
}
