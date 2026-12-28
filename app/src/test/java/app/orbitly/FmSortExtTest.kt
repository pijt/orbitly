package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FmSortExtTest {
    private fun f(name: String, size: Long = 1, dir: Boolean = false) =
        FileItem(name = name, path = "/x/$name", isDir = dir, size = size, modified = 0)

    private fun names(l: List<FileItem>) = l.map { it.name }

    @Test fun gespeicherteWerteBleibenGueltig() {
        assertEquals(FmSortKey.NAME, FmPrefs.parseSortKey("NAME"))
        assertEquals(FmSortKey.ASPECT, FmPrefs.parseSortKey("ASPECT"))
        assertEquals(FmSortKey.BITRATE, FmPrefs.parseSortKey("BITRATE"))
        assertEquals(FmSortKey.NAME, FmPrefs.parseSortKey("gibt_es_nicht"))
    }

    @Test fun aehnlichkeitAbsteigendOhneWertAmEnde() {
        val data = FmSortData(scores = mapOf("/x/a" to 40, "/x/b" to 87, "/x/c" to 87))
        val r = FmLogic.sort(listOf(f("a"), f("d"), f("c"), f("b")), FmSort(FmSortKey.SIMILARITY, false), ext = data)
        assertEquals(listOf("c", "b", "a", "d"), names(r))
    }

    @Test fun aehnlichkeitText() {
        assertEquals("87 % ähnlich", FmSortExt.similarityText(87))
        assertNull(FmSortExt.similarityText(null))
    }

    @Test fun nameAehnlichGruppiertNormalisierteNamen() {
        val list = listOf(f("Urlaub (1).jpg"), f("zebra.jpg"), f("urlaub.png"), f("urlaub_copy.jpg"), f("apfel.txt"))
        val r = names(FmLogic.sort(list, FmSort(FmSortKey.NAME_SIMILAR, true)))
        assertEquals("apfel.txt", r[0])
        assertEquals("zebra.jpg", r[4])
        assertEquals(setOf("Urlaub (1).jpg", "urlaub.png", "urlaub_copy.jpg"), r.subList(1, 4).toSet())
        assertEquals("urlaub", FmSortExt.nameKey("Urlaub (1).jpg"))
    }

    @Test fun bitrateOhneWertAmEnde() {
        val data = FmSortData(meta = { p -> mapOf("/x/a" to 320, "/x/b" to 128)[p]?.let { FmMetaVals(bitrate = it) } })
        val asc = names(FmLogic.sort(listOf(f("a"), f("z"), f("b")), FmSort(FmSortKey.BITRATE, true), ext = data))
        assertEquals(listOf("b", "a", "z"), asc)
        val desc = names(FmLogic.sort(listOf(f("a"), f("z"), f("b")), FmSort(FmSortKey.BITRATE, false), ext = data))
        assertEquals(listOf("a", "b", "z"), desc)
    }

    @Test fun gleicheDateienZusammenGroesseDauerAufloesung() {
        val m = mapOf(
            "/x/v1" to FmMetaVals(durationMs = 5000, width = 1920, height = 1080),
            "/x/v2" to FmMetaVals(durationMs = 5000, width = 1280, height = 720),
            "/x/v3" to FmMetaVals(durationMs = 9000, width = 1920, height = 1080),
        )
        val list = listOf(
            f("v3", 100), f("klein", 10), f("v1", 100), f("v2", 100), f("ohne", 100),
        )
        val r = names(FmLogic.sort(list, FmSort(FmSortKey.DUP_NEIGHBOR, true), ext = FmSortData(meta = { m[it] })))
        // Größe 10 zuerst; dann gleiche Größe: Dauer 5000 (720p vor 1080p), 9000, ohne Dauer zuletzt
        assertEquals(listOf("klein", "v2", "v1", "v3", "ohne"), r)
    }

    @Test fun pruefsummeGleicheNebeneinanderUnbekannteAmEnde() {
        val h = mapOf("/x/a" to "bb", "/x/b" to "aa", "/x/c" to "bb", "/x/d" to "aa")
        val r = names(FmLogic.sort(listOf(f("a"), f("b"), f("c"), f("e"), f("d")), FmSort(FmSortKey.CHECKSUM, true), ext = FmSortData(checksums = h)))
        assertEquals(listOf("b", "d", "a", "c", "e"), r)
    }

    @Test fun ordnerBleibenZuerst() {
        val r = names(FmLogic.sort(listOf(f("a"), f("ordner", dir = true)), FmSort(FmSortKey.BITRATE, true)))
        assertEquals("ordner", r[0])
    }

    @Test fun nurGleichGrosseDateienFuerPruefsumme() {
        val l = listOf(f("a", 5), f("b", 5), f("c", 7), f("d", 5, dir = true))
        assertEquals(setOf("/x/a", "/x/b"), FmSortExt.sameSizePaths(l).toSet())
    }

    @Test fun referenzNurBeiGenauEinerDatei() {
        val l = listOf(f("a"), f("b"), f("ordner", dir = true))
        assertEquals("/x/a", FmSortExt.referenceOf(setOf("/x/a"), l))
        assertNull(FmSortExt.referenceOf(emptySet(), l))
        assertNull(FmSortExt.referenceOf(setOf("/x/a", "/x/b"), l))
        assertNull(FmSortExt.referenceOf(setOf("/x/ordner"), l))
        assertEquals("Bitte erst genau eine Datei auswählen (lange darauf tippen)", FmSortExt.NEED_ONE_FILE)
    }

    @Test fun standardsortierOhneAehnlichkeitUndPruefsumme() {
        assertFalse(FmSortExt.usableAsDefault(FmSortKey.SIMILARITY))
        assertFalse(FmSortExt.usableAsDefault(FmSortKey.CHECKSUM))
        assertTrue(FmSortExt.usableAsDefault(FmSortKey.BITRATE))
    }

    @Test fun pruefsummeBerechnetUndBrichtAb() {
        val d = java.nio.file.Files.createTempDirectory("fmext").toFile()
        val a = java.io.File(d, "a").apply { writeText("gleich") }
        val b = java.io.File(d, "b").apply { writeText("gleich") }
        val c = java.io.File(d, "c").apply { writeText("anders") }
        val r = FmSortExt.checksums(listOf(a.path, b.path, c.path))
        assertEquals(r[a.path], r[b.path])
        assertTrue(r[a.path] != r[c.path])
        assertEquals(64, r[a.path]!!.length)
        assertTrue(FmSortExt.checksums(listOf(a.path), isCancelled = { true }).isEmpty())
        d.deleteRecursively()
    }

    @Test fun textformate() {
        assertEquals("3 von 10 Dateien bewertet", FmSortExt.evaluatedText(3, 10))
        assertEquals("Sortiert: Dauer (12 Dateien)", FmSortExt.sortedText(FmSortKey.DURATION, 12))
        assertEquals("Sortiert: Dauer (1 Datei)", FmSortExt.sortedText(FmSortKey.DURATION, 1))
        assertEquals(0.5f, FmSortExt.fraction(5, 10), 0.001f)
        assertEquals(0f, FmSortExt.fraction(0, 0), 0f)
    }

    @Test fun drosselung() {
        val t = FmThrottle(300, 50)
        assertTrue(t.shouldEmit(1, 1000, 0))      // erster Aufruf
        assertFalse(t.shouldEmit(2, 1000, 10))
        assertFalse(t.shouldEmit(30, 1000, 100))
        assertTrue(t.shouldEmit(51, 1000, 120))   // 50 Dateien seit letzter Ausgabe
        assertFalse(t.shouldEmit(52, 1000, 130))
        assertTrue(t.shouldEmit(53, 1000, 500))   // 300 ms vergangen
        assertTrue(t.shouldEmit(1000, 1000, 501)) // Abschluss immer
    }
}
