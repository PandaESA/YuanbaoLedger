package com.yuanbao.ledger

import com.yuanbao.ledger.domain.*
import org.junit.Assert.*
import org.junit.Test

class ChartScaleTest {
    @Test fun signedAndFlatBalancesKeepTheirZeroBaseline() {
        assertEquals(ChartScale(0, 100), chartScale(emptyList()))
        assertEquals(ChartScale(0, 100), chartScale(listOf(0, 0)))
        assertEquals(ChartScale(0, 1500), chartScale(listOf(1500, 1500)))
        assertEquals(ChartScale(-2000, 0), chartScale(listOf(-2000, -2000)))
        val mixed = chartScale(listOf(-2000, 1000))
        assertEquals(0f, mixed.fraction(-2000), 0.0001f)
        assertEquals(1f, mixed.fraction(1000), 0.0001f)
        assertEquals(2f / 3, mixed.fraction(0), 0.0001f)
        assertTrue(chartScale(listOf(Long.MIN_VALUE, Long.MAX_VALUE)).fraction(0).isFinite())
    }

    @Test fun accountAmountsRejectTruncationOverflowAndUnsupportedNotation() {
        assertEquals(0L, parseAccountAmount("0"))
        assertEquals(123L, parseAccountAmount(" 1.23 "))
        assertEquals(123L, parseAccountAmount("1,23"))
        assertEquals(Long.MAX_VALUE, parseAccountAmount("92233720368547758.07"))
        listOf("-1", "1.234", "1e2", "NaN", "1 23", ".", "", "92233720368547758.08").forEach { assertNull(it, parseAccountAmount(it)) }
    }
}
