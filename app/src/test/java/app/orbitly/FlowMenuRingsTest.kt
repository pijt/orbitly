package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fächer am Rand: Kugeln bleiben auf dem Bildschirm und überlappen sich nicht. */
class FlowMenuRingsTest {
    private val w = 1080
    private val h = 2400
    private val size = 176 // 64 dp bei ~2,75 Dichte
    private val margin = size / 2
    private val radius = 302

    private fun check(count: Int, ax: Int, ay: Int) {
        val pts = FlowMenuGeometry.layout(count, ax, ay, radius, w, h, margin)
        assertEquals(count, pts.size)
        pts.forEach {
            assertTrue("x ${it.x}", it.x in margin..(w - margin))
            assertTrue("y ${it.y}", it.y in margin..(h - margin))
        }
        for (i in pts.indices) for (j in i + 1 until pts.size) {
            val d = Math.hypot((pts[i].x - pts[j].x).toDouble(), (pts[i].y - pts[j].y).toDouble())
            assertTrue("Kugeln $i und $j überlappen (Abstand $d, Anker $ax/$ay, $count Einträge)", d >= size * 1.0)
        }
    }

    @Test fun rechterRandSechsEintraege() = check(6, 1010, 1400)

    @Test fun linkerRandSechsEintraege() = check(6, 70, 1200)

    @Test fun eckeUntenRechts() = check(6, 1010, 2300)

    @Test fun achtEintraegeAmRand() = check(8, 1010, 800)

    @Test fun mittigerAnkerBleibtBeimBisherigenFaecher() {
        val a = FlowMenuGeometry.layout(4, 540, 1200, radius, w, h, margin)
        a.forEach {
            val d = Math.hypot((it.x - 540).toDouble(), (it.y - 1200).toDouble())
            assertEquals(radius.toDouble(), d, 3.0)
        }
    }
}
