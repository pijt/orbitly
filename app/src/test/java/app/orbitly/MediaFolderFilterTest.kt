package app.orbitly

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaFolderFilterTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun e(title: String, key: String, path: String = "") =
        MediaEntry("u/$title/$key", title, key, key.trimEnd('/').substringAfterLast('/'), 0, 0, 0, true, dataPath = path)

    @Test fun normalizeKey() {
        assertEquals("Movies/Urlaub/", MediaFolderFilter.normalizeKey("/Movies//Urlaub"))
        assertEquals("", MediaFolderFilter.normalizeKey(" / "))
    }

    @Test fun matchesUnterordnerUndGrossKlein() {
        assertTrue(MediaFolderFilter.matches("movies", "Movies/Urlaub/"))
        assertFalse(MediaFolderFilter.matches("Movie", "Movies/"))
        assertFalse(MediaFolderFilter.matches("", "Movies/"))
    }

    @Test fun includesBegrenzenExcludesGewinnt() {
        val l = listOf(e("a", "Movies/"), e("b", "Movies/Privat/"), e("c", "Music/"))
        val cfg = FolderFilterConfig(includes = listOf("Movies/"), excludes = listOf("Movies/Privat"))
        assertEquals(listOf("a"), MediaFolderFilter.apply(l, cfg).map { it.title })
        assertEquals(3, MediaFolderFilter.apply(l, FolderFilterConfig()).size)
    }

    @Test fun versteckteNurMitSchalter() {
        val l = listOf(e("a", "Movies/"), e("b", "Movies/.geheim/"), e(".c", "Movies/"))
        assertEquals(listOf("a"), MediaFolderFilter.apply(l, FolderFilterConfig()).map { it.title })
        assertEquals(3, MediaFolderFilter.apply(l, FolderFilterConfig(showHidden = true)).size)
    }

    @Test fun addRemoveUndListenFormat() {
        var l = MediaFolderFilter.add(emptyList(), "/Movies")
        l = MediaFolderFilter.add(l, "movies/")
        l = MediaFolderFilter.add(l, " ")
        assertEquals(listOf("Movies/"), l)
        assertEquals(l, MediaFolderFilter.decodeList(MediaFolderFilter.encodeList(l)))
        assertTrue(MediaFolderFilter.remove(l, "MOVIES/").isEmpty())
    }

    @Test fun schluesselAusDokumentIdUndPfad() {
        assertEquals("Movies/Urlaub/", MediaFolderFilter.keyFromDocumentId("primary:Movies/Urlaub"))
        assertNull(MediaFolderFilter.keyFromDocumentId("primary:"))
        val roots = listOf("/storage/emulated/0", "/storage/AAAA-BBBB")
        assertEquals("Filme/", MediaFolderFilter.keyFromPath("/storage/AAAA-BBBB/Filme", roots))
        assertNull(MediaFolderFilter.keyFromPath("/storage/AAAA-BBBB", roots))
        assertNull(MediaFolderFilter.keyFromPath("/x/y", roots))
    }

    @Test fun ordnerAbspielenBehaeltReihenfolge() {
        val items = listOf("b", "a").map { MediaItemView(e(it, "M/"), false, 0f) }
        assertEquals(listOf("b", "a"), MediaFolderFilter.folderPlayAll(MediaFolder("M/", "M", items)).map { it.title })
    }

    private fun tree(): File {
        val r = tmp.newFolder()
        File(r, "Movies").mkdirs(); File(r, "Movies/a.mp4").writeText("x")
        File(r, "Movies/.versteckt").mkdirs(); File(r, "Movies/.versteckt/h.mp4").writeText("x")
        File(r, "Movies/.dot.mp3").writeText("x")
        File(r, "Nom").mkdirs(); File(r, "Nom/.nomedia").writeText(""); File(r, "Nom/n.mkv").writeText("x")
        File(r, "Android/data").mkdirs(); File(r, "Android/data/z.mp4").writeText("x")
        File(r, "Movies/text.txt").writeText("x")
        return r
    }

    private fun names(cfg: FolderFilterConfig) =
        MediaFolderScan.scan(tree(), cfg) { it.absolutePath }.map { it.title }.sorted()

    @Test fun scanStandardUeberspringtAllesSpezielle() {
        assertEquals(listOf("a.mp4"), names(FolderFilterConfig()))
    }

    @Test fun scanVersteckteUndNomedia() {
        assertEquals(listOf(".dot.mp3", "a.mp4", "h.mp4"), names(FolderFilterConfig(showHidden = true)))
        assertEquals(listOf("a.mp4", "n.mkv"), names(FolderFilterConfig(ignoreNomedia = true)))
    }

    @Test fun scanBeachtetExcludesUndSchluessel() {
        val r = tree()
        val all = MediaFolderScan.scan(r, FolderFilterConfig(showHidden = true, excludes = listOf("Movies/.versteckt"))) { it.absolutePath }
        assertEquals(listOf(".dot.mp3", "a.mp4"), all.map { it.title }.sorted())
        assertEquals("Movies/", all.first().folderKey)
        val inc = MediaFolderScan.scan(r, FolderFilterConfig(ignoreNomedia = true, includes = listOf("Nom"))) { it.absolutePath }
        assertEquals(listOf("n.mkv"), inc.map { it.title })
    }

    @Test fun mergeOhneDuplikate() {
        val base = listOf(e("a", "M/", "/p/a.mp4"))
        val m = MediaFolderScan.merge(base, listOf(e("a", "M/", "/p/a.mp4"), e("b", "M/", "/p/b.mp4")))
        assertEquals(listOf("a", "b"), m.map { it.title })
    }
}
