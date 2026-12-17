package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test

class FmLogicTest {
    private fun f(name: String, size: Long = 0, mod: Long = 0) = FileItem(name, "/x/$name", false, size, mod)
    private fun d(name: String, mod: Long = 0) = FileItem(name, "/x/$name", true, 0, mod)
    private fun names(l: List<FileItem>) = l.map { it.name }

    private val data = listOf(f("b.txt", 5, 30), d("Zeta", 10), f("A.mp3", 50, 10), d("alpha", 20), f("c.apk", 1, 20))

    @Test fun nameAscFoldersFirst() =
        assertEquals(listOf("alpha", "Zeta", "A.mp3", "b.txt", "c.apk"), names(FmLogic.sort(data, FmSort(FmSortKey.NAME, true))))

    @Test fun nameDescFoldersStillFirst() =
        assertEquals(listOf("Zeta", "alpha", "c.apk", "b.txt", "A.mp3"), names(FmLogic.sort(data, FmSort(FmSortKey.NAME, false))))

    @Test fun dateAsc() =
        assertEquals(listOf("Zeta", "alpha", "A.mp3", "c.apk", "b.txt"), names(FmLogic.sort(data, FmSort(FmSortKey.DATE, true))))

    @Test fun sizeDesc() =
        assertEquals(listOf("Zeta", "alpha", "A.mp3", "b.txt", "c.apk"), names(FmLogic.sort(data, FmSort(FmSortKey.SIZE, false))))

    @Test fun typeAscGroupsByType() =
        assertEquals(listOf("alpha", "Zeta", "A.mp3", "b.txt", "c.apk"), names(FmLogic.sort(data, FmSort(FmSortKey.TYPE, true))))

    @Test fun typeGroupsMixed() {
        val l = listOf(f("z.zip"), f("a.pdf"), f("b.jpg"), f("c.mp4"), f("d.xyz"))
        assertEquals(listOf("b.jpg", "c.mp4", "a.pdf", "z.zip", "d.xyz"), names(FmLogic.sort(l, FmSort(FmSortKey.TYPE, true))))
    }

    @Test fun extension() {
        assertEquals("", FmLogic.extension(".bashrc"))
        assertEquals("gz", FmLogic.extension("a.tar.GZ"))
        assertEquals("", FmLogic.extension("readme"))
    }

    @Test fun breadcrumbsInsideRoot() {
        val c = FmLogic.breadcrumbs("/storage/emulated/0", "/storage/emulated/0/DCIM/Camera/")
        assertEquals(listOf("Speicher", "DCIM", "Camera"), c.map { it.label })
        assertEquals("/storage/emulated/0/DCIM", c[1].path)
    }

    @Test fun breadcrumbsOutsideRoot() {
        val c = FmLogic.breadcrumbs("/storage/emulated/0", "/data/local")
        assertEquals(listOf("/", "data", "local"), c.map { it.label })
        assertEquals("/data", c[1].path)
    }

    @Test fun archiveErkennung() {
        assertEquals(true, FmLogic.isArchive("a.ZIP"))
        assertEquals(true, FmLogic.isArchive("b.tar.gz"))
        assertEquals(true, FmLogic.isArchive("c.tgz"))
        assertEquals(false, FmLogic.isArchive("d.txt"))
        assertEquals(false, FmLogic.isArchive("zip"))
    }

    private val dur = mapOf("/x/b.txt" to 0L, "/x/A.mp3" to 300_000L, "/x/c.apk" to 60_000L)
    private val metric: (FileItem) -> Long? = { if (it.path == "/x/b.txt") null else dur[it.path] }

    @Test fun durationAscNoValueLast() =
        assertEquals(listOf("alpha", "Zeta", "c.apk", "A.mp3", "b.txt"), names(FmLogic.sort(data, FmSort(FmSortKey.DURATION, true), metric)))

    @Test fun durationDescNoValueStillLast() =
        assertEquals(listOf("Zeta", "alpha", "A.mp3", "c.apk", "b.txt"), names(FmLogic.sort(data, FmSort(FmSortKey.DURATION, false), metric)))

    @Test fun resolutionUsesPixels() {
        val m: (FileItem) -> Long? = { if (it.name == "A.mp3") FmLogic.pixels(1920, 1080) else if (it.name == "c.apk") FmLogic.pixels(640, 480) else null }
        assertEquals(listOf("alpha", "Zeta", "c.apk", "A.mp3", "b.txt"), names(FmLogic.sort(data, FmSort(FmSortKey.RESOLUTION, true), m)))
    }

    @Test fun extensionSort() =
        assertEquals(listOf("alpha", "Zeta", "c.apk", "A.mp3", "b.txt"), names(FmLogic.sort(data, FmSort(FmSortKey.EXTENSION, true))))

    @Test fun formatDuration() {
        assertEquals("0:05", FmLogic.formatDuration(5_000))
        assertEquals("5:00", FmLogic.formatDuration(300_000))
        assertEquals("1:01:01", FmLogic.formatDuration(3_661_000))
    }

    @Test fun breadcrumbRootLabel() {
        val c = FmLogic.breadcrumbs("/storage/1234-ABCD", "/storage/1234-ABCD/Musik", "SD-Karte")
        assertEquals(listOf("SD-Karte", "Musik"), c.map { it.label })
        assertEquals("Speicher", FmLogic.breadcrumbs("/a", "/a")[0].label)
    }

    @Test fun selectionHelpers() {
        val all = listOf("a", "b", "c", "d", "e")
        assertEquals(setOf("a", "c", "e"), FmSelection.invert(all, setOf("b", "d")))
        assertEquals(setOf("b", "c", "d"), FmSelection.range(all, "d", "b"))
        assertEquals(emptySet<String>(), FmSelection.range(all, "x", "b"))
        assertEquals(setOf("a", "b", "c", "d", "e"), FmSelection.fillBetween(all, setOf("a", "c", "e")))
        assertEquals(setOf("b"), FmSelection.fillBetween(all, setOf("b")))
    }

    @Test fun infoLine() {
        val all = FmInfo.values().toSet()
        assertEquals("1:00  640x480  1 KB  01.01.2020  rw-", FmLogic.infoLine(all, "1 KB", "01.01.2020", "1:00", "640x480", "rw-"))
        assertEquals("1 KB", FmLogic.infoLine(setOf(FmInfo.SIZE), "1 KB", "d", "1:00"))
        assertEquals("d", FmLogic.infoLine(setOf(FmInfo.SIZE, FmInfo.DATE), null, "d"))
        assertEquals("3 Einträge", FmLogic.entryCountText(3))
        assertEquals("1 Eintrag", FmLogic.entryCountText(1))
        assertEquals("r-x", FmLogic.permText(true, false, true))
    }

    @Test fun prefsParsing() {
        assertEquals(setOf(FmInfo.SIZE, FmInfo.DATE, FmInfo.DURATION), FmPrefs.parseInfoFields(null))
        assertEquals(setOf(FmInfo.PERMS), FmPrefs.parseInfoFields("PERMS,quatsch"))
        assertEquals(FmSortKey.SIZE, FmPrefs.parseSortKey("SIZE"))
        assertEquals(FmSortKey.NAME, FmPrefs.parseSortKey(null))
        assertEquals(64, FmLogic.clampGridSize(10))
        assertEquals(160, FmLogic.clampGridSize(999))
    }
}
