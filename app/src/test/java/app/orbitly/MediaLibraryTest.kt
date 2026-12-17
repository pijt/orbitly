package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaLibraryTest {
    private val now = 1_000_000L

    private fun e(uri: String, title: String, key: String, name: String, added: Long = 0, dur: Long = 60_000, video: Boolean = true) =
        MediaEntry(uri, title, key, name, dur, added, 1, video)

    @Test fun gruppiertNachOrdnerUndSortiert() {
        val g = MediaLibrary.group(
            listOf(
                e("3", "b.mp4", "Movies/Zeta/", "Zeta"),
                e("1", "B.mp4", "Movies/Alpha/", "Alpha"),
                e("2", "a.mp4", "Movies/Alpha/", "Alpha"),
            ),
            now,
        )
        assertEquals(listOf("Alpha", "Zeta"), g.map { it.name })
        assertEquals(listOf("a.mp4", "B.mp4"), g[0].items.map { it.entry.title })
    }

    @Test fun gleicherNameInVerschiedenenPfadenBleibtGetrennt() {
        val g = MediaLibrary.group(listOf(e("1", "a", "A/x/", "x"), e("2", "b", "B/x/", "x")), now)
        assertEquals(2, g.size)
    }

    @Test fun neuMarkierung() {
        val day = 86400L
        assertTrue(MediaLibrary.isNew(e("1", "a", "k", "n", added = now - 6 * day), now))
        assertTrue(MediaLibrary.isNew(e("1", "a", "k", "n", added = now - 7 * day), now))
        assertFalse(MediaLibrary.isNew(e("1", "a", "k", "n", added = now - 8 * day), now))
        assertFalse(MediaLibrary.isNew(e("1", "a", "k", "n", added = 0), now))
        assertFalse(MediaLibrary.isNew(e("1", "a", "k", "n", added = now + 100), now))
    }

    @Test fun neuAnzahlProOrdner() {
        val g = MediaLibrary.group(listOf(e("1", "a", "k", "n", added = now - 10), e("2", "b", "k", "n", added = 5)), now)
        assertEquals(1, g[0].newCount)
    }

    @Test fun fortschritt() {
        assertEquals(0f, MediaLibrary.progress(null, 1000), 0f)
        assertEquals(0f, MediaLibrary.progress(500, 0), 0f)
        assertEquals(0.5f, MediaLibrary.progress(500, 1000), 0.001f)
        assertEquals(1f, MediaLibrary.progress(5000, 1000), 0f)
        val g = MediaLibrary.group(listOf(e("u", "a", "k", "n", dur = 1000)), now, mapOf("u" to 250L))
        assertEquals(0.25f, g[0].items[0].progress, 0.001f)
    }

    @Test fun dauerFormat() {
        assertEquals("0:00", MediaLibrary.formatDuration(0))
        assertEquals("4:07", MediaLibrary.formatDuration(247_000))
        assertEquals("1:05:09", MediaLibrary.formatDuration(3_909_000))
    }

    @Test fun ordnerNameAusPfadWennLeer() {
        val g = MediaLibrary.group(listOf(e("1", "a", "Movies/Urlaub/", "")), now)
        assertEquals("Urlaub", g[0].name)
    }

    @Test fun sortierungNachDauerAbsteigend() {
        val l = listOf(e("1", "a", "k", "n", dur = 10), e("2", "b", "k", "n", dur = 30), e("3", "c", "k", "n", dur = 20))
        val r = MediaLibrary.sortEntries(l, MediaSort(MediaSortKey.DURATION, false))
        assertEquals(listOf("2", "3", "1"), r.map { it.uri })
    }

    @Test fun sortierungDatumUndGroesse() {
        val l = listOf(e("1", "a", "k", "n", added = 5), e("2", "b", "k", "n", added = 1))
        assertEquals(listOf("2", "1"), MediaLibrary.sortEntries(l, MediaSort(MediaSortKey.DATE, true)).map { it.uri })
        val s = listOf(e("1", "a", "k", "n").copy(sizeBytes = 9), e("2", "b", "k", "n").copy(sizeBytes = 2))
        assertEquals(listOf("2", "1"), MediaLibrary.sortEntries(s, MediaSort(MediaSortKey.SIZE, true)).map { it.uri })
    }

    @Test fun sortEncodeDecode() {
        assertEquals(MediaSort(MediaSortKey.SIZE, false), MediaSort.decode(MediaSort(MediaSortKey.SIZE, false).encode()))
        assertEquals(MediaSort(), MediaSort.decode(null))
    }

    @Test fun zuletztGespielt() {
        assertEquals(listOf("b", "a"), MediaLibrary.pushRecent(listOf("a"), "b"))
        assertEquals(listOf("a", "b"), MediaLibrary.pushRecent(listOf("a", "b"), "a"))
        assertEquals(2, MediaLibrary.pushRecent(listOf("a", "b"), "c", max = 2).size)
    }

    @Test fun streamUrlPruefung() {
        assertEquals("https://x.de/a.m3u8", MediaLibrary.normalizeStreamUrl("  https://x.de/a.m3u8 "))
        assertEquals(null, MediaLibrary.normalizeStreamUrl("x.de/a"))
        assertEquals(null, MediaLibrary.normalizeStreamUrl("http://"))
    }
}
