package community.smarthometv

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameWatchdogTest {
    @Test fun startupRequiresActualFirstFrameAndTimesOut() {
        val h = FrameWatchdog(0)
        h.frame(100,100)
        assertEquals(FrameHealth.WAITING,h.state(100,true))
        assertEquals(FrameHealth.STALE,h.state(25_000,true))
    }
    @Test fun frozenPresentationTimestampCannotKeepLiveBadgeOn() {
        val h = FrameWatchdog(0)
        h.frame(100,100)
        h.firstRendered(101)
        assertEquals(FrameHealth.LIVE,h.state(200,true))
        h.frame(100,3_100)
        assertEquals(FrameHealth.WAITING,h.state(3_100,true))
        h.frame(100,8_100)
        assertEquals(FrameHealth.STALE,h.state(8_100,true))
    }
    @Test fun freshFramesRestoreHealthAndBufferingHidesLiveBadge() {
        val h = FrameWatchdog(0)
        h.firstRendered(100)
        h.frame(100,100)
        assertEquals(FrameHealth.WAITING,h.state(500,false))
        h.frame(200,5_000)
        assertEquals(FrameHealth.LIVE,h.state(5_001,true))
        assertEquals(FrameHealth.STALE,h.state(13_000,false))
    }
    @Test fun retryBackoffIsBounded() {
        assertEquals(2_000L,retryDelayMs(0))
        assertEquals(4_000L,retryDelayMs(1))
        assertEquals(16_000L,retryDelayMs(3))
        assertEquals(30_000L,retryDelayMs(4))
        assertEquals(30_000L,retryDelayMs(99))
    }
}
