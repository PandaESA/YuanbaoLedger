package com.yuanbao.ledger

import android.content.Intent
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.Surface
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

/** Exercises the real chooser and a receiver in the test APK's independent UID. */
class MonthlyReportShareLifecycleTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val fixture = NativeReportFixture()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(fixture).around(compose)
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val control = Uri.parse("content://com.yuanbao.ledger.test.share-control")

    @Test fun cancellingShareAfterCallerRecreationKeepsTheSnapshotAndRestoresButtons() {
        val (activity, file, chooserPackage) = openShare()
        try {
            val original = file.readBytes()
            instrumentation.runOnMainSync { activity.recreate() }
            nativeWait("background caller recreated") { activity.isDestroyed }
            chooser()
            back()
            returned()
            assertNotSame(activity, compose.activity)
            assertArrayEquals(original, file.readBytes())
            assertEquals(0, call("state").optInt("launches"))
            // A new explicit action creates exactly one new snapshot/chooser.
            val before = fixture.cachedFiles()
            compose.onNodeWithText("分享报告").performClick()
            chooser()
            val added = fixture.claimSnapshot(before)
            assertArrayEquals(original, added.readBytes())
            back(); returned()
            assertEquals(0, call("state").optInt("launches"))
            recordNativeReportEvidence("nativeShareCancel", JSONObject().put("chooserPackage", chooserPackage)
                .put("callerRecreated", activity.isDestroyed).put("snapshotSha256", pngSha256(original))
                .put("snapshotRetainedForSharing", file.isFile).put("receiverLaunched", false)
                .put("explicitRetryGeneratedOneSnapshot", true))
        } finally { dismissShareIfOpen(chooserPackage) }
    }

    @Test fun chooserAndReceiverRotationPreserveOneReadOnlyOriginalAttachment() {
        val rotation = shell("settings get system user_rotation")
        val auto = shell("settings get system accelerometer_rotation")
        val (_, file, chooserPackage) = openShare()
        try {
            val hash = pngSha256(file.readBytes())
            shell("settings put system accelerometer_rotation 0")
            shell("settings put system user_rotation 1")
            val displayManager = instrumentation.targetContext.getSystemService(DisplayManager::class.java)
            fun displayRotation() = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
            nativeWait("system chooser in landscape") {
                displayRotation() == Surface.ROTATION_90 &&
                    automation.rootInActiveWindow?.packageName?.toString() == chooserPackage
            }
            // The landscape sheet can clip the receiver's label below the system navigation bar.
            shell("settings put system user_rotation 0")
            nativeWait("system chooser back in portrait") { displayRotation() == Surface.ROTATION_0 }
            nativeClick("Ledger PNG receiver")
            nativeWait("attachment read by receiver") { call("state").optBoolean("readable") }
            val initial = call("state")
            assertReceived(initial, file, hash)
            shell("settings put system user_rotation 1")
            nativeWait("receiver recreated in landscape") {
                displayRotation() == Surface.ROTATION_90 && call("state").optInt("creations") > initial.getInt("creations")
            }
            val recreated = call("state")
            assertReceived(recreated, file, hash)
            assertEquals(initial.getInt("pid"), recreated.getInt("pid"))
            shell("settings put system user_rotation 0")
            nativeWait("receiver back in portrait") {
                displayRotation() == Surface.ROTATION_0 && call("state").optInt("creations") > recreated.getInt("creations")
            }
            nativeClick("Finish receiver")
            returned()
            assertEquals(hash, pngSha256(file.readBytes()))
            val uri = FileProvider.getUriForFile(compose.activity, "com.yuanbao.ledger.report-files", file).toString()
            nativeWait("read grant revoked after receiver finished") {
                val result = call("probe", uri)
                !result.getBoolean("readGranted") && !result.getBoolean("readable")
            }
            val expired = call("probe", uri)
            assertEquals(initial.getInt("pid"), expired.getInt("pid"))
            assertFalse(expired.getBoolean("readGranted"))
            assertFalse(expired.getBoolean("readable"))
            assertFalse(expired.getBoolean("writeGranted"))
            assertTrue(expired.getBoolean("writeDenied"))
            recordNativeReportEvidence("nativeShareReceipt", JSONObject().put("chooserPackage", chooserPackage)
                .put("senderPid", android.os.Process.myPid()).put("senderUid", android.os.Process.myUid())
                .put("receiverPid", recreated.getInt("pid")).put("receiverUid", recreated.getInt("uid"))
                .put("receiptCount", recreated.getInt("launches")).put("receiverCreations", recreated.getInt("creations"))
                .put("sourceSha256", hash).put("receivedSha256", recreated.getString("sha256"))
                .put("bytes", recreated.getLong("bytes")).put("width", recreated.getInt("width")).put("height", recreated.getInt("height"))
                .put("mime", recreated.getString("mime")).put("clipMatches", recreated.getBoolean("clipMatches"))
                .put("readGranted", recreated.getBoolean("readGranted")).put("writeDenied", recreated.getBoolean("writeDenied"))
                .put("readRevokedAfterFinish", true))
        } finally {
            try {
                dismissShareIfOpen(chooserPackage)
            } finally {
                shell(if (rotation == "null") "settings delete system user_rotation" else "settings put system user_rotation $rotation")
                shell(if (auto == "null") "settings delete system accelerometer_rotation" else "settings put system accelerometer_rotation $auto")
            }
        }
    }

    @Test fun unsharedReportCannotBeOpenedByTheReceivingUid() {
        compose.waitUntil(30_000) { compose.activity.isStartupComplete }
        val file = File(File(compose.activity.cacheDir, "monthly_reports").apply { mkdirs() }, "unshared-${System.nanoTime()}.png")
        file.writeBytes(byteArrayOf(1, 2, 3))
        try {
            val uri = FileProvider.getUriForFile(compose.activity, "com.yuanbao.ledger.report-files", file)
            val result = call("probe", uri.toString())
            assertNotEquals(android.os.Process.myUid(), result.getInt("uid"))
            assertNotEquals(android.os.Process.myPid(), result.getInt("pid"))
            assertFalse(result.getBoolean("readGranted")); assertFalse(result.getBoolean("readable"))
            assertFalse(result.getBoolean("writeGranted")); assertTrue(result.getBoolean("writeDenied"))
        } finally { file.delete() }
    }

    private fun openShare(): Triple<MainActivity, File, String> {
        compose.waitUntil(30_000) { compose.activity.isStartupComplete }
        call("reset")
        fixture.openReport(compose, "分享报告")
        val activity = compose.activity
        val before = fixture.cachedFiles()
        compose.onNodeWithText("分享报告").performClick()
        val chooserPackage = chooser()
        return Triple(activity, fixture.claimSnapshot(before), chooserPackage)
    }
    private fun returned() {
        compose.waitUntil(30_000) {
            runCatching { compose.onAllNodesWithContentDescription("单月报告列表").fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
        }
        compose.onNodeWithContentDescription("单月报告列表").performScrollToNode(hasText("分享报告"))
        compose.onNodeWithText("分享报告").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("保存图片").assertIsEnabled()
        SystemClock.sleep(500)
        assertNull("Returning must not reopen the chooser", findNative("Ledger PNG receiver"))
    }
    private fun assertReceived(result: JSONObject, file: File, hash: String) {
        assertNotEquals(android.os.Process.myUid(), result.getInt("uid"))
        assertNotEquals(android.os.Process.myPid(), result.getInt("pid"))
        assertEquals(Intent.ACTION_SEND, result.getString("action")); assertEquals("image/png", result.getString("mime"))
        assertEquals(1, result.getInt("launches")); assertTrue(result.getBoolean("clipMatches"))
        assertTrue(result.getBoolean("readGranted")); assertTrue(result.getBoolean("readable"))
        assertFalse(result.getBoolean("writeGranted")); assertTrue(result.getBoolean("writeDenied"))
        assertEquals(0, result.getInt("flags") and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertEquals(hash, result.getString("sha256")); assertEquals(file.length(), result.getLong("bytes"))
        assertEquals(1080, result.getInt("width")); assertTrue(result.getInt("height") > 2500)
    }
    private fun call(method: String, arg: String? = null): JSONObject = JSONObject(
        instrumentation.targetContext.contentResolver.call(control, method, arg, null)!!.getString("json")!!)
    private fun chooser(): String {
        nativeWait("system PNG chooser") { findNative("Ledger PNG receiver") != null }
        return checkNotNull(findNative("Ledger PNG receiver")?.packageName).toString()
    }

    private fun dismissShareIfOpen(chooserPackage: String) {
        val currentPackage = automation.rootInActiveWindow?.packageName?.toString()
        if (currentPackage == "com.yuanbao.ledger.test" || currentPackage == chooserPackage) back()
    }

    private fun findNative(text: String): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && (node.contentDescription?.toString() == text || node.text?.toString() == text)) return node
            for (index in 0 until node.childCount) node.getChild(index)?.let { visit(it)?.let { match -> return match } }
            return null
        }
        return automation.rootInActiveWindow?.let(::visit)
    }
    private fun nativeClick(text: String) {
        nativeWait(text) { findNative(text) != null }
        var node = requireNotNull(findNative(text))
        while (!node.isClickable && node.parent != null) node = node.parent
        assertTrue("Clickable native $text", node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }
    private fun back() {
        val now = SystemClock.uptimeMillis()
        automation.injectInputEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0), true)
        automation.injectInputEvent(KeyEvent(now, now + 1, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0), true)
    }
    private fun nativeWait(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 20_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(150)
        }
        fail("Timed out: $description")
    }
    private fun shell(command: String): String = automation.executeShellCommand(command).use {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { reader -> reader.readText().trim() }
    }
}
