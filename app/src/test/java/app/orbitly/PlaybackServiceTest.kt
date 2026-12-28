package app.orbitly

import android.media.session.PlaybackState
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackServiceTest {
    private val c get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun sitzungsZustand() {
        assertEquals(PlaybackState.STATE_PLAYING, PlaybackLogic.sessionState(Player.STATE_READY, true))
        assertEquals(PlaybackState.STATE_PAUSED, PlaybackLogic.sessionState(Player.STATE_READY, false))
        assertEquals(PlaybackState.STATE_BUFFERING, PlaybackLogic.sessionState(Player.STATE_BUFFERING, true))
        assertEquals(PlaybackState.STATE_STOPPED, PlaybackLogic.sessionState(Player.STATE_ENDED, true))
        assertEquals(PlaybackState.STATE_NONE, PlaybackLogic.sessionState(Player.STATE_IDLE, true))
    }

    @Test fun titel() {
        assertEquals("Film", PlaybackLogic.title(" Film "))
        assertEquals("Wiedergabe", PlaybackLogic.title(null))
        assertEquals("Wiedergabe", PlaybackLogic.title("  "))
    }

    @Test fun titelDesEintragsOhneNummern() {
        val uri = "content://media/external/audio/media/1234"
        assertEquals("Lied", PlaybackLogic.itemTitle(" Lied ", "lied.mp3", uri))
        assertEquals("lied.mp3", PlaybackLogic.itemTitle(null, "lied.mp3", uri))
        assertEquals("Wiedergabe", PlaybackLogic.itemTitle(null, null, uri))
        assertEquals("lied.mp3", PlaybackLogic.itemTitle("", " ", "file:///m/lied.mp3"))
    }

    @Test fun pauseKnopfAuchBeimNachladen() {
        assertTrue(PlaybackLogic.showsPause(true, Player.STATE_READY, true))
        assertTrue(PlaybackLogic.showsPause(false, Player.STATE_BUFFERING, true))
        assertFalse(PlaybackLogic.showsPause(false, Player.STATE_BUFFERING, false))
        assertFalse(PlaybackLogic.showsPause(false, Player.STATE_ENDED, true))
        assertFalse(PlaybackLogic.showsPause(false, Player.STATE_IDLE, true))
    }

    @Test fun sitzungBietetNurVorhandeneTitelAn() {
        val none = PlaybackLogic.sessionActions(hasPrevious = false, hasNext = false)
        assertEquals(0L, none and (PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS))
        assertTrue(none and PlaybackState.ACTION_PLAY_PAUSE != 0L)
        val both = PlaybackLogic.sessionActions(hasPrevious = true, hasNext = true)
        assertTrue(both and PlaybackState.ACTION_SKIP_TO_NEXT != 0L)
        assertTrue(both and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L)
    }

    @Test fun neueEinstellungenStandardUndRoundtrip() {
        assertEquals(EndBehavior.NEXT, PlayerSettings.endBehavior(c))
        assertEquals(DecoderMode.HW, PlayerSettings.decoderMode(c))
        assertFalse(PlayerSettings.rememberBrightness(c))
        assertFalse(PlayerSettings.seekExact(c))
        PlayerSettings.setEndBehavior(c, EndBehavior.LOOP_ONE)
        PlayerSettings.setDecoderMode(c, DecoderMode.SW)
        PlayerSettings.setRememberBrightness(c, true)
        PlayerSettings.setSeekExact(c, true)
        assertEquals(EndBehavior.LOOP_ONE, PlayerSettings.endBehavior(c))
        assertEquals(DecoderMode.SW, PlayerSettings.decoderMode(c))
        assertTrue(PlayerSettings.rememberBrightness(c))
        assertTrue(PlayerSettings.seekExact(c))
    }

    @Test fun dekoderParseUnbekannt() {
        assertEquals(DecoderMode.HW, DecoderMode.parse("quatsch"))
        assertEquals(DecoderMode.HW_PLUS, DecoderMode.parse("HW_PLUS"))
    }

    @Test fun zeitleisteBegrenzt() {
        assertEquals(0L, PlaybackLogic.clampSeek(-5, 1000))
        assertEquals(1000L, PlaybackLogic.clampSeek(5000, 1000))
        assertEquals(5000L, PlaybackLogic.clampSeek(5000, -1))
        assertEquals(-1L, PlaybackLogic.metaDuration(-9223372036854775807L))
        assertEquals(1000L, PlaybackLogic.metaDuration(1000))
    }
}
