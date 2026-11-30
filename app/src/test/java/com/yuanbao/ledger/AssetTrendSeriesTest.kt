package com.yuanbao.ledger

import com.yuanbao.ledger.domain.AssetSnapshot
import com.yuanbao.ledger.domain.TrendRange
import com.yuanbao.ledger.domain.buildAssetTrendSeries
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class AssetTrendSeriesTest {
    @Test fun `monthly trend uses the latest snapshot at each day`() {
        val snapshots = listOf(
            snapshot(LocalDate.of(2025, 2, 10), 1_000, 200),
            snapshot(LocalDate.of(2025, 3, 5), 1_400, 200),
            snapshot(LocalDate.of(2025, 3, 31), 1_400, 500),
            snapshot(LocalDate.of(2025, 4, 1), 2_300, 500)
        )

        val series = buildAssetTrendSeries(
            snapshots,
            TrendRange.MONTH,
            YearMonth.of(2025, 3),
            today = LocalDate.of(2025, 3, 20),
            zoneId = ZoneOffset.UTC
        )

        assertEquals(31, series.size)
        assertEquals(800L, series.first().netWorth)
        assertEquals(1_200L, series[4].netWorth)
        assertEquals(900L, series.last().netWorth)
    }

    @Test fun `yearly trend uses recorded balance after each monthly change`() {
        val series = buildAssetTrendSeries(
            listOf(
                snapshot(LocalDate.of(2025, 1, 20), 2_000, 0),
                snapshot(LocalDate.of(2025, 6, 1), 2_000, 500)
            ),
            TrendRange.YEAR,
            YearMonth.of(2025, 4),
            zoneId = ZoneOffset.UTC
        )

        assertEquals(12, series.size)
        assertEquals(2_000L, series[0].netWorth)
        assertEquals(2_000L, series[1].netWorth)
        assertEquals(1_500L, series[5].netWorth)
        assertEquals("12月", series.last().label)
    }

    private fun snapshot(date: LocalDate, assets: Long, liabilities: Long) = AssetSnapshot(
        capturedAt = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        totalAssetsInFen = assets,
        totalLiabilitiesInFen = liabilities
    )
}
