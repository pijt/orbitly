package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runde 18: Leiste, Textfenster, Lesen des Bildschirmtextes. */
class ScreenPickR18Test {
    @Test fun leisteNenntDieFrist() {
        assertEquals("Ohne Auswahl wird nach 6 s automatisch gespeichert.", RegionSelectLogic.autoSaveText(6000))
        assertTrue(RegionSelectLogic.autoSaveText(29_500).contains("30 s"))
    }

    @Test fun markierterTeilSonstAlles() {
        val t = "Ein Wort aus dem Absatz"
        assertEquals("Wort", TextActions.selectedPart(t, 4, 8))
        assertEquals("Wort", TextActions.selectedPart(t, 8, 4))
        assertEquals(t, TextActions.selectedPart(t, -1, -1))
        assertEquals(t, TextActions.selectedPart(t, 5, 5))
        assertEquals(t, TextActions.selectedPart(t, 3, 4))
        assertEquals("Absatz", TextActions.selectedPart(t, 17, 999))
    }

    @Test fun leeresErgebnisWirdNochmalGelesen() {
        var reads = 0
        var pauses = 0
        val r = ScreenPickLogic.readUntilFound(3, { false }, { pauses++ }) {
            reads++
            if (reads < 3) emptyList() else listOf("Text")
        }
        assertEquals(listOf("Text"), r)
        assertEquals(3, reads)
        assertEquals(2, pauses)
    }

    @Test fun lesenHoertNachDenVersuchenUndNachAblaufAuf() {
        var reads = 0
        assertEquals(emptyList<String>(), ScreenPickLogic.readUntilFound(3, { false }, {}) { reads++; emptyList<String>() })
        assertEquals(3, reads)
        reads = 0
        ScreenPickLogic.readUntilFound(3, { reads == 1 }, {}) { reads++; emptyList<String>() }
        assertEquals(1, reads)
    }
}
