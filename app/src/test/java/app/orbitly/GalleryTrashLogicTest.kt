package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Papierkorb-Ablauf und Löschbarkeit im Bildbetrachter (reine JVM-Tests). */
class GalleryTrashLogicTest {
    private val own = "app.orbitly.files"
    private val root = "/storage/emulated/0"
    private val volumes = listOf(root, "/storage/1234-ABCD")

    private fun path(scheme: String, authority: String?, vararg segments: String) = ViewerDeleteLogic.sharedPath(
        scheme = scheme, authority = authority, segments = segments.toList(),
        ownAuthority = own, externalRoot = root, volumes = volumes,
    )

    // --- Ablauf ---

    @Test fun grosseAuswahlWirdAufgeteiltUndVollstaendigBestaetigt() {
        var run = GalleryTrashLogic.begin(uris = (1..1200).map { "u$it" }, trash = true)
        assertEquals(listOf(500, 500, 200), run.open.map { it.size })
        while (run.open.isNotEmpty()) run = GalleryTrashLogic.confirmed(run)
        assertEquals(1200, run.done.size)
        assertEquals("1200 Dateien in den Papierkorb gelegt.", GalleryTrashLogic.resultText(run))
    }

    @Test fun ablehnenDerZweitenTeilanfrageBehaeltDenRest() {
        val start = GalleryTrashLogic.begin(uris = listOf("a", "b", "c"), trash = true, chunk = 2)
        val run = GalleryTrashLogic.stopped(run = GalleryTrashLogic.confirmed(start), cancelled = true)
        assertEquals(listOf("a", "b"), run.done)
        assertEquals(
            "2 Dateien in den Papierkorb gelegt. Löschen abgebrochen, 1 Datei bleibt erhalten.",
            GalleryTrashLogic.resultText(run),
        )
    }

    @Test fun nichtVerschobeneDateiGiltNichtAlsGeloescht() {
        val run = GalleryTrashLogic.confirmed(run = GalleryTrashLogic.begin(listOf("a", "b"), trash = true), wrong = setOf("b"))
        assertEquals(listOf("a"), run.done)
        assertEquals(1, run.failed)
    }

    @Test fun rueckgaengigBleibtNachAblehnungMoeglich() {
        val before = listOf("a", "b")
        val begin = GalleryTrashLogic.begin(before, trash = false)
        assertEquals(before, GalleryTrashLogic.undoAfter(run = GalleryTrashLogic.stopped(begin, cancelled = true), before = before))
        assertEquals(emptyList<String>(), GalleryTrashLogic.undoAfter(run = GalleryTrashLogic.confirmed(begin), before = before))
    }

    @Test fun abgelehntesLoeschenBehaeltDasVorigeRueckgaengig() {
        val run = GalleryTrashLogic.stopped(GalleryTrashLogic.begin(listOf("neu"), trash = true), cancelled = true)
        assertEquals(listOf("alt"), GalleryTrashLogic.undoAfter(run = run, before = listOf("alt")))
    }

    // --- Was ist löschbar? ---

    @Test fun medienspeicherNurMitEinzelnemEintrag() {
        fun media(vararg s: String) = ViewerDeleteLogic.isMediaItem(scheme = "content", authority = "media", segments = s.toList())
        assertTrue(media("external", "images", "media", "42"))
        assertTrue(media("external_primary", "images", "media", "42"))
        assertFalse(media("external", "images", "media"))
        assertFalse(media("picker", "0", "media", "42"))
        assertFalse(media("internal", "images", "media", "42"))
        assertFalse(ViewerDeleteLogic.isMediaItem(scheme = "content", authority = "fremd", segments = listOf("external", "images", "media", "42")))
    }

    @Test fun eigeneUrisWerdenZuPfaden() {
        assertEquals("$root/Pictures/a b.jpg", path("content", own, "external", "Pictures", "a b.jpg"))
        assertEquals("/storage/1234-ABCD/DCIM/x.jpg", path("content", own, "storage_volumes", "1234-ABCD", "DCIM", "x.jpg"))
        assertEquals("$root/x.jpg", path("file", null, "sdcard", "x.jpg"))
    }

    @Test fun fremdeUndInterneDateienSindNichtLoeschbar() {
        assertNull(path("content", "andere.app.files", "external", "a.jpg"))
        assertNull(path("content", own, "cache", "bild.jpg"))
        assertNull(path("content", own, "files", "geheim.jpg"))
        assertNull(path("file", null, "data", "data", "app.orbitly", "files", "x.jpg"))
        assertNull(path("content", own, "external", "..", "..", "..", "data", "x.jpg"))
        assertNull(path("https", "example.org", "a.jpg"))
    }

    @Test fun rueckfrageNenntNurBeiEndgueltigKeinZurueck() {
        val final = ViewerDeleteTarget.LocalFile(path = "$root/a.jpg", trashDir = null)
        val bin = ViewerDeleteTarget.LocalFile(path = "$root/a.jpg", trashDir = "$root/papierkorb")
        assertTrue(ViewerDeleteLogic.message(name = "a.jpg", target = final).contains("nicht rückgängig"))
        assertTrue(ViewerDeleteLogic.message(name = "a.jpg", target = ViewerDeleteTarget.Media(trash = false)).contains("nicht rückgängig"))
        assertFalse(ViewerDeleteLogic.message(name = "a.jpg", target = bin).contains("nicht rückgängig"))
        assertFalse(ViewerDeleteLogic.message(name = "a.jpg", target = ViewerDeleteTarget.Media(trash = true)).contains("nicht rückgängig"))
    }
}
