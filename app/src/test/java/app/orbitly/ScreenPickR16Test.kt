package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runde 16: Warten nach verlorenem Ziel, Platzierung in der nutzbaren Fläche, Umbruch, Hinweise. */
class ScreenPickR16Test {
    private val text = ScreenPickTarget(ScreenPickKind.TEXT, 100, 100, 300, 140, "Hallo Welt")

    @Test fun zielVerlassenStartetDasWartenNeuAuchBeiKleinerBewegung() {
        val m = ScreenPickMachine(slopPx = 24f)
        m.start(110f, 135f, text)
        assertFalse(m.needsDwellTimer())
        m.move(110f, 145f, null)
        assertTrue(m.restMoved)
        assertTrue(m.needsDwellTimer())
        assertTrue(m.dwellElapsed())
        assertEquals(110f, m.anchorX, 0f)
        assertEquals(145f, m.anchorY, 0f)
    }

    @Test fun menueBleibtZwischenDenLeisten() {
        // nutzbare Fläche 80..900
        assertEquals(80, ScreenPickLogic.menuTop(0, 40, 100, 900, 8, minTop = 80))
        assertEquals(692, ScreenPickLogic.menuTop(800, 880, 100, 900, 8, minTop = 80))
        // Ziel größer als der Bildschirm: unten hinein, nicht hinaus
        assertEquals(792, ScreenPickLogic.menuTop(0, 1000, 100, 900, 8, minTop = 80))
        // Ziel beginnt unterhalb der nutzbaren Fläche
        assertEquals(792, ScreenPickLogic.menuTop(950, 1000, 100, 900, 8, minTop = 80))
        assertEquals(60, ScreenPickLogic.menuLeft(10, 200, 1000, minLeft = 60))
        assertEquals(60, ScreenPickLogic.menuLeft(500, 2000, 1000, minLeft = 60))
    }

    @Test fun knoepfeBrechenUmStattHinauszulaufen() {
        assertEquals(listOf(listOf(0, 1), listOf(2)), ScreenPickLogic.wrapRows(listOf(100, 100, 100), 210, 10))
        assertEquals(listOf(listOf(0), listOf(1)), ScreenPickLogic.wrapRows(listOf(500, 50), 300, 10))
        assertEquals(emptyList<List<Int>>(), ScreenPickLogic.wrapRows(emptyList(), 300, 10))
    }

    @Test fun hinweisNenntErkanntesUndNaechstenSchritt() {
        assertEquals("Kurz halten, dann Bereich ziehen", ScreenPickLogic.pointerHint(null, false))
        assertEquals("Weiterziehen, um einen Bereich zu wählen", ScreenPickLogic.pointerHint(null, true))
        assertEquals("Text „Hallo Welt“ – loslassen für das Menü", ScreenPickLogic.pointerHint(text.copy(text = "Hallo\n  Welt"), false))
        val long = ScreenPickLogic.pointerHint(text.copy(text = "a".repeat(100)), false)
        assertTrue(long.contains("a".repeat(ScreenPickLogic.HINT_TEXT_MAX) + "…"))
        assertFalse(long.contains("a".repeat(ScreenPickLogic.HINT_TEXT_MAX + 1)))
    }

    @Test fun ausschnittWirdOhneVerzerrungEingepasst() {
        val f = RegionSelectLogic.fitInside(200, 100, 1000, 2000)!!
        assertEquals(5f, f.scale, 0.001f)
        assertEquals(0f, f.left, 0.001f)
        assertEquals(750f, f.top, 0.001f)
        assertNull(RegionSelectLogic.fitInside(0, 100, 1000, 2000))
    }
}
