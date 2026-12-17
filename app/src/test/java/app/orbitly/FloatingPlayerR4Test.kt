package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingPlayerR4Test {
    @Test fun saveInterval() {
        assertFalse(FloatingPlayerLogic.shouldSave(0, 9_999))
        assertTrue(FloatingPlayerLogic.shouldSave(0, 10_000))
    }

    @Test fun resumeStartRules() {
        // ausdrückliche Startposition gewinnt
        assertEquals(42_000L, FloatingPlayerLogic.resumeStart(42_000, 90_000, 600_000, true))
        // gemerkte Position
        assertEquals(90_000L, FloatingPlayerLogic.resumeStart(0, 90_000, 600_000, true))
        // Fortsetzen aus
        assertEquals(0L, FloatingPlayerLogic.resumeStart(0, 90_000, 600_000, false))
        // zu früh bzw. fast am Ende: von vorn
        assertEquals(0L, FloatingPlayerLogic.resumeStart(0, 2_000, 600_000, true))
        assertEquals(0L, FloatingPlayerLogic.resumeStart(0, 595_000, 600_000, true))
    }

    private fun e(uri: String, folder: String, video: Boolean = true) =
        MediaEntry(uri, uri, folder, folder, 1000, 0, 1, video)

    @Test fun folderPlaylist() {
        val entries = listOf(e("a", "F/"), e("b", "F/"), e("c", "F/", false), e("d", "G/"))
        val folders = MediaLibrary.group(entries, 0)
        val (list, idx) = MediaLibrary.folderPlaylist(folders, entries[1])
        assertEquals(listOf("a", "b"), list.map { it.uri })
        assertEquals(1, idx)
        // Audio nur mit Audio im Ordner
        assertEquals(listOf("c"), MediaLibrary.folderPlaylist(folders, entries[2]).first.map { it.uri })
        // unbekannter Ordner: nur die Datei
        val x = e("x", "Z/")
        assertEquals(listOf("x") to 0, MediaLibrary.folderPlaylist(folders, x).let { it.first.map { m -> m.uri } to it.second })
    }
}
