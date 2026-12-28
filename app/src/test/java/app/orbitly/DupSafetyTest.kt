package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DupSafetyTest {
    private fun group(vararg paths: String) =
        DupResultGroup(paths.map { DupCandidate(FileItem(it.substringAfterLast('/'), it, false, 1L, 1L), null, null, null) })

    private val groups = listOf(group("/a", "/b"), group("/c", "/d", "/e"))

    @Test
    fun vollMarkierteGruppenWerdenGefunden() {
        assertEquals(emptyList<Int>(), DupSafety.fullyMarked(groups, setOf("/a", "/c", "/d")))
        assertEquals(listOf(0), DupSafety.fullyMarked(groups, setOf("/a", "/b")))
        assertEquals(listOf(0, 1), DupSafety.fullyMarked(groups, setOf("/a", "/b", "/c", "/d", "/e")))
    }

    @Test
    fun verschwundeneDateiZaehltNichtAlsUebrig() {
        assertEquals(emptyList<Int>(), DupSafety.withoutSurvivor(groups, setOf("/a")) { true })
        assertEquals(listOf(0), DupSafety.withoutSurvivor(groups, setOf("/a")) { it != "/b" })
        // Gruppen ohne Markierung sind nie betroffen
        assertEquals(emptyList<Int>(), DupSafety.withoutSurvivor(groups, emptySet()) { false })
    }

    @Test
    fun zustandJeDatei() {
        assertNull(DupSafety.stateText(groups[0], setOf("/c"), "/a"))
        assertEquals("Markiert", DupSafety.stateText(groups[0], setOf("/a"), "/a"))
        assertEquals("Bleibt erhalten", DupSafety.stateText(groups[0], setOf("/a"), "/b"))
    }

    @Test
    fun texte() {
        assertNull(DupSafety.blockedText(emptyList()))
        assertTrue("Gruppe 2" in DupSafety.blockedText(listOf(1))!!)
        assertTrue("2 Gruppen" in DupSafety.blockedText(listOf(0, 1))!!)
        assertNull(DupSafety.certaintyText(DupMode.EXACT, checksum = true))
        assertNotNull(DupSafety.certaintyText(DupMode.EXACT, checksum = false))
        assertNotNull(DupSafety.certaintyText(DupMode.PHOTOS, checksum = true))
        assertEquals("1 Gruppe, 2 Dateien", DupSafety.countText(1, 2))
    }
}
