package com.yuanbao.ledger

import com.yuanbao.ledger.domain.nearestTrendPoint
import com.yuanbao.ledger.domain.ringSliceAt
import org.junit.Assert.*
import org.junit.Test

class ChartSelectionTest {
    @Test fun trendUsesPlotInsetsAndClampsOutsideTouches() {
        assertEquals(0, nearestTrendPoint(-100f, 306f, 3f, 31))
        assertEquals(0, nearestTrendPoint(3f, 306f, 3f, 31))
        assertEquals(15, nearestTrendPoint(153f, 306f, 3f, 31))
        assertEquals(30, nearestTrendPoint(303f, 306f, 3f, 31))
        assertEquals(30, nearestTrendPoint(999f, 306f, 3f, 31))
    }
    @Test fun emptySingleAndDegeneratePlotsAreSafe() {
        assertNull(nearestTrendPoint(10f, 300f, 3f, 0))
        assertNull(nearestTrendPoint(10f, 0f, 3f, 7))
        assertEquals(0, nearestTrendPoint(10f, 300f, 3f, 1))
        assertEquals(0, nearestTrendPoint(10f, 4f, 3f, 7))
    }
    @Test fun weeklyAndYearlyPointsUseNearestBucket() {
        assertEquals(3, nearestTrendPoint(150f, 300f, 0f, 7))
        assertEquals(11, nearestTrendPoint(300f, 300f, 0f, 12))
        assertEquals(1, nearestTrendPoint(26f, 300f, 0f, 12))
    }
    @Test fun ringMatchesClockwiseSectorsAndRejectsHoleAndOutside() {
        val amounts = listOf(100L, 100L, 200L)
        assertEquals(0, ringSliceAt(80f, 20f, 100f, 20f, amounts))
        assertEquals(1, ringSliceAt(80f, 80f, 100f, 20f, amounts))
        assertEquals(2, ringSliceAt(20f, 80f, 100f, 20f, amounts))
        assertEquals(2, ringSliceAt(20f, 20f, 100f, 20f, amounts))
        assertNull(ringSliceAt(50f, 50f, 100f, 20f, amounts))
        assertNull(ringSliceAt(0f, 0f, 100f, 20f, amounts))
    }
    @Test fun ringHandlesZerosAndLargeAmountsWithoutIntegerOverflow() {
        assertNull(ringSliceAt(80f, 20f, 100f, 20f, emptyList()))
        assertNull(ringSliceAt(80f, 20f, 100f, 20f, listOf(0L)))
        assertEquals(1, ringSliceAt(80f, 20f, 100f, 20f, listOf(0L, Long.MAX_VALUE, Long.MAX_VALUE)))
    }
}
