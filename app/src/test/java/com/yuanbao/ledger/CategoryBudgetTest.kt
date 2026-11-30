package com.yuanbao.ledger

import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.Category
import com.yuanbao.ledger.domain.TransactionDetail
import com.yuanbao.ledger.domain.calculateCategoryBudgets
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryBudgetTest {
    @Test fun `category budget spent total includes expense rows from supplied period only`() {
        val category = Category(1, "餐饮", "餐", TransactionType.EXPENSE)
        val transactions = listOf(
            transaction(1, TransactionType.EXPENSE, 2_000, LocalDate.of(2025, 1, 5)),
            transaction(1, TransactionType.EXPENSE, 3_000, LocalDate.of(2025, 9, 12)),
            transaction(1, TransactionType.INCOME, 8_000, LocalDate.of(2025, 9, 15))
        )

        val result = calculateCategoryBudgets(listOf(1L to 10_000L, 99L to 5_000L), listOf(category), transactions)

        assertEquals(1, result.size)
        assertEquals(10_000L, result.single().amountInFen)
        assertEquals(5_000L, result.single().spentInFen)
    }

    private fun transaction(categoryId: Long, type: TransactionType, amount: Long, date: LocalDate) = TransactionDetail(
        id = amount,
        categoryId = categoryId,
        categoryName = "餐饮",
        iconKey = "餐",
        type = type,
        amountInFen = amount,
        note = "",
        occurredAt = date
    )
}
