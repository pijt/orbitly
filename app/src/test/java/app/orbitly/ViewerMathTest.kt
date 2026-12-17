package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerMathTest {
    private val eps = 0.001f

    @Test fun extentFitUndDrehung() {
        // 2000x1000 in 1000x1000 Ansicht: Breite 1000, Höhe 500
        assertEquals(1000f to 500f, ZoomMath.extent(2000, 1000, 1000, 1000, 0))
        assertEquals(500f to 1000f, ZoomMath.extent(2000, 1000, 1000, 1000, 90))
        assertEquals(500f to 1000f, ZoomMath.extent(2000, 1000, 1000, 1000, -90))
        assertEquals(1000f to 500f, ZoomMath.extent(2000, 1000, 1000, 1000, 180))
    }

    @Test fun panGrenzen() {
        assertEquals(0f, ZoomMath.maxPan(500f, 1000f, 1f), eps)
        assertEquals(0f, ZoomMath.maxPan(500f, 1000f, 2f), eps)   // genau gefüllt
        assertEquals(250f, ZoomMath.maxPan(1000f, 1000f, 1.5f), eps)
        val (x, y) = ZoomMath.clampOffset(999f, -999f, 2f, 1000f, 500f, 1000f, 1000f)
        assertEquals(500f, x, eps)
        assertEquals(0f, y, eps)
    }

    @Test fun zoomUmMittelpunkt() {
        // Fokus in der Mitte: Versatz bleibt
        val (a, b) = ZoomMath.zoomAround(1f, 0f, 0f, 2f, 0f, 0f)
        assertEquals(0f, a, eps); assertEquals(0f, b, eps)
        // Fokus rechts (100,0): Inhaltspunkt unter dem Finger bleibt
        val (x, _) = ZoomMath.zoomAround(1f, 0f, 0f, 2f, 100f, 0f)
        assertEquals(-100f, x, eps)
        // Probe: Inhaltspunkt q = (f - o)/s vorher und nachher gleich
        val s0 = 1.5f; val o0 = 30f; val f = 80f; val s1 = 3f
        val (o1, _) = ZoomMath.zoomAround(s0, o0, 0f, s1, f, 0f)
        assertEquals((f - o0) / s0, (f - o1) / s1, eps)
    }

    @Test fun doppeltipp() {
        val (s, x, y) = ZoomMath.doubleTap(1f, 0f, 0f, 100f, -50f)
        assertEquals(3f, s, eps)
        assertEquals(-200f, x, eps)
        assertEquals(100f, y, eps)
        val back = ZoomMath.doubleTap(3f, -200f, 100f, 0f, 0f)
        assertEquals(Triple(1f, 0f, 0f), back)
    }

    @Test fun natuerlicheSortierung() {
        val sorted = SiblingLogic.sortNatural(listOf("img10.jpg", "img2.jpg", "IMG1.jpg", "a.png"))
        assertEquals(listOf("a.png", "IMG1.jpg", "img2.jpg", "img10.jpg"), sorted)
    }

    @Test fun nachbarn() {
        assertEquals(1, SiblingLogic.neighbor(3, 0, 1))
        assertEquals(-1, SiblingLogic.neighbor(3, 0, -1))
        assertEquals(-1, SiblingLogic.neighbor(3, 2, 1))
        assertEquals(1, SiblingLogic.neighbor(3, 2, -1))
    }

    @Test fun pdfDrehung() {
        assertEquals(100 to 200, PdfLogic.rotatedSize(100, 200, 0))
        assertEquals(200 to 100, PdfLogic.rotatedSize(100, 200, 90))
        assertEquals(200 to 100, PdfLogic.rotatedSize(100, 200, 270))
        assertEquals(100 to 200, PdfLogic.rotatedSize(100, 200, 180))
        // Hochformat 100x200, gedreht gewünscht 1000 breit: ungedrehte Breite 500
        assertEquals(500, PdfLogic.renderWidthFor(1000, 100, 200, 90))
        assertEquals(1000, PdfLogic.renderWidthFor(1000, 100, 200, 180))
    }

    @Test fun pdfZoomHelfer() {
        assertEquals(1f, PdfLogic.renderBucket(1f), eps)
        assertEquals(1.5f, PdfLogic.renderBucket(1.2f), eps)
        assertEquals(5f, PdfLogic.renderBucket(99f), eps)
        assertEquals(0f, PdfLogic.clampPanX(50f, 1f, 1000f), eps)
        assertEquals(500f, PdfLogic.clampPanX(900f, 2f, 1000f), eps)
        assertEquals(-500f, PdfLogic.clampPanX(-900f, 2f, 1000f), eps)
        // Zoom 1 -> 2, Fokus 300 px unter Oberkante, absolut 700 gescrollt: Delta = 1000
        assertEquals(1000f, PdfLogic.scrollDelta(700f, 300f, 1f, 2f), eps)
        assertEquals(-500f, PdfLogic.scrollDelta(700f, 300f, 2f, 1f), eps)
    }
}
