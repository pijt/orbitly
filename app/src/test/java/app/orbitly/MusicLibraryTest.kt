package app.orbitly

import androidx.test.core.app.ApplicationProvider
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Prüft nur Logik und Einstellungen; kein MediaStore, kein Player, keine Oberfläche. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusicLibraryTest {
    private fun t(
        title: String, artist: String = "A", album: String = "X", no: Int = 0,
        dur: Long = 60_000, added: Long = 0, folder: String = "Music/X/", uri: String = "content://m/$title",
    ) = MusicTrack(uri, title, artist, album, no, dur, added, 1L, folder, folder.trimEnd('/').substringAfterLast('/'))

    @Test fun cleanTagAndTrackNumber() {
        assertEquals("Unbekannt", MusicLogic.cleanTag("<unknown>", "Unbekannt"))
        assertEquals("Unbekannt", MusicLogic.cleanTag("  ", "Unbekannt"))
        assertEquals("Unbekannt", MusicLogic.cleanTag(null, "Unbekannt"))
        assertEquals("Abba", MusicLogic.cleanTag(" Abba ", "Unbekannt"))
        assertEquals(5, MusicLogic.trackNumber(2005))
        assertEquals(7, MusicLogic.trackNumber(7))
        assertEquals(0, MusicLogic.trackNumber(-3))
    }

    @Test fun sortByKeyAndDirection() {
        val l = listOf(t("b", dur = 10, added = 3), t("A", dur = 30, added = 1), t("c", dur = 20, added = 2))
        assertEquals(listOf("A", "b", "c"), MusicLogic.sortTracks(l, MusicSort()).map { it.title })
        assertEquals(listOf("c", "b", "A"), MusicLogic.sortTracks(l, MusicSort(ascending = false)).map { it.title })
        assertEquals(listOf("A", "c", "b"), MusicLogic.sortTracks(l, MusicSort(MusicSortKey.DATE)).map { it.title })
        assertEquals(listOf("b", "c", "A"), MusicLogic.sortTracks(l, MusicSort(MusicSortKey.DURATION)).map { it.title })
    }

    @Test fun sortByAlbumUsesTrackNumber() {
        val l = listOf(t("z", album = "B", no = 1), t("y", album = "A", no = 2), t("x", album = "A", no = 1))
        assertEquals(listOf("x", "y", "z"), MusicLogic.sortTracks(l, MusicSort(MusicSortKey.ALBUM)).map { it.title })
    }

    @Test fun filterNeedsAllWordsInTitleArtistOrAlbum() {
        val l = listOf(t("Hello", artist = "Adele", album = "25"), t("Skyfall", artist = "Adele", album = "Bond"))
        assertEquals(2, MusicLogic.filter(l, "  ").size)
        assertEquals(listOf("Hello"), MusicLogic.filter(l, "adele 25").map { it.title })
        assertEquals(listOf("Skyfall"), MusicLogic.filter(l, "SKY").map { it.title })
        assertTrue(MusicLogic.filter(l, "nope").isEmpty())
    }

    @Test fun albumsAreOrderedByTrackAndLabelVariousArtists() {
        val l = listOf(
            t("two", artist = "P", album = "alb", no = 2), t("one", artist = "Q", album = "Alb", no = 1),
            t("solo", artist = "R", album = "Zed", no = 1),
        )
        val g = MusicLogic.albums(l)
        assertEquals(listOf("Alb", "Zed"), g.map { it.title })
        assertEquals(listOf("one", "two"), g[0].tracks.map { it.title })
        assertEquals(MusicLogic.VARIOUS_ARTISTS, g[0].subtitle)
        assertEquals("R", g[1].subtitle)
    }

    @Test fun artistsAndFolders() {
        val l = listOf(
            t("a1", artist = "Bob", album = "B1", folder = "Music/Rock/"),
            t("a2", artist = "bob", album = "B2", folder = "Music/Rock/"),
            t("c1", artist = "Al", album = "C", folder = "Music/Pop/"),
        )
        val a = MusicLogic.artists(l)
        assertEquals(listOf("Al", "Bob"), a.map { it.title })
        assertEquals("2 Alben", a[1].subtitle)
        val f = MusicLogic.folders(l)
        assertEquals(listOf("Pop", "Rock"), f.map { it.title })
        assertEquals(2, f[1].tracks.size)
    }

    @Test fun countLine() {
        assertEquals("1 Titel · 1:00", MusicLogic.countLine(listOf(t("a"))))
        assertEquals("2 Titel · 2:00", MusicLogic.countLine(listOf(t("a"), t("b"))))
        assertEquals("1 Titel", MusicLogic.countLine(listOf(t("a", dur = 0))))
        assertEquals("0 Titel", MusicLogic.countLine(emptyList()))
    }

    @Test fun trackSubtitleDoesNotRepeat() {
        assertEquals("A · X", MusicLogic.trackSubtitle(t("a")))
        assertEquals("Same", MusicLogic.trackSubtitle(t("a", artist = "Same", album = "Same")))
    }

    @Test fun playRequestWithoutShuffleKeepsOrderAndClampsIndex() {
        val l = listOf(t("a"), t("b"), t("c"))
        assertEquals(l to 1, MusicLogic.playRequest(l, 1, false))
        assertEquals(l to 2, MusicLogic.playRequest(l, 99, false))
        assertEquals(l to 0, MusicLogic.playRequest(l, -4, false))
        assertNull(MusicLogic.playRequest(emptyList(), 0, true))
    }

    @Test fun playRequestShuffleStartsWithTappedAndKeepsAllTracks() {
        val l = (1..20).map { t("t$it") }
        val (list, idx) = MusicLogic.playRequest(l, 7, true, Random(42))!!
        assertEquals(0, idx)
        assertEquals("t8", list[0].title)
        assertEquals(l.map { it.uri }.toSet(), list.map { it.uri }.toSet())
        assertEquals(20, list.size)
        assertNotEquals(l.filterIndexed { n, _ -> n != 7 }, list.drop(1))
    }

    @Test fun startViewAutoDependsOnRecents() {
        assertEquals(MusicView.RECENT, MusicLogic.startView(MusicStartView.AUTO, true))
        assertEquals(MusicView.TRACKS, MusicLogic.startView(MusicStartView.AUTO, false))
        assertEquals(MusicView.ALBUMS, MusicLogic.startView(MusicStartView.ALBUMS, false))
        assertEquals(MusicStartView.AUTO, MusicStartView.parse("kaputt"))
        assertEquals(MusicStartView.LISTS, MusicStartView.parse("LISTS"))
    }

    @Test fun resolvePathsCountsMissing() {
        val r = MusicLogic.resolvePaths(listOf("/a", "/b", "/c")) { it != "/b" }
        assertEquals(listOf("/a", "/c"), r.existing)
        assertEquals(1, r.missing)
    }

    @Test fun albumCountSingular() {
        assertEquals("1 Album", MusicLogic.albumCount(1))
        assertEquals("2 Alben", MusicLogic.albumCount(2))
        assertEquals("1 Album", MusicLogic.artists(listOf(t("a"), t("b"))).single().subtitle)
    }

    @Test fun missingTextSingularAndPlural() {
        assertEquals("1 Datei der Liste fehlt und wird übersprungen.", MusicLogic.missingText(1))
        assertEquals("3 Dateien der Liste fehlen und werden übersprungen.", MusicLogic.missingText(3))
    }

    @Test fun currentTrackIsNamedInWords() {
        assertEquals("A · X", MusicLogic.withState("A · X", null))
        assertEquals("Läuft gerade · A · X", MusicLogic.withState("A · X", true))
        assertEquals("Pausiert · A · X", MusicLogic.withState("A · X", false))
        assertEquals("Pausiert", MusicLogic.withState(null, false))
        assertEquals("", MusicLogic.withState(null, null))
    }

    @Test fun miniTitlePriority() {
        val known = mapOf("content://m/x" to t("Bekannt", uri = "content://m/x"))
        assertEquals("Meta", MusicLogic.miniTitle(" Meta ", "content://m/x", known))
        assertEquals("Bekannt", MusicLogic.miniTitle(null, "content://m/x", known))
        assertEquals("song.mp3", MusicLogic.miniTitle("", "file:///m/song.mp3", known))
        assertEquals(MusicLogic.NOTHING_PLAYING, MusicLogic.miniTitle(null, null, known))
    }

    @Test fun miniProgressAndSpokenText() {
        assertEquals(0f, MusicLogic.progress(5, 0), 0f)
        assertEquals(0.5f, MusicLogic.progress(30_000, 60_000), 0.001f)
        assertEquals(1f, MusicLogic.progress(90_000, 60_000), 0f)
        assertEquals(0f, MusicLogic.progress(-5, 60_000), 0f)
        assertEquals("Lied, Band, spielt, 0:30 von 1:00", MusicLogic.miniSpoken("Lied", "Band", true, 30_000, 60_000))
        assertEquals("Lied, pausiert", MusicLogic.miniSpoken("Lied", null, false, 0, 0))
        assertEquals("Pause", MusicLogic.playLabel(true))
        assertEquals("Wiedergabe", MusicLogic.playLabel(false))
    }

    @Test fun sortEncodeDecode() {
        val s = MusicSort(MusicSortKey.DURATION, false)
        assertEquals(s, MusicSort.decode(s.encode()))
        assertEquals(MusicSort(), MusicSort.decode("müll"))
        assertEquals(MusicSort(), MusicSort.decode(null))
    }

    @Test fun searchResultsOnlyForNonBlankQuery() {
        assertTrue(MusicLogic.showsSearchResults("a"))
        assertTrue(!MusicLogic.showsSearchResults("   "))
    }

    @Test fun prefsRoundTrip() {
        val p = MusicPrefs(ApplicationProvider.getApplicationContext())
        assertEquals(MusicStartView.AUTO, p.startView)
        assertEquals(MusicSort(), p.sort)
        assertEquals(false, p.shuffle)
        p.startView = MusicStartView.ALBUMS
        p.sort = MusicSort(MusicSortKey.ARTIST, false)
        p.shuffle = true
        val q = MusicPrefs(ApplicationProvider.getApplicationContext())
        assertEquals(MusicStartView.ALBUMS, q.startView)
        assertEquals(MusicSort(MusicSortKey.ARTIST, false), q.sort)
        assertEquals(true, q.shuffle)
    }
}
