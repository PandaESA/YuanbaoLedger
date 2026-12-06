package com.yuanbao.ledger

import android.app.UiAutomation
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/** Drives the foreground system picker on both AOSP and Google system images. */
internal class NativeDocumentPicker(private val automation: UiAutomation) {
    fun isOpen(): Boolean = pickerRoot() != null

    fun awaitOpen(): String = await("system document picker") { pickerRoot()?.packageName?.toString() }

    fun selectDownloads() = selectRoot("Downloads", "下载内容", "下载")

    fun selectRoot(vararg labels: String) {
        val toggle = await("storage navigation") {
            find { it.contentDescription?.toString() in listOf("Show roots", "显示根目录") }
        }
        val rootsId = "${toggle.packageName}:id/roots_list"
        assertTrue(toggle.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        automation.waitForIdle(500, 5_000)
        fun roots() = pickerRoot()?.findAccessibilityNodeInfosByViewId(rootsId)?.firstOrNull { it.isVisibleToUser }
        await("storage roots", ::roots)
        fun rootRow(drawer: AccessibilityNodeInfo) = labels.asSequence()
            .flatMap { label -> drawer.findAccessibilityNodeInfosByText(label).asSequence() }
            .firstOrNull { it.isVisibleToUser && it.text?.toString() in labels }

        val bounds = Rect()
        repeat(2) { attempt ->
            var drawer = roots() ?: return@repeat
            var visible = rootRow(drawer)
            for (scroll in 0 until 4) {
                if (visible != null || !drawer.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break
                automation.waitForIdle(300, 5_000)
                drawer = await("storage roots", ::roots)
                visible = rootRow(drawer)
            }
            val row = checkNotNull(visible) { "${labels.first()} is missing from the system storage drawer" }
            assertTrue(row.refresh())
            row.getBoundsInScreen(bounds)
            assertFalse(bounds.isEmpty)
            var target: AccessibilityNodeInfo? = row
            while (target != null && target.viewIdResourceName != rootsId && !target.isClickable) target = target.parent
            val clicked = attempt == 0 && target?.viewIdResourceName != rootsId && target?.isClickable == true &&
                target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (!clicked) shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
            val deadline = SystemClock.uptimeMillis() + 5_000
            while (roots() != null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
        }
        assertTrue("Storage drawer must close after selecting ${labels.first()} at ${bounds.toShortString()}", roots() == null)
    }

    fun openImport(name: String) {
        require(name.matches(Regex("(00-lf-[0-9a-f]{8}-(bills|backup)|ledger-csv-recreate-[a-z0-9-]+)\\.csv")))
        awaitOpen()
        fun file() = find { it.text?.toString() == name }
        if (file() == null) selectDownloads()
        val row = await(name, ::file)
        var target: AccessibilityNodeInfo? = row
        while (target != null && !target.isClickable) target = target.parent
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
            val bounds = Rect().also { row.getBoundsInScreen(it) }
            check(!bounds.isEmpty)
            shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
        }
    }

    fun filename(): String = filenameField().text.toString()

    fun setFilename(name: String) {
        assertTrue(filenameField().performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, name)
        }))
        await("filename $name") { filenameField().takeIf { it.text.toString() == name } }
    }

    fun confirmSave() {
        assertTrue(node("android:id/button1").performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    fun cancel() {
        repeat(3) {
            if (!isOpen()) return
            shell("input keyevent KEYCODE_BACK")
            val deadline = SystemClock.uptimeMillis() + 3_000
            while (isOpen() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(100)
        }
        assertFalse("DocumentsUI must close after cancellation", isOpen())
    }

    fun recreateCaller(activity: MainActivity) {
        val name = filename()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync { activity.recreate() }
        await("the background caller to be destroyed") { true.takeIf { activity.isDestroyed } }
        awaitOpen()
        assertEquals("The pending picker must retain its filename", name, filename())
    }

    fun readDownload(name: String): ByteArray = shell("cat ${downloadPath(name)}")
    fun downloadExists(name: String): Boolean {
        val path = downloadPath(name)
        return shell("ls -1 ${path.substringBeforeLast('/')}").toString(Charsets.UTF_8).lineSequence().any { it == name }
    }
    fun removeDownload(name: String) { shell("rm -f ${downloadPath(name)}") }

    private fun downloadPath(name: String): String {
        require(name.matches(Regex("ledger-(csv|png)-recreate-[a-z0-9-]+\\.(csv|png)")))
        return "/sdcard/Download/$name"
    }

    private fun filenameField() = node("android:id/title", editable = true)

    private fun node(id: String, editable: Boolean = false) = await(id) {
        pickerRoot()?.findAccessibilityNodeInfosByViewId(id)
            ?.firstOrNull { it.isVisibleToUser && (!editable || it.isEditable) }
    }

    private fun pickerRoot() = automation.rootInActiveWindow?.takeIf {
        it.packageName?.toString()?.endsWith("documentsui") == true
    }

    private fun find(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val root = pickerRoot() ?: return null
        val nodes = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        while (nodes.isNotEmpty()) {
            val node = nodes.removeFirst()
            if (node.isVisibleToUser && predicate(node)) return node
            for (index in 0 until node.childCount) node.getChild(index)?.let(nodes::add)
        }
        return null
    }

    private fun <T : Any> await(label: String, lookup: () -> T?): T {
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < deadline) {
            lookup()?.let { return it }
            SystemClock.sleep(100)
        }
        error("Missing native document control: $label")
    }

    private fun shell(command: String): ByteArray =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
}
