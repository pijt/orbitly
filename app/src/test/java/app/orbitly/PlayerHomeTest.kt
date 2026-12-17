package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerHomeTest {
    private fun r(u: String, t: String = u, v: Boolean = true) = RecentItem(u, t, v)

    @Test fun pushSetztAnDenAnfangOhneDuplikat() {
        val l = PlayerHomeLogic.push(listOf(r("a"), r("b")), r("b", "neu"))
        assertEquals(listOf("b", "a"), l.map { it.uri })
        assertEquals("neu", l[0].title)
    }

    @Test fun pushBegrenzt() {
        var l = emptyList<RecentItem>()
        for (i in 1..40) l = PlayerHomeLogic.push(l, r("u$i"))
        assertEquals(PlayerHomeLogic.MAX_RECENT, l.size)
        assertEquals("u40", l.first().uri)
    }

    @Test fun encodeDecodeRundreiseMitSonderzeichen() {
        val l = listOf(r("content://x/a\tb", "Titel\nzwei \\ eins", false), r("file:///s/f.mp4", "f.mp4", true))
        assertEquals(l, PlayerHomeLogic.decode(PlayerHomeLogic.encode(l)))
    }

    @Test fun decodeLeerUndDefekt() {
        assertTrue(PlayerHomeLogic.decode(null).isEmpty())
        assertTrue(PlayerHomeLogic.decode("").isEmpty())
        assertEquals(listOf("ok"), PlayerHomeLogic.decode("kaputt\n\t\tV\nok\tT\tA").map { it.uri })
    }

    @Test fun titelAusUri() {
        assertEquals("Mein Film.mp4", PlayerHomeLogic.titleFromUri("content://x/doc/Mein%20Film.mp4"))
        assertEquals("a+b.mp4", PlayerHomeLogic.titleFromUri("https://h.de/v/a+b.mp4?token=1#t"))
        assertEquals("a.mp4", PlayerHomeLogic.titleFromUri("content://x/document/primary%3AMovies%2Fa.mp4"))
        assertEquals("stream.example.org", PlayerHomeLogic.titleFromUri("rtsp://stream.example.org/"))
    }

    @Test fun anzeigenameHatVorrang() {
        assertEquals("N.mkv", PlayerHomeLogic.displayTitle("N.mkv", "content://x/1"))
        assertEquals("1", PlayerHomeLogic.displayTitle("  ", "content://x/1"))
        assertEquals("1", PlayerHomeLogic.displayTitle(null, "content://x/1"))
    }

    @Test fun artUndAbspielbarkeit() {
        assertTrue(PlayerHomeLogic.isVideo("video/mp4", "x"))
        assertFalse(PlayerHomeLogic.isVideo("audio/mpeg", "x"))
        assertFalse(PlayerHomeLogic.isVideo(null, "lied.flac"))
        assertTrue(PlayerHomeLogic.isPlayable(null, "a.mkv"))
        assertTrue(PlayerHomeLogic.isPlayable("audio/ogg", "x"))
        assertFalse(PlayerHomeLogic.isPlayable("image/png", "a.png"))
        assertFalse(PlayerHomeLogic.isPlayable(null, "a.pdf"))
    }

    @Test fun startEintraegeUndMimeFilter() {
        assertEquals(
            listOf("Datei öffnen", "Medienbibliothek", "Ordner durchsuchen", "Ordner und Versteckte"),
            PlayerHomeLogic.Entry.values().map { it.label },
        )
        assertEquals(listOf("video/*", "audio/*"), PlayerHomeLogic.OPEN_MIME_TYPES.toList())
    }
}
