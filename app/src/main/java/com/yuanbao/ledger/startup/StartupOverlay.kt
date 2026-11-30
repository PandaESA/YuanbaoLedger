package com.yuanbao.ledger.startup

import android.annotation.SuppressLint
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream

/** Trusted packaged content only: no network, file picker, external pages or app data. */
@SuppressLint("SetJavaScriptEnabled")
internal class StartupOverlay(
    private val activity: ComponentActivity,
    private val model: StartupViewModel,
    private val onComplete: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val container = FrameLayout(activity).apply {
        setBackgroundColor(GOLD)
        contentDescription = "元宝记账开屏动画"
        isClickable = true
    }
    private var webView: WebView? = null
    private var resumed = false
    private var ready = false
    private var disposed = false
    private var closing = false
    private val createdAt = SystemClock.uptimeMillis()
    private val watchdog = Runnable {
        Log.w("YuanbaoStartup", "Startup timed out; assetsReady=$ready")
        complete(StartupCompletion.TIMEOUT)
    }
    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = complete(StartupCompletion.SKIPPED)
    }

    init {
        activity.addContentView(container, ViewGroup.LayoutParams(-1, -1))
        activity.onBackPressedDispatcher.addCallback(activity, back)
        runCatching { createWebView() }.onFailure { complete() }
    }

    private fun createWebView() {
        val assets = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(activity))
            .build()
        webView = WebView(activity).apply {
            setBackgroundColor(GOLD)
            alpha = 0f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            isFocusable = false
            isHorizontalScrollBarEnabled = false
            isVerticalScrollBarEnabled = false
            settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                domStorageEnabled = false
                blockNetworkLoads = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setSupportZoom(false)
            }
            setOnTouchListener { _, _ -> true }
            addJavascriptInterface(object {
                @JavascriptInterface fun ready() { mainHandler.post { pageReady() } }
                @JavascriptInterface fun started() { mainHandler.post {
                    if (resumed && ready && !disposed && !closing) model.playback.start(SystemClock.uptimeMillis())
                } }
                @JavascriptInterface fun finished() { mainHandler.post { complete(StartupCompletion.ANIMATION) } }
                @JavascriptInterface fun failed() { mainHandler.post { complete() } }
            }, "YuanbaoNative")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                @Deprecated("Legacy WebView callback")
                override fun shouldOverrideUrlLoading(view: WebView, url: String) = true
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    return if (isAllowedAsset(request.url)) assets.shouldInterceptRequest(request.url) ?: blocked()
                    else blocked()
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    mainHandler.post { complete() }
                }
                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                    mainHandler.post { complete() }
                }
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    mainHandler.post { complete() }
                    return true
                }
            }
            container.addView(this, FrameLayout.LayoutParams(-1, -1))
            loadUrl("$ORIGIN/assets/startup/index.html?app=1")
        }
    }

    private fun pageReady() {
        if (disposed || closing || ready) return
        ready = true
        Log.d("YuanbaoStartup", "Assets ready in ${SystemClock.uptimeMillis() - createdAt} ms")
        webView?.alpha = 1f
        if (resumed) play()
    }

    private fun play() {
        if (!ready || disposed || closing) return
        val now = SystemClock.uptimeMillis()
        val position = model.playback.position(now)
        // Loading the WebView provider/images must not consume the animation's
        // playback budget. Start a separate deadline once the scene is ready.
        mainHandler.removeCallbacks(watchdog)
        mainHandler.postDelayed(watchdog, StartupPlayback.DURATION_MS - position + PLAYBACK_GRACE_MS)
        webView?.evaluateJavascript("window.YuanbaoStartup && window.YuanbaoStartup.playFrom($position)", null)
    }

    fun resume() {
        if (disposed || closing) return
        resumed = true
        // Keep system navigation available: immersive navigation-bar hiding
        // shows Android's first-use education dialog over the animation.
        WindowCompat.getInsetsController(activity.window, container).hide(WindowInsetsCompat.Type.statusBars())
        webView?.onResume()
        mainHandler.removeCallbacks(watchdog)
        if (ready) play() else mainHandler.postDelayed(watchdog, LOAD_TIMEOUT_MS)
    }

    fun pause() {
        if (disposed) return
        resumed = false
        model.playback.pause(SystemClock.uptimeMillis())
        model.checkpoint()
        mainHandler.removeCallbacks(watchdog)
        webView?.evaluateJavascript("window.YuanbaoStartup && window.YuanbaoStartup.pause()", null)
        webView?.onPause()
    }

    private fun complete(reason: StartupCompletion = StartupCompletion.ERROR) {
        if (disposed || closing) return
        closing = true
        Log.d("YuanbaoStartup", "Startup completed: $reason")
        mainHandler.removeCallbacks(watchdog)
        model.finish(reason)
        back.isEnabled = false
        WindowCompat.getInsetsController(activity.window, container).show(WindowInsetsCompat.Type.statusBars())
        container.animate().alpha(0f).setDuration(220).withEndAction {
            dispose()
            onComplete()
        }.start()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        mainHandler.removeCallbacksAndMessages(null)
        container.animate().cancel()
        back.remove()
        (container.parent as? ViewGroup)?.removeView(container)
        webView?.let { view ->
            view.stopLoading()
            view.removeJavascriptInterface("YuanbaoNative")
            container.removeView(view)
            view.destroy()
        }
        webView = null
    }

    companion object {
        private const val LOAD_TIMEOUT_MS = 12_000L
        private const val PLAYBACK_GRACE_MS = 5_000L
        const val ORIGIN = "https://appassets.androidplatform.net"
        val GOLD: Int = Color.rgb(238, 191, 80)
        private val paths = setOf("index.html", "styles.css", "animation.js")
        private val layerPath = Regex("assets/scene/[a-z0-9-]+\\.png")
        internal fun isAllowedAsset(uri: Uri): Boolean = uri.scheme == "https" && uri.host == "appassets.androidplatform.net" &&
            uri.port == -1 && uri.path?.removePrefix("/assets/startup/")?.let { it in paths || layerPath.matches(it) } == true &&
            uri.path?.startsWith("/assets/startup/") == true
        private fun blocked() = WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }
}
