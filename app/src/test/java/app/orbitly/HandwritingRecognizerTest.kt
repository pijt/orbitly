package app.orbitly

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingRecognizerTest {
    private fun poly(vararg xy: Float) = List(xy.size / 2) { HwPoint(xy[it * 2], xy[it * 2 + 1]) }

    /** Linienzug dicht abtasten, verschieben/skalieren und leicht verrauschen (deterministisch). */
    private fun draw(p: List<HwPoint>, scale: Float, dx: Float, dy: Float, jitter: Float, perSeg: Int): List<HwPoint> {
        val out = ArrayList<HwPoint>()
        var n = 0
        for (i in 1 until p.size) for (s in 0 until perSeg) {
            val t = s / perSeg.toFloat()
            val x = p[i - 1].x + t * (p[i].x - p[i - 1].x)
            val y = p[i - 1].y + t * (p[i].y - p[i - 1].y)
            val j = if (n++ % 2 == 0) jitter else -jitter
            out.add(HwPoint(x * scale + dx + j, y * scale + dy - j))
        }
        out.add(HwPoint(p.last().x * scale + dx, p.last().y * scale + dy))
        return out
    }

    private fun circlePts(startDeg: Double, cw: Boolean, r: Float): List<HwPoint> = (0..60).map {
        val a = Math.toRadians(startDeg + (if (cw) 1 else -1) * it * 6.0)
        HwPoint(300f + r * cos(a).toFloat(), 400f - r * sin(a).toFloat())
    }

    private val glyphs = HandwritingBuiltins.all
    private fun keyOf(p: List<HwPoint>) = HandwritingRecognizer.recognize(p, glyphs)?.glyph?.key

    @Test
    fun eingebauteZeichenWerdenMitVerschiebungUndMassstabErkannt() {
        assertEquals("builtin:check", keyOf(draw(poly(0f, 0.55f, 0.35f, 1f, 1f, 0f), 180f, 50f, 70f, 2f, 12)))
        assertEquals("builtin:L", keyOf(draw(poly(0f, 0f, 0f, 1f, 0.7f, 1f), 250f, 10f, 500f, 2f, 15)))
        assertEquals("builtin:Z", keyOf(draw(poly(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f), 200f, 100f, 100f, 2f, 15)))
        assertEquals("builtin:V", keyOf(draw(poly(0f, 0f, 0.5f, 1f, 1f, 0f), 220f, 30f, 30f, 2f, 15)))
    }

    @Test
    fun kreisAusBeliebigemStartUndRichtung() {
        for (start in listOf(90.0, 0.0, 200.0)) for (cw in listOf(true, false)) {
            assertEquals("builtin:circle", keyOf(circlePts(start, cw, 120f)))
        }
    }

    @Test
    fun cWirdErkannt() {
        val c = (0..36).map {
            val a = Math.toRadians(45.0 + it * 270.0 / 36.0)
            HwPoint(200f + 100f * cos(a).toFloat(), 300f - 100f * sin(a).toFloat())
        }
        assertEquals("builtin:C", keyOf(c))
    }

    @Test
    fun geradeSpurIstKeinZeichenSondernWischen() {
        val line = (0..30).map { HwPoint(it * 5f, it * 1f) }
        assertTrue(HandwritingRecognizer.isStraight(line))
        assertNull(HandwritingLogic.match(line, glyphs, { GestureAction.HOME }))
    }

    @Test
    fun kreisIstNichtGerade() {
        assertFalse(HandwritingRecognizer.isStraight(circlePts(90.0, true, 100f)))
    }

    @Test
    fun nurBelegteZeichenWerdenGeprueft() {
        val check = draw(poly(0f, 0.55f, 0.35f, 1f, 1f, 0f), 180f, 0f, 0f, 1f, 12)
        assertNull(HandwritingLogic.match(check, glyphs, { GestureAction.NONE }))
        val hit = HandwritingLogic.match(check, glyphs, { if (it == "builtin:check") GestureAction.TOGGLE_WINDOW else GestureAction.NONE })
        assertNotNull(hit)
        assertEquals(GestureAction.TOGGLE_WINDOW, hit!!.second)
    }

    @Test
    fun zuWenigPunkteOderEinPunktWirdAbgelehnt() {
        assertNull(HandwritingRecognizer.normalize(listOf(HwPoint(1f, 1f))))
        assertNull(HandwritingRecognizer.normalize(listOf(HwPoint(1f, 1f), HwPoint(1f, 1f))))
        assertNull(HandwritingLogic.match(listOf(HwPoint(0f, 0f), HwPoint(5f, 5f)), glyphs, { GestureAction.HOME }))
    }

    @Test
    fun eigenesZeichenWirdErkanntUndUeberlebtSpeichern() {
        val zig = draw(poly(0f, 0f, 1f, 0.3f, 0f, 0.6f, 1f, 1f), 200f, 20f, 20f, 1f, 15)
        val g = HandwritingLogic.newUserGlyph("Zickzack | Test", zig, "user:1")!!
        assertFalse(g.name.contains('|'))
        val back = HandwritingLogic.parse(HandwritingLogic.serialize(listOf(g)))
        assertEquals(1, back.size)
        assertEquals("user:1", back[0].key)
        val zig2 = draw(poly(0f, 0f, 1f, 0.3f, 0f, 0.6f, 1f, 1f), 150f, 300f, 50f, 1f, 11)
        assertEquals("user:1", HandwritingRecognizer.recognize(zig2, back)?.glyph?.key)
    }

    @Test
    fun eigenesZeichenBrauchtNamen() {
        val l = draw(poly(0f, 0f, 0f, 1f, 0.7f, 1f), 100f, 0f, 0f, 0f, 10)
        assertNull(HandwritingLogic.newUserGlyph("  ", l, "user:2"))
    }

    @Test
    fun bedienungshilfeHinweisNurBeiSystemaktionOhneDienst() {
        val sys = { k: String -> if (k == "builtin:L") GestureAction.HOME else GestureAction.TOGGLE_WINDOW }
        assertNotNull(HandwritingLogic.accessibilityWarning(glyphs, sys, false))
        assertNull(HandwritingLogic.accessibilityWarning(glyphs, sys, true))
        assertNull(HandwritingLogic.accessibilityWarning(glyphs, { GestureAction.TOGGLE_WINDOW }, false))
    }
}
