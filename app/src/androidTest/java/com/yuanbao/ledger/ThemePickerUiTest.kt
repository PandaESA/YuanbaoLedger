package com.yuanbao.ledger

import android.content.Context
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.repository.SharedPreferencesSettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ThemePickerUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val settings = SharedPreferencesSettingsRepository(ApplicationProvider.getApplicationContext<Context>())

    @Test fun chooseThemeForPageAudit() {
        val arguments = InstrumentationRegistry.getArguments()
        val label = arguments.getString("auditThemeName")
        val value = arguments.getString("auditThemeColor")?.toLong(16)
        assumeTrue(label != null && value != null)
        val original = settings.themeColor()
        val color = requireNotNull(value)
        settings.setThemeColor(if (color == 0xFFFFD83DL) 0xFF1565C0L else 0xFFFFD83DL)
        try {
            launchApp {
                openThemePicker()
                theme(requireNotNull(label)).performScrollTo().assertIsDisplayed().assertIsNotSelected()
                    .performClick().assertIsSelected()
                assertEquals(color, settings.themeColor())
                returnToHome()
                assertHomeHeaderColor(color)
            }
        } catch (error: Throwable) {
            settings.setThemeColor(original)
            throw error
        }
    }

    @Test fun restoreThemeAfterPageAudit() {
        val value = InstrumentationRegistry.getArguments().getString("restoreAuditTheme")?.toLong(16)
        assumeTrue(value != null)
        settings.setThemeColor(requireNotNull(value))
        assertEquals(value, settings.themeColor())
    }

    @Test fun newThemesApplyToTheHomeHeaderAndSaveTheirColors() = withRestoredTheme {
        launchApp {
            val themes = listOf(
                "Baby Pink" to 0xFFF4C2C2L,
                "薄荷绿" to 0xFFB9E6D0L,
                "雾霾蓝" to 0xFFBDD7EEL,
                "薰衣草紫" to 0xFFD9CCFAL,
            )
            for ((label, color) in themes) {
                openThemePicker()
                theme(label).performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
                assertEquals(color, settings.themeColor())
                returnToHome()
                assertHomeHeaderColor(color)
            }
        }
    }

    @Test fun savedLegacyColorIsRecognizedAndBabyPinkSurvivesRelaunch() = withRestoredTheme {
        val legacyBlue = 0xFF1565C0L
        val babyPink = 0xFFF4C2C2L
        settings.setThemeColor(legacyBlue)
        launchApp {
            assertHomeHeaderColor(legacyBlue)
            openThemePicker()
            theme("蓝色").performScrollTo().assertIsSelected()
            theme("Baby Pink").performScrollTo().performClick().assertIsSelected()
            theme("蓝色").assertIsNotSelected()
        }
        launchApp {
            assertHomeHeaderColor(babyPink)
            openThemePicker()
            theme("Baby Pink").performScrollTo().assertIsDisplayed().assertIsSelected()
        }
    }

    private fun withRestoredTheme(block: () -> Unit) {
        val original = settings.themeColor()
        try {
            block()
        } finally {
            settings.setThemeColor(original)
        }
    }

    private fun launchApp(block: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.waitUntil(20_000) {
                var started = false
                scenario.onActivity { started = it.isStartupComplete }
                started
            }
            block()
        }
    }

    private fun openThemePicker() {
        compose.onNodeWithContentDescription("我的").performClick()
        compose.onNodeWithContentDescription("我的列表").performScrollToNode(hasText("设置"))
        compose.onNode(hasText("设置") and hasClickAction()).performClick()
        compose.onNodeWithContentDescription("设置列表").performScrollToNode(hasText("个性装扮"))
        compose.onNode(hasText("个性装扮") and hasClickAction()).performClick()
    }

    private fun theme(label: String) = compose.onNodeWithContentDescription("主题色 $label")

    private fun returnToHome() {
        val picker = isDialog() and hasAnyDescendant(hasContentDescription("主题色 Baby Pink"))
        compose.onNode(hasText("完成") and hasAnyAncestor(picker)).performClick()
        compose.onNodeWithContentDescription("返回我的").performClick()
        compose.onNodeWithContentDescription("明细").performClick()
    }

    private fun assertHomeHeaderColor(color: Long) {
        val pixels = compose.onNodeWithContentDescription("切换账本")
            .assertIsDisplayed().captureToImage().toPixelMap()
        // The header shows through the corner of the wallet icon.
        assertEquals(color.toInt(), pixels[0, 0].toArgb())
    }
}
