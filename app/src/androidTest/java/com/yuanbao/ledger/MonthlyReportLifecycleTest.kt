package com.yuanbao.ledger

import android.graphics.BitmapFactory
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.json.JSONObject

/** Uses the real DocumentsUI so registry delivery and the app's report route are both exercised. */
class MonthlyReportLifecycleTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val fixture = NativeReportFixture()
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val picker by lazy { NativeDocumentPicker(automation) }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(fixture).around(compose)

    @Test fun recreatedCallerSavesOriginalPngToRealDownloadsDocument() {
        openReport()
        val activity = compose.activity
        val before = fixture.cachedFiles()
        val (provider, snapshot) = beginSave(before)
        val name = "ledger-png-recreate-save-${System.nanoTime()}.png"
        assertFalse(picker.downloadExists(name))
        try {
            val original = snapshot.readBytes()
            picker.selectDownloads()
            picker.setFilename(name)
            picker.recreateCaller(activity)
            assertArrayEquals(original, snapshot.readBytes())
            picker.confirmSave()
            awaitFeedback("报告图片已保存")
            assertNotSame(activity, compose.activity)
            val saved = picker.readDownload(name)
            assertArrayEquals("Downloads must contain the exact pending PNG bytes", original, saved)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(saved, 0, saved.size, bounds)
            assertEquals(1080, bounds.outWidth)
            assertTrue(bounds.outHeight > 2500)
            compose.waitUntil(10_000) { fixture.cachedFiles() == before }
            recordNativeReportEvidence("nativeReportSave", JSONObject().put("pickerPackage", provider)
                .put("month", fixture.month.toString()).put("callerRecreated", activity.isDestroyed)
                .put("sourceSha256", pngSha256(original)).put("savedSha256", pngSha256(saved))
                .put("bytes", saved.size).put("width", bounds.outWidth).put("height", bounds.outHeight)
                .put("cacheRestored", true))
        } finally {
            picker.cancel()
            picker.removeDownload(name)
        }
    }

    @Test fun pendingDocumentCancellationSurvivesActivityRecreation() {
        openReport()
        val activity = compose.activity
        val before = fixture.cachedFiles()
        val (provider, snapshot) = beginSave(before)
        val name = "ledger-png-recreate-cancel-${System.nanoTime()}.png"
        assertFalse(picker.downloadExists(name))
        try {
            picker.selectDownloads()
            picker.setFilename(name)
            picker.recreateCaller(activity)
            picker.cancel()
            awaitFeedback("已取消保存")
            assertNotSame(activity, compose.activity)
            assertFalse("Cancellation must leave no Downloads document", picker.downloadExists(name))
            assertEquals(before, fixture.cachedFiles())

            val (_, retry) = beginSave(before)
            assertNotEquals("Explicit retry must generate a new PNG", snapshot, retry)
            picker.cancel()
            awaitFeedback("已取消保存")
            assertEquals(before, fixture.cachedFiles())
            recordNativeReportEvidence("nativeReportCancel", JSONObject().put("pickerPackage", provider)
                .put("month", fixture.month.toString()).put("callerRecreated", activity.isDestroyed)
                .put("destinationCreated", false).put("retryGeneratedOneSnapshot", true).put("cacheRestored", true))
        } finally {
            picker.cancel()
            picker.removeDownload(name)
        }
    }

    private fun openReport() {
        compose.waitUntil(30_000) { compose.activity.isStartupComplete }
        fixture.openReport(compose, "保存图片")
    }

    private fun beginSave(before: Set<File>): Pair<String, File> {
        compose.onNodeWithText("保存图片", substring = false).assertIsEnabled().performClick()
        val provider = picker.awaitOpen()
        return provider to fixture.claimSnapshot(before)
    }

    private fun awaitFeedback(status: String) {
        compose.waitUntil(20_000) { !picker.isOpen() && compose.onAllNodesWithText(status, substring = false).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("单月报告列表").assertIsDisplayed()
        compose.onAllNodesWithText("${fixture.month.monthValue}月账单", substring = false).onFirst().assertIsDisplayed()
        compose.onNodeWithText(status, substring = false).assertIsDisplayed()
        compose.onNodeWithText("保存图片", substring = false).assertIsDisplayed().assertIsEnabled()
    }
}
