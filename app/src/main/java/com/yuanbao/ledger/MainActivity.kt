package com.yuanbao.ledger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import com.yuanbao.ledger.startup.StartupOverlay
import com.yuanbao.ledger.startup.StartupViewModel
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val startupState: StartupViewModel by viewModels()
    private var startup: StartupOverlay? = null
    @Volatile var isStartupComplete = false
        private set
    internal val startupCompletion get() = startupState.completion

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setOnExitAnimationListener { it.remove() }
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent { YuanbaoApp() }
        isStartupComplete = startupState.completed
        if (!isStartupComplete) startup = StartupOverlay(this, startupState) {
            startup = null
            isStartupComplete = true
        }
    }

    override fun onResume() { super.onResume(); startup?.resume() }
    override fun onPause() { startup?.pause(); super.onPause() }
    override fun onSaveInstanceState(outState: Bundle) { startupState.checkpoint(); super.onSaveInstanceState(outState) }
    override fun onDestroy() { startup?.dispose(); startup = null; super.onDestroy() }
}
