package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaBrowseTest {
    private fun f(n: String, dir: Boolean = false, base: String = "/s/a") = FileItem(n, "$base/$n", dir, 0, 0)
    private val one = listOf(StorageRoot("Interner Speicher", "/storage/emulated/0", RootKind.INTERN))
    private val two = one + StorageRoot("SD-Karte", "/storage/AAAA-BBBB", RootKind.SD_KARTE)

    @Test fun listingSortiertUndFiltert() {
        val l = MediaBrowse.listing(listOf(f("b.mp3"), f("Zeta", true), f(".versteckt", true), f("a.MP4"), f("x.jpg"), f("n.txt"), f("alpha", true)))
        assertEquals(listOf(".versteckt", "alpha", "Zeta"), l.folders.map { it.name })
        assertEquals(listOf("a.MP4", "b.mp3"), l.media.map { it.name })
    }

    @Test fun listingOhneVersteckteBlendetPunktNamenAus() {
        val l = MediaBrowse.listing(listOf(f(".v", true), f("a", true), f(".h.mp3"), f("b.mp3")), showHidden = false)
        assertEquals(listOf("a"), l.folders.map { it.name })
        assertEquals(listOf("b.mp3"), l.media.map { it.name })
    }

    @Test fun ordnerMitMedienEndungIstKeineDatei() {
        assertTrue(MediaBrowse.listing(listOf(f("film.mp4", true))).media.isEmpty())
    }

    @Test fun breadcrumbsEinSpeicher() {
        val c = MediaBrowse.breadcrumbs("/storage/emulated/0/DCIM/.thumb", one)
        assertEquals(listOf("Interner Speicher", "DCIM", ".thumb"), c.map { it.label })
        assertEquals("/storage/emulated/0/DCIM", c[1].path)
    }

    @Test fun breadcrumbsMehrereSpeicherMitUebersicht() {
        assertEquals(listOf("Speicher"), MediaBrowse.breadcrumbs(null, two).map { it.label })
        val c = MediaBrowse.breadcrumbs("/storage/AAAA-BBBB/Filme", two)
        assertEquals(listOf("Speicher", "SD-Karte", "Filme"), c.map { it.label })
        assertNull(c[0].path)
    }

    @Test fun parentUndTop() {
        assertEquals("/storage/emulated/0/DCIM", MediaBrowse.parent("/storage/emulated/0/DCIM/x", one))
        assertNull(MediaBrowse.parent("/storage/emulated/0", one))
        assertTrue(MediaBrowse.isTop("/storage/emulated/0", one))
        assertNull(MediaBrowse.parent("/storage/AAAA-BBBB", two))
        assertTrue(!MediaBrowse.isTop("/storage/AAAA-BBBB", two))
        assertTrue(MediaBrowse.isTop(null, two))
    }

    @Test fun startPfad() {
        assertEquals("/storage/emulated/0", MediaBrowse.startPath(one))
        assertNull(MediaBrowse.startPath(two))
    }

    @Test fun playlistIndex() {
        val media = listOf(f("a.mp4"), f("b.mp3"), f("c.mkv"))
        val (list, idx) = MediaBrowse.playlist(media, media[2])
        assertEquals(3, list.size)
        assertEquals(2, idx)
        assertEquals(0, MediaBrowse.playlist(media, f("fremd.mp4")).second)
    }
}
