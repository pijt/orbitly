package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLogicTest {
    @Test fun resumeRule() {
        assertNull(ResumeRule.positionToSave(2_000, 100_000))
        assertEquals(30_000L, ResumeRule.positionToSave(30_000, 100_000))
        assertNull(ResumeRule.positionToSave(95_000, 100_000))
        assertEquals(0L, ResumeRule.resumeAt(3_000, 100_000))
        assertEquals(0L, ResumeRule.resumeAt(95_000, 100_000))
        assertEquals(30_000L, ResumeRule.resumeAt(30_000, 100_000))
        assertEquals(30_000L, ResumeRule.resumeAt(30_000, 0))
    }

    @Test fun abLoop() {
        var l = AbLoop()
        assertFalse(l.active)
        l = l.next(10_000)
        assertEquals(10_000L, l.startMs)
        assertFalse(l.active)
        l = l.next(20_000)
        assertTrue(l.active)
        assertNull(l.seekTarget(15_000))
        assertEquals(10_000L, l.seekTarget(20_000))
        assertEquals(10_000L, l.seekTarget(1_000))
        assertFalse(l.next(25_000).active)
    }

    @Test fun abLoopEndBeforeStartRestartsAtA() {
        val l = AbLoop().next(10_000).next(5_000)
        assertEquals(5_000L, l.startMs)
        assertFalse(l.active)
    }

    @Test fun playlist() {
        assertEquals(1, PlaylistLogic.next(0, 3))
        assertNull(PlaylistLogic.next(2, 3))
        assertEquals(0, PlaylistLogic.next(2, 3, true))
        assertNull(PlaylistLogic.previous(0, 3))
        assertEquals(2, PlaylistLogic.previous(0, 3, true))
        assertNull(PlaylistLogic.next(0, 0))
    }

    @Test fun pipRatio() {
        assertEquals(16 to 9, PipRatio.clamp(16, 9))
        assertEquals(239 to 100, PipRatio.clamp(4000, 1000))
        assertEquals(100 to 239, PipRatio.clamp(100, 1000))
        assertEquals(16 to 9, PipRatio.clamp(0, 0))
    }
}
