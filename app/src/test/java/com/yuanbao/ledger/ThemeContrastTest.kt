package com.yuanbao.ledger

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    @Test fun themedTextMeetsMinimumContrastAcrossAllTenColors() {
        assertEquals(10, ThemeColors.size)
        for ((label, value) in ThemeColors) {
            val background = Color(value)
            val foreground = themeForeground(background)
            assertTrue("$label title and button text", foreground.contrastAgainst(background) >= 4.5f)
            for (opacity in listOf(0.65f, 0.68f, 0.7f, 0.72f)) {
                val secondaryText = foreground.mutedOn(background, opacity)
                assertTrue("$label secondary text at $opacity", secondaryText.contrastAgainst(background) >= 4.5f)
            }
            val track = Color(0x33292929).compositeOver(background)
            assertTrue("$label unselected tab text", themeForeground(track).contrastAgainst(track) >= 4.5f)
        }
    }
}
