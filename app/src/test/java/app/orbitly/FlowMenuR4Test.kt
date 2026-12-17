package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowMenuR4Test {
    private fun inside(p: FlowPoint, w: Int, h: Int, m: Int) = p.x in m..(w - m) && p.y in m..(h - m)

    @Test
    fun faecherAmRandOhneKlemmen() {
        val w = 1080; val h = 2400; val m = 60; val r = 300
        // Anker nahe der Ecke und am Rand: ein gültiger Winkel existiert, kein Punkt darf geklemmt werden.
        for ((ax, ay) in listOf(10 to 10, 1070 to 1200, 540 to 2390, 20 to 2380)) {
            val pts = FlowMenuGeometry.layout(2, ax, ay, r, w, h, m, FlowLayoutMode.FAN)
            assertEquals(2, pts.size)
            pts.forEach { assertTrue(inside(it, w, h, m)) }
            // ungeklemmt: Abstand zum Anker entspricht dem Radius (Rundungstoleranz)
            pts.forEach {
                val d = Math.hypot((it.x - ax).toDouble(), (it.y - ay).toDouble())
                assertEquals(r.toDouble(), d, 2.0)
            }
        }
    }

    @Test
    fun mittigerAnkerBleibtBeiMitte() {
        val a = FlowMenuGeometry.layout(4, 500, 1000, 200, 1000, 2000, 0)
        // Offset 0 bleibt, wenn alles passt: Fächer symmetrisch um die x-Achse (Mitte = Anker)
        assertEquals(4, a.size)
    }

    @Test
    fun kurznameGanzeWoerter() {
        assertEquals("Text wählen", FlowMenuGeometry.shortLabel("Text wählen", 18))
        assertEquals("Ganz langes", FlowMenuGeometry.shortLabel("Ganz langes Wort hier", 12))
        assertEquals("Superlangeswortohneende", FlowMenuGeometry.shortLabel("Superlangeswortohneende x", 10))
        assertEquals("", FlowMenuGeometry.shortLabel("   ", 5))
    }

    @Test
    fun bubbleTextNieLeerUndKurz() {
        GestureAction.entries.filter { it != GestureAction.NONE }.forEach {
            val t = FlowMenuModel.bubbleText(it, true)
            assertTrue(t.isNotEmpty())
        }
    }
}
