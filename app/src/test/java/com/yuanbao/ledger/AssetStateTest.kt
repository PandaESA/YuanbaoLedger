package com.yuanbao.ledger

import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.domain.Asset
import com.yuanbao.ledger.domain.AssetState
import org.junit.Assert.assertEquals
import org.junit.Test

class AssetStateTest {
    @Test fun `chart metrics total assets liabilities and net worth`() {
        val state = AssetState(
            listOf(
                Asset(1, "现金", AssetKind.ASSET, 120_000),
                Asset(2, "存款", AssetKind.ASSET, 380_000),
                Asset(3, "信用卡", AssetKind.LIABILITY, 150_000)
            )
        )

        assertEquals(500_000L, state.totalAssets)
        assertEquals(150_000L, state.totalLiabilities)
        assertEquals(350_000L, state.netWorth)
    }

    @Test fun `net worth can be negative when liabilities exceed assets`() {
        val state = AssetState(listOf(Asset(1, "贷款", AssetKind.LIABILITY, 250_000)))

        assertEquals(0L, state.totalAssets)
        assertEquals(250_000L, state.totalLiabilities)
        assertEquals(-250_000L, state.netWorth)
    }
}
