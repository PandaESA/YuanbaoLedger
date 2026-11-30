package com.yuanbao.ledger

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in observer for a dedicated emulator with TalkBack's Display speech output enabled. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class TalkBackObserverTest {
    @Test fun observeActualScreenReader() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("talkbackProbe") == "true")
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") {
            "Use a dedicated Android emulator with synthetic ledger data"
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val manager = requireNotNull(context.getSystemService(AccessibilityManager::class.java))
        check(manager.isTouchExplorationEnabled && manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN)
            .any { it.id.startsWith("com.google.android.marvin.talkback/") }) {
            "Enable Google TalkBack before starting the observer"
        }

        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val seconds = (arguments.getString("talkbackDurationSeconds")?.toLongOrNull() ?: 900).coerceIn(30, 1800)
        val until = SystemClock.uptimeMillis() + seconds * 1000
        var previous = ""
        Log.i(TAG, "ready")
        while (SystemClock.uptimeMillis() < until) {
            val node = automation.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            if (node != null && node.packageName == context.packageName) {
                val overlay = JSONArray()
                automation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
                    .forEach { addVisibleText(it.root, overlay) }
                val state = JSONObject().put("focus", focusInfo(node)).put("overlay", overlay).toString()
                if (state != previous) Log.i(TAG, state)
                previous = state
            } else {
                previous = ""
            }
            SystemClock.sleep(200)
        }
    }

    private fun focusInfo(node: AccessibilityNodeInfo): JSONObject {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return JSONObject()
            .put("class", node.className?.toString())
            .put("package", node.packageName?.toString())
            .put("description", node.contentDescription?.toString())
            .put("text", node.text?.toString())
            .put("state", node.stateDescription?.toString())
            .put("selected", node.isSelected)
            .put("checked", node.isChecked)
            .put("bounds", bounds.flattenToString())
    }

    private fun addVisibleText(node: AccessibilityNodeInfo?, texts: JSONArray) {
        if (node == null || !node.isVisibleToUser) return
        node.text?.let { if (it.isNotBlank()) texts.put(it.toString()) }
        for (index in 0 until node.childCount) addVisibleText(node.getChild(index), texts)
    }

    private companion object {
        const val TAG = "LedgerTalkBack"
    }
}
