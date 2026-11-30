package com.yuanbao.ledger.domain

import com.yuanbao.ledger.data.local.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter
import java.time.LocalDate

class LedgerCurrencyTest {
    @Test fun optionsUseDistinctSymbolsAndCurrencySpecificPrecision() {
        val whole = setOf("JPY", "KRW", "VND")
        assertEquals(17, LEDGER_CURRENCIES.size)
        assertEquals(whole, LEDGER_CURRENCIES.values.filter { it.fractionDigits == 0 }.map { it.code }.toSet())
        assertEquals(17, LEDGER_CURRENCIES.values.map { it.format(100) }.toSet().size)
        LEDGER_CURRENCIES.values.forEach { currency ->
            assertTrue(currency.accepts(100))
            assertEquals(currency.code !in whole, currency.accepts(101))
            assertEquals(if (currency.code in whole) "1" else "1.00", currency.number(100))
        }
    }

    @Test fun legacyAmountsAndLargeValuesRemainExact() {
        val yen = ledgerCurrency("JPY")
        assertFalse(yen.accepts(1234))
        assertEquals("JP¥12.34", yen.format(1234))
        assertEquals("JP¥12.50", yen.format(1250))
        assertEquals("JP¥-92233720368547758.08", yen.format(Long.MIN_VALUE))
        assertEquals("HK$92233720368547758.07", ledgerCurrency("HKD").format(Long.MAX_VALUE))
        assertEquals("₩0", ledgerCurrency("KRW").format(0))
        assertEquals("₫-20", ledgerCurrency("VND").format(-2000))
    }

    @Test fun averagesRoundOnlyOnceToTheCurrencyMinorUnit() {
        assertEquals(0L, ledgerCurrency("VND").average(100, 3))
        assertEquals(100L, ledgerCurrency("KRW").average(100, 2))
        assertEquals(33L, ledgerCurrency("HKD").average(100, 3))
    }

    @Test fun csvWritesWholeAmountsAndPreservesHistoricalFractions() {
        val row = TransactionDetail(1, 1, "餐饮", "餐", TransactionType.EXPENSE, 12300, "", LocalDate.of(2026, 11, 1))
        fun render(code: String, amount: Long): String = StringWriter().also {
            writeTransactionCsv(listOf(row.copy(amountInFen = amount)), it, code)
        }.toString()

        assertTrue(render("VND", 12300).endsWith(",\"123\",\"\""))
        assertTrue(render("HKD", 12300).endsWith(",\"123.00\",\"\""))
        val legacy = render("JPY", 12345)
        assertTrue(legacy.endsWith(",\"123.45\",\"\""))
        assertEquals(12345L, readTransactionCsv(legacy.byteInputStream()).bills.single().amountInFen)
    }
}
