package app.orbitly

import android.view.KeyEvent
import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerCoreR4Test {
    @Test fun softwareFirstIstStabil() {
        val l = listOf("hw1" to false, "sw1" to true, "hw2" to false, "sw2" to true)
        assertEquals(listOf("sw1", "sw2", "hw1", "hw2"), DecoderOrder.softwareFirst(l) { it.second }.map { it.first })
    }

    @Test fun decoderFehlerErkannt() {
        assertTrue(PlayerErrorLogic.isDecoderError(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertFalse(PlayerErrorLogic.isDecoderError(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        assertTrue(PlayerErrorLogic.isBehindLiveWindow(PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW))
    }

    @Test fun optionenJeNachFehler() {
        val dec = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        assertEquals(PlayerErrorLogic.Options(true, true, true), PlayerErrorLogic.options(dec, true, false))
        assertFalse(PlayerErrorLogic.options(dec, false, true).software)
        assertFalse(PlayerErrorLogic.options(dec, false, false).next)
        assertFalse(PlayerErrorLogic.options(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, true, false).software)
    }

    @Test fun klartextNichtLeer() {
        assertEquals("Die Datei wurde nicht gefunden.", PlayerErrorLogic.message(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        assertEquals("Die Wiedergabe ist fehlgeschlagen.", PlayerErrorLogic.message(PlaybackException.ERROR_CODE_UNSPECIFIED))
    }

    @Test fun tastenZuordnung() {
        assertEquals(PlayerKeyLogic.Action.TOGGLE, PlayerKeyLogic.map(KeyEvent.KEYCODE_SPACE))
        assertEquals(PlayerKeyLogic.Action.SEEK_BACK, PlayerKeyLogic.map(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(PlayerKeyLogic.Action.SEEK_FORWARD, PlayerKeyLogic.map(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
        assertEquals(PlayerKeyLogic.Action.NEXT, PlayerKeyLogic.map(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertNull(PlayerKeyLogic.map(KeyEvent.KEYCODE_A))
        assertTrue(PlayerKeyLogic.repeats(PlayerKeyLogic.Action.SEEK_FORWARD))
        assertFalse(PlayerKeyLogic.repeats(PlayerKeyLogic.Action.TOGGLE))
    }

    @Test fun regelmaessigesSpeichern() {
        assertTrue(PlayerKeyLogic.periodicSaveDue(playing = true, resume = true, live = false))
        assertFalse(PlayerKeyLogic.periodicSaveDue(playing = false, resume = true, live = false))
        assertFalse(PlayerKeyLogic.periodicSaveDue(playing = true, resume = false, live = false))
        assertFalse(PlayerKeyLogic.periodicSaveDue(playing = true, resume = true, live = true))
        assertEquals(10_000L, PlayerKeyLogic.SAVE_INTERVAL_MS)
    }
}
