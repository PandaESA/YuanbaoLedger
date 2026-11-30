package com.yuanbao.ledger

import com.yuanbao.ledger.data.repository.moveItem
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryOrderTest {
    @Test fun `moving an item shifts intervening items`() {
        assertEquals(listOf("B", "C", "A", "D"), moveItem(listOf("A", "B", "C", "D"), 0, 2))
    }

    @Test fun `move is clamped to list bounds`() {
        assertEquals(listOf("B", "C", "A"), moveItem(listOf("A", "B", "C"), 0, 20))
        assertEquals(listOf("C", "A", "B"), moveItem(listOf("A", "B", "C"), 2, -20))
    }

    @Test fun `invalid source index leaves order unchanged`() {
        val categories = listOf("A", "B")
        assertEquals(categories, moveItem(categories, -1, 1))
    }
}
