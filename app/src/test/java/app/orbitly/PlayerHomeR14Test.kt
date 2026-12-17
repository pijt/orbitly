package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerHomeR14Test {
    private fun video(uri: String, durationMs: Long = 0L) = RecentItem(uri, uri, true, durationMs)
    private fun audio(uri: String) = RecentItem(uri, uri, false)

    @Test fun nurVideoUndFortsetzenIstDasZuletztGespielteVideo() {
        val list = listOf(audio("a"), video("v1"), video("v2"))
        assertEquals(listOf("v1", "v2"), PlayerHomeLogic.videosOnly(list).map { item -> item.uri })
        assertEquals("v1", PlayerHomeLogic.continueItem(list)?.uri)
        assertNull(PlayerHomeLogic.continueItem(listOf(audio("a"))))
    }

    @Test fun speicherformatMitUndOhneDauer() {
        val list = listOf(video("a", 90_000L), video("b"))
        val text = PlayerHomeLogic.encode(list)
        assertEquals(list, PlayerHomeLogic.decode(text))
        assertEquals(3, text.lines()[1].split('\t').size)
        assertEquals(4, text.lines()[0].split('\t').size)
        // Altes Format (3 Spalten) bleibt lesbar, kaputte Dauer wird 0.
        assertEquals(0L, PlayerHomeLogic.decode("u\tt\tV").first().durationMs)
        assertEquals(0L, PlayerHomeLogic.decode("u\tt\tV\tabc").first().durationMs)
    }

    @Test fun fortsetzPositionFolgtDerResumeRegel() {
        val item = video("u", 100_000L)
        assertEquals(30_000L, PlayerHomeLogic.resumePoint(item, mapOf("u" to 30_000L)))
        assertEquals(0L, PlayerHomeLogic.resumePoint(item, mapOf("u" to 2_000L)))
        assertEquals(0L, PlayerHomeLogic.resumePoint(item, mapOf("u" to 95_000L)))
        assertEquals(0L, PlayerHomeLogic.resumePoint(item, emptyMap()))
    }

    @Test fun fortschrittUndBeschriftung() {
        assertNull(PlayerHomeLogic.progressFraction(0L, 100L))
        assertNull(PlayerHomeLogic.progressFraction(10L, 0L))
        assertEquals(0.25f, PlayerHomeLogic.progressFraction(25L, 100L)!!, 0.0001f)
        assertEquals(1f, PlayerHomeLogic.progressFraction(500L, 100L)!!, 0.0001f)
        assertEquals("Von vorn", PlayerHomeLogic.resumeLabel(0L, 100_000L))
        assertEquals("Weiter bei 01:05", PlayerHomeLogic.resumeLabel(65_000L, 0L))
        assertEquals("Weiter bei 01:05 von 1:00:00", PlayerHomeLogic.resumeLabel(65_000L, 3_600_000L))
        assertEquals(
            "Film, Video, Weiter bei 00:30 von 01:40",
            PlayerHomeLogic.rowDescription(RecentItem("u", "Film", true, 100_000L), 30_000L),
        )
    }

    @Test fun startZielJeModus() {
        val recents = listOf(audio("a"), video("v"))
        assertEquals(StartTarget.ShowHome, PlayerHomeLogic.startTarget(StartMode.HOME, recents))
        assertEquals(StartTarget.Library, PlayerHomeLogic.startTarget(StartMode.LIBRARY, recents))
        assertEquals(StartTarget.OpenFile, PlayerHomeLogic.startTarget(StartMode.OPEN_FILE, emptyList()))
        assertEquals(StartTarget.Resume(video("v")), PlayerHomeLogic.startTarget(StartMode.LAST, recents))
        // Ohne Video fällt „zuletzt“ auf die Startansicht zurück.
        assertEquals(StartTarget.ShowHome, PlayerHomeLogic.startTarget(StartMode.LAST, listOf(audio("a"))))
        assertEquals(StartTarget.ShowHome, PlayerHomeLogic.startTarget(StartMode.LAST, emptyList()))
    }

    @Test fun optionenParsenMitRueckfall() {
        StartMode.entries.forEach { mode -> assertEquals(mode, StartMode.parse(mode.key)) }
        assertEquals(StartMode.HOME, StartMode.parse(null))
        assertEquals(StartMode.HOME, StartMode.parse("unbekannt"))
        HandSide.entries.forEach { side -> assertEquals(side, HandSide.parse(side.key)) }
        assertEquals(HandSide.OFF, HandSide.parse("x"))
        assertEquals(StartMode.entries.size, StartMode.entries.map { mode -> mode.key }.toSet().size)
    }

    @Test fun einhandbedienung() {
        assertFalse(HandSide.OFF.oneHand)
        assertTrue(HandSide.RIGHT.oneHand && HandSide.LEFT.oneHand)
        assertTrue(PlayerHomeLogic.scrollToEnd(HandSide.RIGHT))
        assertFalse(PlayerHomeLogic.scrollToEnd(HandSide.LEFT))
        assertFalse(PlayerHomeLogic.scrollToEnd(HandSide.OFF))
        assertEquals(48, PlayerHomeLogic.buttonMinDp(HandSide.OFF))
        assertEquals(56, PlayerHomeLogic.buttonMinDp(HandSide.RIGHT))
    }

    @Test fun vorschauNurFuerLokaleUris() {
        assertTrue(PlayerHomeLogic.canPreview("content://x/1"))
        assertTrue(PlayerHomeLogic.canPreview("file:///a.mp4"))
        assertFalse(PlayerHomeLogic.canPreview("https://h/x.m3u8"))
    }

    @Test fun sprungBeschreibungFuerTalkBack() {
        assertEquals("10 Sekunden zurück springen", PlayerHudLogic.jumpDescription(seconds = 10, forward = false))
        assertEquals("1 Sekunde vor springen", PlayerHudLogic.jumpDescription(seconds = 1, forward = true))
    }
}
