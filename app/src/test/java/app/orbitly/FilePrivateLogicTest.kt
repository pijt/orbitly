package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilePrivateLogicTest {
    private val start = "/storage/emulated/0"
    private val roots = listOf("/storage/emulated/0/Beispiel/Geheim")

    @Test
    fun reiterInPrivatemOrdnerWerdenZurueckgesetzt() {
        val tabs = listOf(
            FmTab(false, "/storage/emulated/0/Beispiel/Geheim"),
            FmTab(false, "/storage/emulated/0/Beispiel/Geheim/Unter"),
            FmTab(false, "/storage/emulated/0/Beispiel"),
            FmTab(false, "/", "net1"),
        )
        val r = FilePrivateLogic.resetTabs(tabs, roots, start)
        assertEquals(FmTab(false, start), r[0])
        assertEquals(FmTab(false, start), r[1])
        assertEquals(tabs[2], r[2])
        assertEquals(tabs[3], r[3])
    }

    @Test
    fun aehnlicherNameBleibtUnveraendert() {
        val tabs = listOf(FmTab(false, "/storage/emulated/0/Beispiel/Geheim2"))
        assertEquals(tabs, FilePrivateLogic.resetTabs(tabs, roots, start))
    }

    @Test
    fun keinePrivatenOrdnerKeineAenderung() {
        val tabs = listOf(FmTab(true, "/a"), FmTab(false, "/b"))
        assertEquals(tabs, FilePrivateLogic.resetTabs(tabs, emptyList(), start))
    }

    @Test
    fun menuezeileNurImPrivatModus() {
        assertNull(FilePrivateLogic.menuLabel(false, false))
        assertNull(FilePrivateLogic.menuLabel(false, true))
        assertEquals("Als privat markieren", FilePrivateLogic.menuLabel(true, false))
        assertEquals("Nicht mehr privat", FilePrivateLogic.menuLabel(true, true))
    }

    @Test
    fun markiertNurExakterOrdner() {
        assertTrue(FilePrivateLogic.isMarked("/storage/emulated/0/Beispiel/Geheim/", roots))
        assertFalse(FilePrivateLogic.isMarked("/storage/emulated/0/Beispiel/Geheim/Unter", roots))
    }

    @Test
    fun indexWirdBegrenzt() {
        assertEquals(0, FilePrivateLogic.clampCurrent(5, 0))
        assertEquals(1, FilePrivateLogic.clampCurrent(5, 2))
        assertEquals(0, FilePrivateLogic.clampCurrent(-1, 3))
    }
}
