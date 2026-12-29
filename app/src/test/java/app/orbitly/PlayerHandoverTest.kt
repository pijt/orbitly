package app.orbitly

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reine Logik: Übergabe der Wiedergabe zwischen Player-Fenster und Dienst, Titel in „Zuletzt“, Fehlertexte. */
class PlayerHandoverTest {
    private val list = listOf("file:///a.mp3", "file:///b.mp3")

    private fun keeps(on: Boolean = true, play: Boolean = true, state: Int = Player.STATE_READY, ended: Boolean = false) =
        PlayerHandover.keepsPlaying(backgroundOn = on, playWhenReady = play, state = state, privateEnded = ended)

    @Test fun zurueckSpieltNurMitOptionUndLaufenderWiedergabeWeiter() {
        assertTrue(keeps())
        assertTrue(keeps(state = Player.STATE_BUFFERING))
        assertFalse("Option aus", keeps(on = false))
        assertFalse("angehalten", keeps(play = false))
        assertFalse("zu Ende", keeps(state = Player.STATE_ENDED))
        assertFalse("Fehler", keeps(state = Player.STATE_IDLE))
        assertFalse("Privat-Modus beendet", keeps(ended = true))
    }

    @Test fun privateWiedergabeEndetNurMitDemPrivatModus() {
        assertTrue(PlayerHandover.privateEnded(startedPrivate = true, privateNow = false))
        assertFalse(PlayerHandover.privateEnded(startedPrivate = true, privateNow = true))
        assertFalse(PlayerHandover.privateEnded(startedPrivate = false, privateNow = false))
        assertFalse(PlayerHandover.privateEnded(startedPrivate = false, privateNow = true))
    }

    private fun adopts(asked: List<String>, index: Int = 1, startMs: Long = 0L) = PlayerHandover.adopts(
        asked = asked, askedIndex = index, startMs = startMs, loaded = list, loadedIndex = 1, positionMs = 60_000L,
    )

    @Test fun erneutesOeffnenUebernimmtDieLaufendeWiedergabe() {
        assertTrue("Mini-Player oder Benachrichtigung", adopts(emptyList(), index = 0))
        assertTrue("derselbe Titel", adopts(list))
        assertTrue("gemerkte Position, wenige Sekunden alt", adopts(list, startMs = 52_000L))
        assertFalse("anderer Titel", adopts(list, index = 0))
        assertFalse("andere Liste", adopts(list.reversed()))
        assertFalse("andere Stelle verlangt", adopts(list, startMs = 5_000L))
    }

    @Test fun dienstBleibtNichtVerwaist() {
        assertFalse(PlayerHandover.serviceEnds(backgroundOn = true, idleMs = 0L))
        assertFalse(PlayerHandover.serviceEnds(backgroundOn = true, idleMs = PlayerHandover.IDLE_LIMIT_MS - 1))
        assertTrue(PlayerHandover.serviceEnds(backgroundOn = true, idleMs = PlayerHandover.IDLE_LIMIT_MS))
        assertTrue("Option ausgeschaltet", PlayerHandover.serviceEnds(backgroundOn = false, idleMs = 0L))
    }

    @Test fun zuletztBehaeltDenMusiktitel() {
        val uri = "content://media/external/audio/media/42"
        assertEquals("Mondlicht", PlayerRecentTitle.choose("Mondlicht", "03_track.mp3", uri))
        assertEquals("03_track.mp3", PlayerRecentTitle.choose(null, "03_track.mp3", uri))
        assertEquals("03_track.mp3", PlayerRecentTitle.choose(" ", "03_track.mp3", uri))
        assertEquals("nur die interne Nummer", "03_track.mp3", PlayerRecentTitle.choose("42", "03_track.mp3", uri))
        assertEquals("umbenannte Datei", "neu.mp3", PlayerRecentTitle.choose("alt.MP3", "neu.mp3", uri))
        assertEquals("Mondlicht", PlayerRecentTitle.choose("Mondlicht", null, uri))
    }

    @Test fun fehlertexteOhneFachwoerter() {
        val codes = listOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, PlaybackException.ERROR_CODE_UNSPECIFIED,
        )
        for (c in codes) {
            val t = PlayerErrorLogic.message(c).lowercase()
            assertFalse(t, t.contains("codec") || t.contains("dekod"))
        }
    }
}
