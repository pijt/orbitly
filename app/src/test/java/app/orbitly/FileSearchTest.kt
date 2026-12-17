package app.orbitly

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class FileSearchTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun f(name: String, size: Long = 10, mod: Long = 1000, dir: Boolean = false) =
        FileItem(name, "/x/$name", dir, size, mod)

    @Test fun teilstringOhneGrossKleinschreibung() {
        assertTrue(FileSearchLogic.matchesName("Urlaub.JPG", "urlaub"))
        assertFalse(FileSearchLogic.matchesName("Urlaub.JPG", "urlaub", caseSensitive = true))
    }

    @Test fun musterMitSternUndFragezeichen() {
        assertTrue(FileSearchLogic.matchesName("bild1.png", "*.png"))
        assertTrue(FileSearchLogic.matchesName("bild1.png", "bild?.png"))
        assertFalse(FileSearchLogic.matchesName("bild12.png", "bild?.png"))
        assertFalse(FileSearchLogic.matchesName("a.png.txt", "*.png"))
        assertTrue(FileSearchLogic.matchesName("a+b.txt", "a+*"))
    }

    @Test fun typErkennung() {
        assertEquals(SearchType.FOLDER, FileSearchLogic.typeOf("x.mp4", true))
        assertEquals(SearchType.VIDEO, FileSearchLogic.typeOf("x.MKV", false))
        assertEquals(SearchType.APK, FileSearchLogic.typeOf("app.apk", false))
        assertEquals(SearchType.DOCUMENT, FileSearchLogic.typeOf("a.pdf", false))
        assertEquals(SearchType.ALL, FileSearchLogic.typeOf("datei", false))
    }

    @Test fun groesseUndDatum() {
        val flt = SearchFilter(minSize = 5, maxSize = 20, modifiedAfter = 500, modifiedBefore = 1500)
        assertTrue(FileSearchLogic.matches(f("a"), flt))
        assertFalse(FileSearchLogic.matches(f("a", size = 4), flt))
        assertFalse(FileSearchLogic.matches(f("a", size = 21), flt))
        assertFalse(FileSearchLogic.matches(f("a", mod = 400), flt))
        assertFalse(FileSearchLogic.matches(f("a", mod = 1600), flt))
        assertFalse(FileSearchLogic.matches(f("d", dir = true), flt))
    }

    @Test fun typFilter() {
        val flt = SearchFilter(type = SearchType.IMAGE)
        assertTrue(FileSearchLogic.matches(f("a.png"), flt))
        assertFalse(FileSearchLogic.matches(f("a.mp3"), flt))
    }

    @Test fun rekursiveSucheUndAbbruch() {
        val root = tmp.root
        java.io.File(root, "sub/tief").mkdirs()
        java.io.File(root, "a.txt").writeText("1")
        java.io.File(root, "sub/b.txt").writeText("2")
        java.io.File(root, "sub/tief/c.txt").writeText("3")
        java.io.File(root, "sub/tief/d.png").writeText("4")
        val hits = FileSearch.searchBlocking(LocalFiles, root.absolutePath, SearchFilter(pattern = "*.txt"))
        assertEquals(setOf("a.txt", "b.txt", "c.txt"), hits.map { it.name }.toSet())
        var n = 0
        val cut = FileSearch.searchBlocking(LocalFiles, root.absolutePath, SearchFilter()) { ++n > 2 }
        assertTrue(cut.size <= 2)
    }

    @Test fun verzeichnisSymlinkWirdNichtBetreten() {
        val root = tmp.newFolder("lnk")
        java.io.File(root, "real").mkdirs()
        java.io.File(root, "real/x.txt").writeText("1")
        val link = java.io.File(root, "link").toPath()
        try { java.nio.file.Files.createSymbolicLink(link, java.io.File(root, "real").toPath()) }
        catch (e: Exception) { return } // Dateisystem ohne Symlinks
        val hits = FileSearch.searchBlocking(LocalFiles, root.absolutePath, SearchFilter(pattern = "x.txt"))
        assertEquals(1, hits.size)
    }
}
