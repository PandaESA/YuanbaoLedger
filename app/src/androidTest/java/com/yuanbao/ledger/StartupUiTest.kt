package com.yuanbao.ledger

import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.yuanbao.ledger.startup.StartupOverlay
import com.yuanbao.ledger.startup.StartupCompletion
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class StartupUiTest {
    companion object {
        @org.junit.BeforeClass @JvmStatic fun firstProviderStartupMustCompleteNormally() {
            // The first WebView provider initialization can occupy the whole
            // launch/idle wait on software emulators. Verify that real startup
            // to completion first, then test interruptions in subsequent runs.
            val fixture = StartupUiTest()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                fixture.awaitHome(scenario)
                fixture.run { scenario.onActivityNow { assertEquals(StartupCompletion.ANIMATION, it.startupCompletion) } }
            }
        }
    }

    @Test fun coldLaunchPlaysOfflineSceneAndReleasesWebViewBeforeHomeUse() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitUntil { elapsedSeconds(scenario) >= .35 }
            scenario.onActivityNow { activity ->
                assertFalse(activity.isStartupComplete)
                val web = requireNotNull(webView(activity.window.decorView))
                assertTrue(web.url!!.startsWith("${StartupOverlay.ORIGIN}/assets/startup/index.html"))
                assertTrue(web.settings.blockNetworkLoads)
                assertFalse(web.settings.allowFileAccess)
                assertFalse(web.settings.allowContentAccess)
                assertFalse(web.settings.domStorageEnabled)
            }
            assertEquals("true", javascript(scenario, "document.body.classList.contains('app-mode') && document.getElementById('exit-clean') && getComputedStyle(document.getElementById('exit-clean')).display === 'none'"))
            assertEquals("true", javascript(scenario, """
                (() => {
                    const images = document.querySelectorAll('#layers image');
                    return images.length === 8 &&
                        Array.from(images).every(image => image.getAttribute('href').startsWith('assets/scene/')) &&
                        document.querySelector('#layer-foreground image').getAttribute('href') === 'assets/scene/01-tray-water-coins.png' &&
                        document.querySelector('#layer-ingot image').getAttribute('href') === 'assets/scene/08-yuanbao.png' &&
                        !document.querySelector('#layers rect');
                })()
            """.trimIndent()))
            val visualLabel = InstrumentationRegistry.getArguments().getString("visualStartupLabel")
            if (visualLabel != null) {
                waitUntil { elapsedSeconds(scenario) >= 1.2 }
                VisualScreenshot.capture(InstrumentationRegistry.getInstrumentation().targetContext, visualLabel, "startup-ingot")
                waitUntil { elapsedSeconds(scenario) >= 4.25 }
                VisualScreenshot.capture(InstrumentationRegistry.getInstrumentation().targetContext, visualLabel, "startup-settled")
            }
            awaitHome(scenario)
            scenario.onActivityNow {
                assertEquals("Animation completion must not be confused with the watchdog fallback", StartupCompletion.ANIMATION, it.startupCompletion)
                assertNull(webView(it.window.decorView))
            }
            scenario.recreate()
            scenario.onActivityNow { assertTrue(it.isStartupComplete); assertNull(webView(it.window.decorView)) }
        }
    }

    @Test fun backgroundPauseAndRecreationContinueAtCurrentProgress() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitUntil { elapsedSeconds(scenario) >= .7 }
            scenario.moveToState(Lifecycle.State.CREATED)
            val paused = elapsedSeconds(scenario)
            SystemClock.sleep(650)
            assertEquals("The hidden WebView must remain at the same animation frame", paused, elapsedSeconds(scenario), .04)
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitUntil { elapsedSeconds(scenario) >= paused }
            val after = elapsedSeconds(scenario)
            var previous: MainActivity? = null
            scenario.onActivityNow { previous = it; it.recreate() }
            waitUntil(15_000) {
                var replaced = false
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    replaced = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .any { it is MainActivity && it !== previous }
                }
                replaced
            }
            waitUntil { elapsedSeconds(scenario) >= after - .15 }
            scenario.onActivityNow { assertFalse(it.isStartupComplete) }
            awaitHome(scenario)
            scenario.onActivityNow { assertEquals(StartupCompletion.ANIMATION, it.startupCompletion) }
        }
    }

    @Test fun backDuringStartupEntersHomeAndResumeDoesNotReplay() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitUntil { elapsedSeconds(scenario) >= .2 }
            scenario.onActivityNow { it.onBackPressedDispatcher.onBackPressed() }
            awaitHome(scenario)
            scenario.onActivityNow { assertEquals(StartupCompletion.SKIPPED, it.startupCompletion) }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivityNow { assertTrue(it.isStartupComplete); assertNull(webView(it.window.decorView)) }
        }
    }

    @Test fun missingPackagedSceneImageFallsBackWithoutBlockingTheApp() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitUntil { elapsedSeconds(scenario) >= .2 }
            val missingImage = "assets/scene/missing-startup.png"
            assertTrue(StartupOverlay.isAllowedAsset(Uri.parse("${StartupOverlay.ORIGIN}/assets/startup/$missingImage")))
            javascript(scenario, "document.body.appendChild(new Image()).src = '$missingImage'")
            awaitHome(scenario, 4_000)
            scenario.onActivityNow {
                assertEquals(StartupCompletion.ERROR, it.startupCompletion)
                assertNull(webView(it.window.decorView))
            }
        }
    }

    @Test fun localAssetAllowlistRejectsFilesExternalHostsAndUnrelatedAppAssets() {
        assertTrue(StartupOverlay.isAllowedAsset(Uri.parse("${StartupOverlay.ORIGIN}/assets/startup/index.html?app=1")))
        assertTrue(StartupOverlay.isAllowedAsset(Uri.parse("${StartupOverlay.ORIGIN}/assets/startup/assets/scene/07-sky-background.png")))
        assertTrue(StartupOverlay.isAllowedAsset(Uri.parse("${StartupOverlay.ORIGIN}/assets/startup/assets/scene/08-yuanbao.png")))
        listOf(
            "file:///data/data/com.yuanbao.ledger/databases/yuanbao-ledger.db",
            "https://example.com/assets/startup/index.html",
            "${StartupOverlay.ORIGIN}/assets/other.html",
            "${StartupOverlay.ORIGIN}/assets/startup/../other.html",
            "${StartupOverlay.ORIGIN}/assets/startup/assets/reference.png",
            "${StartupOverlay.ORIGIN}/assets/startup/assets/layers/ingot.png",
            "${StartupOverlay.ORIGIN}:443/assets/startup/index.html"
        ).forEach {
            assertFalse(it, StartupOverlay.isAllowedAsset(Uri.parse(it)))
        }
    }

    // ActivityScenario.onActivity waits for UI idleness first. Animation tests
    // must act while frames are running, rather than after the animation ends.
    private fun ActivityScenario<MainActivity>.onActivityNow(action: (MainActivity) -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            val activities = listOf(Stage.RESUMED, Stage.STARTED, Stage.PAUSED, Stage.STOPPED, Stage.CREATED)
                .flatMap { monitor.getActivitiesInStage(it) }.filterIsInstance<MainActivity>().distinct()
            check(activities.size == 1) { "Expected one live MainActivity, got ${activities.size}" }
            action(activities.single())
        }
    }

    private fun elapsedSeconds(scenario: ActivityScenario<MainActivity>): Double =
        javascript(scenario, "document.getElementById('elapsed') ? Number(document.getElementById('elapsed').value) : -1").toDoubleOrNull() ?: -1.0

    private fun javascript(scenario: ActivityScenario<MainActivity>, source: String): String {
        val latch = CountDownLatch(1)
        val result = AtomicReference("null")
        scenario.onActivityNow { activity ->
            val web = webView(activity.window.decorView)
            if (web == null) latch.countDown()
            else web.evaluateJavascript(source) { result.set(it); latch.countDown() }
        }
        assertTrue("WebView JavaScript response", latch.await(3, TimeUnit.SECONDS))
        return result.get()
    }

    private fun awaitHome(scenario: ActivityScenario<MainActivity>, timeout: Long = 15_000) {
        waitUntil(timeout) {
            var finished = false
            scenario.onActivityNow { finished = it.isStartupComplete }
            finished
        }
    }

    private fun waitUntil(timeout: Long = 8_000, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) { if (condition()) return; SystemClock.sleep(40) }
        fail("Startup condition did not complete within $timeout ms")
    }

    private fun webView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) webView(view.getChildAt(index))?.let { return it }
        return null
    }
}
