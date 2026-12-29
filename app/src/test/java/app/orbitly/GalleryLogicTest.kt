package app.orbitly

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reine JVM-Tests der Galerie-Logik; keine Dateien, keine Android-Klassen. */
class GalleryLogicTest {
    private val utc = ZoneId.of("UTC")

    private fun img(name: String, key: String = "DCIM/Camera/", date: Long = 0L, size: Long = 100L) = GalleryItem(
        entry = MediaEntry(
            uri = "content://img/$key$name", title = name, folderKey = key,
            folderName = key.trimEnd('/').substringAfterLast('/'),
            durationMs = 0L, dateAddedSec = date, sizeBytes = size, isVideo = false,
        ),
        isImage = true,
    )

    private fun vid(name: String, key: String = "DCIM/Camera/", date: Long = 0L, durationMs: Long = 1000L) = GalleryItem(
        entry = MediaEntry(
            uri = "content://vid/$key$name", title = name, folderKey = key,
            folderName = key.trimEnd('/').substringAfterLast('/'),
            durationMs = durationMs, dateAddedSec = date, sizeBytes = 500L, isVideo = true,
        ),
        isImage = false,
    )

    private fun names(list: List<GalleryItem>) = list.map { item -> item.name }

    // --- Sortierung ---

    @Test fun standardSortierungNeuesteZuerst() {
        val list = listOf(img("a", date = 10), img("b", date = 30), img("c", date = 20))
        assertEquals(listOf("b", "c", "a"), names(GalleryLogic.sortItems(items = list, sort = GalleryLogic.DEFAULT_SORT)))
    }

    @Test fun nameSortierungIgnoriertGrossKlein() {
        val list = listOf(img("b.jpg"), img("A.jpg"), img("c.jpg"))
        val sorted = GalleryLogic.sortItems(items = list, sort = MediaSort(MediaSortKey.NAME, ascending = true))
        assertEquals(listOf("A.jpg", "b.jpg", "c.jpg"), names(sorted))
    }

    @Test fun groesseAbsteigend() {
        val list = listOf(img("a", size = 5), img("b", size = 50), img("c", size = 20))
        val sorted = GalleryLogic.sortItems(items = list, sort = MediaSort(MediaSortKey.SIZE, ascending = false))
        assertEquals(listOf("b", "c", "a"), names(sorted))
    }

    @Test fun klickAufGleichenSchluesselKehrtRichtungUm() {
        val start = GalleryLogic.DEFAULT_SORT
        assertEquals(MediaSort(MediaSortKey.DATE, ascending = true), GalleryLogic.pickSort(current = start, key = MediaSortKey.DATE))
    }

    @Test fun andererSchluesselStartetMitUeblicherRichtung() {
        val start = GalleryLogic.DEFAULT_SORT
        assertEquals(MediaSort(MediaSortKey.NAME, ascending = true), GalleryLogic.pickSort(current = start, key = MediaSortKey.NAME))
        assertEquals(MediaSort(MediaSortKey.SIZE, ascending = false), GalleryLogic.pickSort(current = start, key = MediaSortKey.SIZE))
    }

    @Test fun sortTexte() {
        assertEquals("Datum, neueste zuerst", GalleryLogic.sortLabel(GalleryLogic.DEFAULT_SORT))
        assertEquals("Name, A–Z", GalleryLogic.sortLabel(MediaSort(MediaSortKey.NAME, ascending = true)))
        assertEquals("Größe, größte zuerst", GalleryLogic.sortLabel(MediaSort(MediaSortKey.SIZE, ascending = false)))
    }

    // --- Alben ---

    @Test fun albenNachNeuestemMediumSortiertMedienImAlbumAuchSortiert() {
        val list = listOf(
            img("i1", key = "DCIM/Camera/", date = 10),
            vid("v1", key = "DCIM/Camera/", date = 50),
            img("i2", key = "Pictures/Shots/", date = 30),
        )
        val albums = GalleryLogic.albums(items = list, sort = GalleryLogic.DEFAULT_SORT)
        assertEquals(listOf("Camera", "Shots"), albums.map { album -> album.name })
        assertEquals(listOf("v1", "i1"), names(albums[0].items))
        assertEquals("v1", albums[0].cover.name)
        assertEquals(1, albums[0].imageCount)
        assertEquals(1, albums[0].videoCount)
    }

    @Test fun albenNachNameAbsteigend() {
        val list = listOf(img("i1", key = "DCIM/Camera/"), img("i2", key = "Pictures/Shots/"))
        val albums = GalleryLogic.albums(items = list, sort = MediaSort(MediaSortKey.NAME, ascending = false))
        assertEquals(listOf("Shots", "Camera"), albums.map { album -> album.name })
    }

    @Test fun albumOhneOrdnernameBekommtErsatzname() {
        val item = GalleryItem(MediaEntry("content://x", "a.jpg", "", "", 0, 0, 1, false), isImage = true)
        assertEquals("Ohne Ordner", GalleryLogic.albums(items = listOf(item), sort = GalleryLogic.DEFAULT_SORT)[0].name)
    }

    @Test fun albumBeschreibungFuerTalkBack() {
        val album = GalleryLogic.albums(
            items = listOf(img("i1"), vid("v1")),
            sort = GalleryLogic.DEFAULT_SORT,
        )[0]
        assertEquals("Album Camera, 1 Bild, 1 Video", GalleryLogic.albumDescription(album))
    }

    // --- Ansichten ---

    @Test fun zuletztIstBegrenztUndNeuesteZuerst() {
        val list = (1..70).map { n -> img("f$n", date = n.toLong()) }
        val recent = GalleryLogic.recent(list)
        assertEquals(GalleryLogic.RECENT_MAX, recent.size)
        assertEquals("f70", recent.first().name)
        assertEquals("f11", recent.last().name)
    }

    @Test fun itemsForAlbumAlleUndZuletzt() {
        val list = listOf(img("a", key = "A/", date = 1), img("b", key = "B/", date = 2))
        assertEquals(listOf("a"), names(GalleryLogic.itemsFor(GalleryView.ALBUMS, list, GalleryLogic.DEFAULT_SORT, albumKey = "A/")))
        assertTrue(GalleryLogic.itemsFor(GalleryView.ALBUMS, list, GalleryLogic.DEFAULT_SORT, albumKey = "gibt-es-nicht/").isEmpty())
        assertEquals(listOf("b", "a"), names(GalleryLogic.itemsFor(GalleryView.ALL, list, GalleryLogic.DEFAULT_SORT)))
        assertEquals(listOf("b", "a"), names(GalleryLogic.itemsFor(GalleryView.RECENT, list, MediaSort(MediaSortKey.NAME))))
    }

    // --- Viewer-/Player-Listen ---

    @Test fun viewerBekommtNurBilderInReihenfolgeDerAnsicht() {
        val a = img("a"); val v = vid("v"); val b = img("b"); val c = img("c")
        val (list, index) = GalleryLogic.viewerSiblings(visible = listOf(a, v, b, c), tapped = b)
        assertEquals(listOf(a.uri, b.uri, c.uri), list)
        assertEquals(1, index)
    }

    @Test fun viewerOhneTreffer() {
        val a = img("a")
        val other = img("x")
        val (list, index) = GalleryLogic.viewerSiblings(visible = listOf(a), tapped = other)
        assertEquals(listOf(other.uri), list)
        assertEquals(0, index)
    }

    @Test fun viewerFensterBeiVielenBildern() {
        val all = (0 until 10).map { n -> img("p$n") }
        val mid = GalleryLogic.viewerSiblings(visible = all, tapped = all[5], max = 4)
        assertEquals(all.subList(3, 7).map { item -> item.uri }, mid.first)
        assertEquals(2, mid.second)
        val end = GalleryLogic.viewerSiblings(visible = all, tapped = all[9], max = 4)
        assertEquals(all.subList(6, 10).map { item -> item.uri }, end.first)
        assertEquals(3, end.second)
        val start = GalleryLogic.viewerSiblings(visible = all, tapped = all[0], max = 4)
        assertEquals(all.subList(0, 4).map { item -> item.uri }, start.first)
        assertEquals(0, start.second)
    }

    @Test fun playerBekommtNurVideos() {
        val a = img("a"); val v1 = vid("v1"); val v2 = vid("v2")
        val (list, index) = GalleryLogic.playerList(visible = listOf(v1, a, v2), tapped = v2)
        assertEquals(listOf(v1.uri, v2.uri), list)
        assertEquals(1, index)
    }

    // --- Auswahl, Teilen, Löschen ---

    @Test fun auswahlUmschaltenAlleUndAufraeumen() {
        val a = img("a"); val b = img("b")
        var sel = GalleryLogic.toggle(selected = emptySet(), uri = a.uri)
        assertEquals(setOf(a.uri), sel)
        sel = GalleryLogic.toggle(selected = sel, uri = a.uri)
        assertTrue(sel.isEmpty())
        assertEquals(setOf(a.uri, b.uri), GalleryLogic.selectAll(listOf(a, b)))
        assertEquals(setOf(b.uri), GalleryLogic.pruneSelection(selected = setOf(a.uri, b.uri), items = listOf(b)))
    }

    @Test fun mimeBeimTeilen() {
        assertEquals("image/*", GalleryLogic.shareMime(listOf(img("a"), img("b"))))
        assertEquals("video/*", GalleryLogic.shareMime(listOf(vid("v"))))
        assertEquals("*/*", GalleryLogic.shareMime(listOf(img("a"), vid("v"))))
        assertEquals("*/*", GalleryLogic.shareMime(emptyList()))
    }

    @Test fun loeschenRueckfrageTexte() {
        assertEquals("1 Datei löschen?", GalleryLogic.deleteTitle(1))
        assertEquals("4 Dateien löschen?", GalleryLogic.deleteTitle(4))
        assertEquals(
            "a, b, c und 1 weitere werden vom Gerät gelöscht. Das lässt sich nicht rückgängig machen.",
            GalleryLogic.deleteMessage(items = listOf(img("a"), img("b"), img("c"), img("d")), trash = false),
        )
        assertEquals(
            "a wird vom Gerät gelöscht. Das lässt sich nicht rückgängig machen.",
            GalleryLogic.deleteMessage(items = listOf(img("a")), trash = false),
        )
    }

    /** „Nicht rückgängig“ darf nur dastehen, wenn es stimmt. */
    @Test fun rueckfrageMitPapierkorbBehauptetKeinEndgueltigesLoeschen() {
        for (n in listOf(1, 2, 5)) {
            val text = GalleryLogic.deleteMessage(items = (1..n).map { img("b$it") }, trash = true)
            assertFalse(text, text.contains("nicht rückgängig"))
            assertTrue(text, text.contains("Papierkorb") && text.contains("„Rückgängig“"))
        }
    }

    @Test fun rueckmeldungPapierkorbUndWiederherstellen() {
        assertEquals("2 Dateien in den Papierkorb gelegt.", GalleryLogic.deleteResult(deleted = 2, failed = 0, trash = true))
        assertEquals("1 Datei wiederhergestellt.", GalleryLogic.restoreResult(restored = 1, failed = 0))
        assertEquals(
            "Wiederherstellen abgebrochen, 2 Dateien bleiben im Papierkorb.",
            GalleryLogic.restoreResult(restored = 0, failed = 2, cancelled = true),
        )
        assertEquals(
            "1 Datei wiederhergestellt. 1 Datei konnte nicht wiederhergestellt werden.",
            GalleryLogic.restoreResult(restored = 1, failed = 1),
        )
    }

    @Test fun loeschenRueckmeldung() {
        assertEquals("1 Datei gelöscht.", GalleryLogic.deleteResult(deleted = 1, failed = 0))
        assertEquals(
            "2 Dateien gelöscht. 1 Datei konnte nicht gelöscht werden. Versuche es im Dateimanager.",
            GalleryLogic.deleteResult(deleted = 2, failed = 1),
        )
        assertEquals("Löschen abgebrochen, 1 Datei bleibt erhalten.", GalleryLogic.deleteResult(deleted = 0, failed = 1, cancelled = true))
        assertEquals("Löschen abgebrochen, 3 Dateien bleiben erhalten.", GalleryLogic.deleteResult(deleted = 0, failed = 3, cancelled = true))
    }

    @Test fun leerHinweisNenntNaechstenSchritt() {
        assertEquals("", GalleryLogic.emptyHint(inAlbum = false, filterActive = true, partialAccess = false))
        assertTrue(GalleryLogic.emptyHint(inAlbum = true, filterActive = false, partialAccess = false).contains("Zurück"))
        assertTrue(GalleryLogic.emptyHint(inAlbum = false, filterActive = false, partialAccess = true).contains("Mehr freigeben"))
    }

    // --- Texte ---

    @Test fun zaehlTexte() {
        assertEquals("1 Bild", GalleryLogic.countLabel(images = 1, videos = 0))
        assertEquals("3 Bilder, 1 Video", GalleryLogic.countLabel(images = 3, videos = 1))
        assertEquals("2 Videos", GalleryLogic.countLabel(images = 0, videos = 2))
        assertEquals("", GalleryLogic.countLabel(images = 0, videos = 0))
        assertEquals("1 ausgewählt", GalleryLogic.selectionTitle(1))
        assertEquals("5 ausgewählt", GalleryLogic.selectionTitle(5))
    }

    @Test fun datumUndKachelBeschreibung() {
        assertEquals("", GalleryLogic.dateLabel(epochSec = 0, zone = utc))
        assertEquals("3. Mai 2025", GalleryLogic.dateLabel(epochSec = 1746273600L, zone = utc))
        val video = vid("Urlaub.mp4", date = 1746273600L, durationMs = 65_000L)
        assertEquals("Video, Urlaub.mp4, Dauer 1:05, 3. Mai 2025", GalleryLogic.itemDescription(item = video, zone = utc))
        assertEquals("Bild, a.jpg", GalleryLogic.itemDescription(item = img("a.jpg"), zone = utc))
    }

    @Test fun leerTexte() {
        assertTrue(GalleryLogic.emptyText(view = GalleryView.ALL, inAlbum = false, filterActive = true).contains("Ordner-Filter"))
        assertEquals("Dieses Album ist leer.", GalleryLogic.emptyText(view = GalleryView.ALBUMS, inAlbum = true, filterActive = false))
        assertEquals("Noch keine Bilder oder Videos.", GalleryLogic.emptyText(view = GalleryView.RECENT, inAlbum = false, filterActive = false))
        assertEquals("Keine Bilder oder Videos gefunden.", GalleryLogic.emptyText(view = GalleryView.ALL, inAlbum = false, filterActive = false))
    }

    // --- Ordner-Filter / Versteckte ---

    @Test fun ausschliessenEntferntOrdnerUnterordnerEingeschlossen() {
        val list = listOf(img("a", key = "DCIM/Camera/"), img("b", key = "DCIM/Camera/Alt/"), img("c", key = "Pictures/"))
        val cfg = FolderFilterConfig(excludes = listOf("DCIM/Camera/"))
        assertEquals(listOf("c"), names(GalleryLogic.applyFilter(items = list, cfg = cfg)))
    }

    @Test fun versteckteOrdnerNurMitOption() {
        val list = listOf(img("a", key = "Pictures/"), img("b", key = ".thumbnails/"))
        assertEquals(listOf("a"), names(GalleryLogic.applyFilter(items = list, cfg = FolderFilterConfig())))
        assertEquals(listOf("a", "b"), names(GalleryLogic.applyFilter(items = list, cfg = FolderFilterConfig(showHidden = true))))
    }

    @Test fun filterAktivNurBeiEinbeziehenOderAusschliessen() {
        assertFalse(GalleryLogic.filterActive(FolderFilterConfig(showHidden = true)))
        assertTrue(GalleryLogic.filterActive(FolderFilterConfig(includes = listOf("A/"))))
        assertTrue(GalleryLogic.filterActive(FolderFilterConfig(excludes = listOf("A/"))))
    }

    // --- Startoptionen ---

    @Test fun startAnsichtNurAlbenOderAlle() {
        assertEquals(GalleryView.ALBUMS, GalleryPrefsCodec.decodeStartView(null))
        assertEquals(GalleryView.ALL, GalleryPrefsCodec.decodeStartView("ALL"))
        assertEquals(GalleryView.ALBUMS, GalleryPrefsCodec.decodeStartView("RECENT"))
        assertEquals(GalleryView.ALBUMS, GalleryPrefsCodec.decodeStartView("quatsch"))
    }

    @Test fun gespeicherteSortierungMitStandardFallback() {
        assertEquals(GalleryLogic.DEFAULT_SORT, GalleryPrefsCodec.decodeSort(null))
        assertEquals(MediaSort(MediaSortKey.SIZE, ascending = true), GalleryPrefsCodec.decodeSort("SIZE:A"))
        assertEquals(MediaSort(MediaSortKey.NAME, ascending = false), GalleryPrefsCodec.decodeSort("NAME:D"))
        assertEquals(GalleryLogic.DEFAULT_SORT, GalleryPrefsCodec.decodeSort("DURATION:A"))
        assertEquals(GalleryLogic.DEFAULT_SORT, GalleryPrefsCodec.decodeSort("quatsch"))
    }
}
