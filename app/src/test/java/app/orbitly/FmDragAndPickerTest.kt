package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FmDragAndPickerTest {
    private val rows = listOf(
        FmSelection.RowBounds(3, 0, 100),
        FmSelection.RowBounds(4, 100, 100),
        FmSelection.RowBounds(5, 200, 100),
    )

    @Test fun hitInsideRow() = assertEquals(4, FmSelection.hitIndex(rows, 150f))
    @Test fun hitRowBoundaryBelongsToNext() = assertEquals(4, FmSelection.hitIndex(rows, 100f))
    @Test fun hitAboveFirstClampsToFirst() = assertEquals(3, FmSelection.hitIndex(rows, -40f))
    @Test fun hitBelowLastClampsToLast() = assertEquals(5, FmSelection.hitIndex(rows, 999f))
    @Test fun hitNoRows() = assertNull(FmSelection.hitIndex(emptyList(), 10f))

    private val all = listOf("a", "b", "c", "d", "e")

    @Test fun dragDownSelectsRange() =
        assertEquals(setOf("b", "c", "d"), FmSelection.dragSelection(all, emptySet(), 1, 3))

    @Test fun dragUpSelectsRange() =
        assertEquals(setOf("b", "c", "d"), FmSelection.dragSelection(all, emptySet(), 3, 1))

    @Test fun dragKeepsBase() =
        assertEquals(setOf("a", "c", "d"), FmSelection.dragSelection(all, setOf("a"), 2, 3))

    @Test fun dragShrinkingRangeDropsRows() {
        val base = setOf("a")
        assertEquals(setOf("a", "c"), FmSelection.dragSelection(all, base, 2, 2))
    }

    @Test fun dragBadAnchorReturnsBase() =
        assertEquals(setOf("a"), FmSelection.dragSelection(all, setOf("a"), -1, 3))

    @Test fun dragCurrentIsClamped() =
        assertEquals(setOf("d", "e"), FmSelection.dragSelection(all, emptySet(), 3, 99))

    @Test fun autoscrollMiddleIsZero() = assertEquals(0f, FmSelection.autoscrollDelta(500f, 1000f, 100f, 20f), 0.001f)
    @Test fun autoscrollTopIsNegative() = assertEquals(-10f, FmSelection.autoscrollDelta(50f, 1000f, 100f, 20f), 0.001f)
    @Test fun autoscrollBottomIsPositive() = assertEquals(10f, FmSelection.autoscrollDelta(950f, 1000f, 100f, 20f), 0.001f)
    @Test fun autoscrollOutsideIsMaxStep() {
        assertEquals(-20f, FmSelection.autoscrollDelta(-30f, 1000f, 100f, 20f), 0.001f)
        assertEquals(20f, FmSelection.autoscrollDelta(1200f, 1000f, 100f, 20f), 0.001f)
    }
    @Test fun autoscrollWithoutViewportIsZero() = assertEquals(0f, FmSelection.autoscrollDelta(5f, 0f, 100f, 20f), 0.001f)

    @Test fun rowDescription() {
        assertEquals("Ordner, Fotos, 3 Einträge, ausgewählt", FmLogic.rowDescription("Fotos", true, "3 Einträge", true))
        assertEquals("Datei, a.txt", FmLogic.rowDescription("a.txt", false, "  ", false))
    }

    private fun d(n: String) = FileItem(n, "/x/$n", true, 0, 0)
    private fun f(n: String) = FileItem(n, "/x/$n", false, 1, 0)

    @Test fun foldersOnlyFiltersSortsAndHidesDotFolders() {
        val l = listOf(f("a.txt"), d("Zeta"), d(".cache"), d("alpha"))
        assertEquals(listOf("alpha", "Zeta"), FmFolderPickerLogic.foldersOnly(l).map { it.name })
        assertEquals(listOf(".cache", "alpha", "Zeta"), FmFolderPickerLogic.foldersOnly(l, true).map { it.name })
    }

    @Test fun parentOf() {
        assertEquals("/storage/emulated/0", FmFolderPickerLogic.parentOf("/storage/emulated/0/DCIM"))
        assertEquals("/", FmFolderPickerLogic.parentOf("/storage"))
        assertNull(FmFolderPickerLogic.parentOf("/"))
        assertEquals("/a", FmFolderPickerLogic.parentOf("/a/b/"))
    }

    @Test fun canPickBlocksSelfAndChildrenOnly() {
        val blocked = listOf("/x/Fotos")
        assertFalse(FmFolderPickerLogic.canPick("/x/Fotos", blocked))
        assertFalse(FmFolderPickerLogic.canPick("/x/Fotos/2020", blocked))
        assertTrue(FmFolderPickerLogic.canPick("/x/Fotos2", blocked))
        assertTrue(FmFolderPickerLogic.canPick("/x", blocked))
    }

    // ---- Shell-Eigenschaften (Shizuku)
    @Test fun parseStatDirectory() {
        val s = FileProps.parseStat("drwxrwx--x|u0_a123|ext_data_rw|4096|1700000000|directory\n")!!
        assertEquals("drwxrwx--x", s.perms)
        assertEquals("u0_a123", s.owner)
        assertEquals("ext_data_rw", s.group)
        assertEquals(4096L, s.size)
        assertEquals(1_700_000_000_000L, s.modified)
        assertTrue(s.isDir)
    }

    @Test fun parseStatFileAndGarbage() {
        val s = FileProps.parseStat("-rw-rw----|root|sdcard_rw|12|1|regular file")!!
        assertFalse(s.isDir)
        assertNull(FileProps.parseStat("stat: no such file"))
        assertNull(FileProps.parseStat(""))
    }

    @Test fun statCommandKeepsPathAsOneArgument() {
        val c = FileProps.statCommand("/a b/\$x;rm")
        assertEquals("/a b/\$x;rm", c.last())
        assertEquals(5, c.size)
    }

    @Test fun parseHashOutput() {
        val md5 = "d41d8cd98f00b204e9800998ecf8427e"
        assertEquals(md5, FileProps.parseHashOutput(HashAlgo.MD5, "$md5  /sdcard/leer.txt\n"))
        assertNull(FileProps.parseHashOutput(HashAlgo.SHA1, "$md5  /sdcard/leer.txt"))
        assertNull(FileProps.parseHashOutput(HashAlgo.MD5, "sha256sum: nicht lesbar"))
        assertNull(FileProps.parseHashOutput(HashAlgo.MD5, ""))
    }

    @Test fun hashCommandNames() {
        assertEquals("sha256sum", FileProps.hashCommand(HashAlgo.SHA256, "/p")[0])
        assertEquals("md5sum", FileProps.hashCommand(HashAlgo.MD5, "/p")[0])
    }

    @Test fun permissionTextPrefersShellText() {
        val d = FileDetails("n", "/n", false, 0, 1, 0, 0, "Datei", true, true, true, false, permsText = "-rw-r-----")
        assertEquals("-rw-r-----", FileProps.permissionText(d))
        assertEquals("rwx", FileProps.permissionText(d.copy(permsText = null)))
    }
}
