package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerHudTest {
    @Test fun brightnessAndVolume() {
        assertEquals("Helligkeit 50 %", PlayerHudLogic.brightness(0.5f).text)
        assertEquals(1f, PlayerHudLogic.brightness(2f).fraction)
        assertEquals("Lautstärke 60 %", PlayerHudLogic.volume(9, 15).text)
        assertEquals("Lautstärke 150 %", PlayerHudLogic.volume(15, 15, 150).text)
        assertEquals(0f, PlayerHudLogic.volume(3, 0).fraction)
    }

    @Test fun seekText() {
        assertEquals("+00:10 (01:10)", PlayerHudLogic.seek(10_000, 70_000).text)
        assertEquals("-00:05 (00:55)", PlayerHudLogic.seek(-5_000, 55_000).text)
    }

    @Test fun speedFormat() {
        assertEquals("1x", PlayerHudLogic.formatSpeed(1f))
        assertEquals("1.5x", PlayerHudLogic.formatSpeed(1.5f))
        assertEquals("0.25x", PlayerHudLogic.formatSpeed(0.25f))
        assertEquals("Tempo 2x", PlayerHudLogic.speed(2f).text)
    }

    @Test fun speedSteps() {
        assertEquals(1.25f, PlayerHudLogic.stepSpeed(1f, true))
        assertEquals(0.75f, PlayerHudLogic.stepSpeed(1f, false))
        assertEquals(8f, PlayerHudLogic.stepSpeed(8f, true))
        assertEquals(0.25f, PlayerHudLogic.stepSpeed(0.25f, false))
        assertEquals(1.25f, PlayerHudLogic.stepSpeed(1.1f, true))
    }

    @Test fun remainingTime() {
        assertEquals("-00:30", PlayerHudLogic.remaining(30_000, 60_000))
        assertEquals("--:--", PlayerHudLogic.remaining(0, 0))
        assertEquals("-00:00", PlayerHudLogic.remaining(70_000, 60_000))
    }

    @Test fun sleepTimer() {
        val end = PlayerHudLogic.sleepEnd(1_000, 15)
        assertEquals(901_000L, end)
        assertFalse(PlayerHudLogic.sleepExpired(end, 900_999))
        assertTrue(PlayerHudLogic.sleepExpired(end, 901_000))
        assertFalse(PlayerHudLogic.sleepExpired(null, 5))
        assertEquals("Aus", PlayerHudLogic.sleepRemainingLabel(null, 0))
        assertEquals("1:30", PlayerHudLogic.sleepRemainingLabel(90_000, 0))
        assertEquals("1 h", PlayerHudLogic.sleepLabel(60))
        assertEquals("45 min", PlayerHudLogic.sleepLabel(45))
    }
}

class PlayerHudFineStepTest {
    @org.junit.Test fun fineStep() {
        org.junit.Assert.assertEquals(1.05f, PlayerHudLogic.fineStep(1f, true), 0.0001f)
        org.junit.Assert.assertEquals(0.95f, PlayerHudLogic.fineStep(1f, false), 0.0001f)
        org.junit.Assert.assertEquals(0.25f, PlayerHudLogic.fineStep(0.25f, false), 0f)
        org.junit.Assert.assertEquals(8f, PlayerHudLogic.fineStep(8f, true), 0f)
    }
    @org.junit.Test fun speedsSorted() {
        org.junit.Assert.assertEquals(PlayerHudLogic.SPEEDS.sorted(), PlayerHudLogic.SPEEDS)
        org.junit.Assert.assertEquals(0.25f, PlayerHudLogic.SPEEDS.first(), 0f)
        org.junit.Assert.assertEquals(8f, PlayerHudLogic.SPEEDS.last(), 0f)
    }
    @org.junit.Test fun playlistLabel() {
        org.junit.Assert.assertEquals("A", PlayerHudLogic.playlistLabel("A", "f.mp4", 0))
        org.junit.Assert.assertEquals("f.mp4", PlayerHudLogic.playlistLabel(" ", "f.mp4", 0))
        org.junit.Assert.assertEquals("Titel 3", PlayerHudLogic.playlistLabel(null, null, 2))
    }
}
