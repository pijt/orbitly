package app.orbitly

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerUsabilityTest {
    @Test fun leisteBleibtStehenWennNoetig() {
        assertNull(PlayerAutoHide.delayMs(active = false, busy = false, touchExploration = false, recommendedMs = 4000))
        assertNull(PlayerAutoHide.delayMs(active = true, busy = true, touchExploration = false, recommendedMs = 4000))
        assertNull(PlayerAutoHide.delayMs(active = true, busy = false, touchExploration = true, recommendedMs = 4000))
    }

    @Test fun ausblendzeitFolgtDerSystemeinstellung() {
        assertEquals(4000L, PlayerAutoHide.delayMs(true, false, false, 4000))
        assertEquals(30_000L, PlayerAutoHide.delayMs(true, false, false, 30_000))
        assertEquals(4000L, PlayerAutoHide.delayMs(true, false, false, 0))
    }

    @Test fun knopfZeigtPauseAuchBeimLaden() {
        assertTrue(PlayerPlayPause.showsPause(true, Player.STATE_READY, false))
        assertTrue(PlayerPlayPause.showsPause(true, Player.STATE_BUFFERING, false))
        assertFalse(PlayerPlayPause.showsPause(false, Player.STATE_READY, false))
        assertFalse(PlayerPlayPause.showsPause(true, Player.STATE_ENDED, false))
        assertFalse(PlayerPlayPause.showsPause(true, Player.STATE_IDLE, false))
        assertFalse(PlayerPlayPause.showsPause(true, Player.STATE_READY, true))
    }

    @Test fun fehlertextNenntDateiUndAusweg() {
        val code = PlaybackException.ERROR_CODE_DECODING_FAILED
        val t = PlayerErrorAdvice.dialogText("film.mkv", code, softwareOffered = true)
        assertTrue(t.startsWith("film.mkv\n\n"))
        assertTrue(t.contains(PlayerErrorLogic.message(code)))
        assertTrue(t.contains(PlayerErrorAdvice.advice(code)))
        assertTrue(t.contains("Software-Dekoder"))
        assertFalse(PlayerErrorAdvice.dialogText(null, code, softwareOffered = false).contains("Software-Dekoder"))
        assertEquals("Versuche es noch einmal.", PlayerErrorAdvice.advice(-1))
    }

    @Test fun hinweisBeiFehlendemBildOderTon() {
        assertNull(PlayerTrackNotice.text(true, true, true, true))
        assertNull(PlayerTrackNotice.text(false, false, false, false))
        assertTrue(PlayerTrackNotice.text(true, false, true, true)!!.contains("nur den Ton"))
        assertFalse(PlayerTrackNotice.text(true, false, false, false)!!.contains("Ton"))
        assertTrue(PlayerTrackNotice.text(true, true, true, false)!!.contains("Ton"))
        assertTrue(PlayerTrackNotice.text(true, false, true, false)!!.contains("weder"))
    }

    @Test fun schwebendesFensterLaesstPlatzFuersBild() {
        val min = FloatingPlayerLogic.minSize(1f)
        assertTrue(min.height > FloatingPlayerLogic.CHROME_DP)
        assertTrue(min.width >= 3 * 48)
    }
}
