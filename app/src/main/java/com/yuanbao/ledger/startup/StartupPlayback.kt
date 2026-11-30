package com.yuanbao.ledger.startup

/** Foreground playback time, retained across Activity recreation. */
internal class StartupPlayback(positionMs: Long = 0, completed: Boolean = false) {
    var completed = completed
        private set
    private var elapsed = positionMs.coerceIn(0, DURATION_MS)
    private var startedAt: Long? = null

    fun position(now: Long): Long = (elapsed + (startedAt?.let { (now - it).coerceAtLeast(0) } ?: 0))
        .coerceAtMost(DURATION_MS)

    fun start(now: Long) { if (!completed && startedAt == null) startedAt = now }

    fun pause(now: Long) { elapsed = position(now); startedAt = null }

    fun finish() { completed = true; elapsed = DURATION_MS; startedAt = null }

    companion object { const val DURATION_MS = 5_200L }
}
