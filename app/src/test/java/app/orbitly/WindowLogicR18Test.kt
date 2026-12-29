package app.orbitly

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowLogicR18Test {
    /** Hochformat: Statusleiste oben, Navigationsleiste unten. */
    private val tall = ScreenPickArea(0, 80, 1080, 2280)

    /** Querformat: Kamera-Ausschnitt links, Navigationsleiste rechts. */
    private val wide = ScreenPickArea(100, 60, 2280, 1040)

    private fun inside(r: IntArray, a: ScreenPickArea) =
        r[0] >= a.left && r[1] >= a.top && r[0] + r[2] <= a.right && r[1] + r[3] <= a.bottom

    @Test fun nichtUnterDieStatusleiste() {
        assertArrayEquals(intArrayOf(0, 80, 600, 800), WindowAreaLogicR18.fit(0, 0, 600, 800, 480, 400, tall))
        assertEquals(20 to 80, WindowAreaLogicR18.move(20, -300, 600, 800, tall))
        assertEquals(0 to 80, WindowAreaLogicR18.snap(10, 90, 600, 800, tall, 30))
    }

    @Test fun drehenUndZurueck() {
        val wanted = intArrayOf(400, 1200, 680, 1000)
        val turned = WindowAreaLogicR18.fit(wanted[0], wanted[1], wanted[2], wanted[3], 480, 400, wide)
        assertTrue(inside(turned, wide))
        assertArrayEquals(wanted, WindowAreaLogicR18.fit(wanted[0], wanted[1], wanted[2], wanted[3], 480, 400, tall))
    }

    @Test fun flaecheKleinerAlsMindestmass() {
        val small = ScreenPickArea(0, 50, 300, 350)
        assertArrayEquals(intArrayOf(0, 50, 300, 300), WindowAreaLogicR18.fit(500, 500, 900, 900, 480, 400, small))
    }

    @Test fun kugelBleibtNebenDemAusschnitt() {
        assertEquals(100 to 60, WindowAreaLogicR18.bubble(0, 0, 150, wide))
        assertEquals(2130 to 890, WindowAreaLogicR18.bubble(2000, 5000, 150, wide))
    }

    @Test fun groesseAendernBleibtInDerFlaeche() {
        val right = WindowAreaLogicR18.resizeRight(300, 200, 600, 800, 5000, 5000, 480, 400, tall)
        assertArrayEquals(intArrayOf(300, 200, 780, 2080), right)
        val left = WindowAreaLogicR18.resizeLeft(300, 200, 600, 700, -5000, 5000, 480, 400, wide)
        assertArrayEquals(intArrayOf(100, 200, 800, 840), left)
        // Kleiner als erlaubt: rechte Kante bleibt stehen.
        assertArrayEquals(intArrayOf(420, 200, 480, 400), WindowAreaLogicR18.resizeLeft(300, 200, 600, 700, 900, -900, 480, 400, tall))
    }

    @Test fun eckenTreffen() {
        fun g(x: Float, y: Float) = WindowAreaLogicR18.grip(x, y, 600, 800, 144)
        assertEquals(WindowAreaLogicR18.Grip.RIGHT, g(460f, 660f))
        assertEquals(WindowAreaLogicR18.Grip.LEFT, g(140f, 799f))
        assertEquals(WindowAreaLogicR18.Grip.NONE, g(300f, 799f))
        assertEquals(WindowAreaLogicR18.Grip.NONE, g(599f, 600f))
    }

    @Test fun fokusFlag() {
        assertEquals(0b1101, WindowFocusLogicR18.flags(0b0101, false, 0b1000))
        assertEquals(0b0101, WindowFocusLogicR18.flags(0b1101, true, 0b1000))
        assertEquals(0b0101, WindowFocusLogicR18.flags(0b0101, true, 0b1000))
    }

    @Test fun fokusAbgeben() {
        val button = intArrayOf(0, 0, 150, 150)
        assertTrue("fremde App meldet 0,0", WindowFocusLogicR18.releases(0f, 0f, button))
        assertFalse("Flow-Button", WindowFocusLogicR18.releases(70f, 70f, button))
        assertTrue(WindowFocusLogicR18.releases(500f, 70f, button))
        assertTrue(WindowFocusLogicR18.releases(70f, 70f, null))
    }

    @Test fun kuerzel() {
        assertEquals("Wi", WindowBubbleLogicR18.base(true, "www.wikipedia.org", false))
        assertEquals("Br", WindowBubbleLogicR18.base(true, "", false))
        assertEquals("Zw", WindowBubbleLogicR18.base(false, "wikipedia.org", false))
    }

    @Test fun kugelnSindVerschieden() {
        val labels = WindowBubbleLogicR18.labels(listOf(1 to "Wi", 2 to "Zw", 3 to "Wi", 4 to "", 5 to ""))
        assertEquals(listOf("Wi1", "Zw", "Wi3", "4", "5"), labels)
        assertEquals(labels.size, labels.toSet().size)
    }

    @Test fun privatVerraetNichts() {
        assertEquals("", WindowBubbleLogicR18.base(true, "geheim.example", true))
        assertEquals("Minimiertes Fenster 2", WindowBubbleLogicR18.description(2, true, "Geheim", true))
        assertEquals("Minimiertes Fenster 2", WindowBubbleLogicR18.description(2, false, "", true))
        assertEquals("Minimiertes Fenster 1: Browser, Titel", WindowBubbleLogicR18.description(1, true, " Titel ", false))
        assertEquals("Minimiertes Fenster 1: Zwischenablage", WindowBubbleLogicR18.description(1, false, "Titel", false))
    }

    @Test fun kugelTextPasst() {
        assertEquals(40f, WindowBubbleLogicR18.textSize(100f, 60f, 40f), 0f)
        assertEquals(20f, WindowBubbleLogicR18.textSize(100f, 150f, 40f), 0.001f)
    }

    @Test fun tabWahl() {
        assertEquals(WindowShareLogicR18.Page.CURRENT, WindowShareLogicR18.page(false, false))
        assertEquals(WindowShareLogicR18.Page.NEW, WindowShareLogicR18.page(false, true))
        assertEquals(WindowShareLogicR18.Page.OWN, WindowShareLogicR18.page(true, true))
    }

    @Test fun nachfolger() {
        val order = listOf("a", "b", "c")
        assertEquals("c", WindowShareLogicR18.heir(order, { true }, { false }))
        assertEquals("b", WindowShareLogicR18.heir(order, { true }, { it == "c" }))
        assertEquals("b", WindowShareLogicR18.heir(order, { it == "b" }, { true }))
        assertNull(WindowShareLogicR18.heir(order, { false }, { false }))
    }

    @Test fun nurUnbenutzteTabsSchliessen() {
        assertTrue(WindowShareLogicR18.closesPage(true, false, 2))
        assertFalse(WindowShareLogicR18.closesPage(false, false, 2))
        assertFalse(WindowShareLogicR18.closesPage(true, true, 2))
        assertFalse(WindowShareLogicR18.closesPage(true, false, 1))
    }

    @Test fun grosseSchriftBekommtSymbole() {
        assertFalse(WindowChromeLogic.compactHeader(400f, 1f))
        assertTrue(WindowChromeLogic.compactHeader(400f, 2f))
        assertTrue(WindowChromeLogic.compactHeader(350f, 0.85f))
    }
}
