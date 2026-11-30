package com.yuanbao.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmountParserTest {
    @Test fun `amount is converted to fen`() {
        assertEquals(1234L, "12.34".toFen())
        assertEquals(500L, "5".toFen())
    }

    @Test fun `invalid amount is rejected`() {
        assertNull("hello".toFen())
    }

    private fun String.toFen(): Long? = trim().replace(',', '.').toBigDecimalOrNull()?.movePointRight(2)?.toLong()
}
