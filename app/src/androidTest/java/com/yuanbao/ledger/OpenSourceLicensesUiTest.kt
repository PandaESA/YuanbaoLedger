package com.yuanbao.ledger

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpenSourceLicensesUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun licenseDocumentsAreReadableAndReturnToSettings() {
        compose.waitUntil(15_000) { compose.activity.isStartupComplete }
        compose.onNodeWithContentDescription("我的").performClick()
        compose.onNodeWithContentDescription("我的列表").performScrollToNode(hasText("设置"))
        compose.onNode(hasText("设置") and hasClickAction()).performClick()
        compose.onNodeWithContentDescription("设置列表").performScrollToNode(hasText("关于"))
        compose.onNode(hasText("关于") and hasClickAction()).performClick()
        compose.onNode(hasText("开源许可") and hasClickAction()).performClick()
        compose.onNodeWithText("Copyright 2026 PandaESA").assertIsDisplayed()
        compose.onNodeWithText("图标、开屏视觉素材和参考截图的授权另行确认", substring = true).assertIsDisplayed()

        compose.onNode(hasText("Apache-2.0 许可全文") and hasClickAction()).performClick()
        scrollToLicenseText("END OF TERMS AND CONDITIONS")
        compose.activityRule.scenario.recreate()
        compose.waitUntil(15_000) { compose.activity.isStartupComplete }
        compose.onNodeWithText("Apache-2.0 许可全文").assertIsDisplayed()
        scrollToLicenseText("END OF TERMS AND CONDITIONS")
        pressBack()

        compose.onNode(hasText("第三方许可证与版权声明") and hasClickAction()).performClick()
        scrollToLicenseText("Copyright (c) 2005 Brian Goetz")
        scrollToLicenseText("Notices for Eclipse Jakarta Dependency Injection")
        scrollToLicenseText("Boost Software License - Version 1.0")
        compose.onNodeWithContentDescription("返回开源许可").performClick()
        compose.onNodeWithContentDescription("返回关于").performClick()
        compose.onNodeWithContentDescription("返回设置").performClick()
        compose.onNodeWithContentDescription("设置列表").assertIsDisplayed()
    }

    private fun scrollToLicenseText(text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("许可文本").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("许可文本")
            .performScrollToNode(hasText(text, substring = true))
        compose.onNodeWithText(text, substring = true).assertIsDisplayed()
    }
}
