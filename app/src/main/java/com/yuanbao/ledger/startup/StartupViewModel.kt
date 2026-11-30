package com.yuanbao.ledger.startup

import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel

internal enum class StartupCompletion { ANIMATION, SKIPPED, ERROR, TIMEOUT }

internal class StartupViewModel(private val savedState: SavedStateHandle) : ViewModel() {
    val playback = StartupPlayback(savedState["startup.position"] ?: 0L, savedState["startup.completed"] ?: false)
    @Volatile var completed = playback.completed
        private set
    @Volatile var completion: StartupCompletion? = savedState.get<String>("startup.completion")
        ?.let { value -> StartupCompletion.entries.firstOrNull { it.name == value } }
        private set

    fun checkpoint() {
        savedState["startup.position"] = playback.position(SystemClock.uptimeMillis())
        savedState["startup.completed"] = completed
        savedState["startup.completion"] = completion?.name
    }

    fun finish(reason: StartupCompletion) { playback.finish(); completion = reason; completed = true; checkpoint() }
}
