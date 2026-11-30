package com.yuanbao.ledger

import com.yuanbao.ledger.startup.StartupPlayback
import org.junit.Assert.*
import org.junit.Test

class StartupPlaybackTest {
    @Test fun onlyForegroundTimeCountsAndDuplicateResumeDoesNotRestart() {
        val playback = StartupPlayback()
        playback.start(100)
        playback.start(500)
        playback.pause(1_100)
        assertEquals(1_000, playback.position(30_000))
        playback.start(30_000)
        assertEquals(1_500, playback.position(30_500))
    }

    @Test fun restoredPositionContinuesInsteadOfReplaying() {
        val playback = StartupPlayback(2_300)
        playback.start(10_000)
        assertEquals(2_700, playback.position(10_400))
    }

    @Test fun completionIsTerminalAndDoesNotCountMoreTime() {
        val playback = StartupPlayback()
        playback.start(1_000)
        playback.finish()
        playback.start(20_000)
        assertTrue(playback.completed)
        assertEquals(5_200, playback.position(50_000))
    }

    @Test fun restoredCompletionDoesNotStartAgain() {
        val playback = StartupPlayback(5_200, true)
        playback.start(10_000)
        assertTrue(playback.completed)
        assertEquals(5_200, playback.position(20_000))
    }

    @Test fun LongPauseAndInvalidRestoredPositionRemainWithinDuration() {
        val playback = StartupPlayback(-10)
        assertEquals(0, playback.position(10))
        playback.start(100)
        assertEquals(5_200, playback.position(100_000))
        assertEquals(5_200, StartupPlayback(Long.MAX_VALUE).position(0))
    }
}
