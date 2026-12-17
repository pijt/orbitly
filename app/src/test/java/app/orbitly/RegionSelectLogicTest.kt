package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionSelectLogicTest {

    @Test
    fun normalisiertJedeZugrichtung() {
        val expected = RegionSelectLogic.Box(100, 200, 300, 500)
        assertEquals(expected, RegionSelectLogic.normalize(100f, 200f, 300f, 500f, 1080, 2400))
        assertEquals(expected, RegionSelectLogic.normalize(300f, 500f, 100f, 200f, 1080, 2400))
        assertEquals(expected, RegionSelectLogic.normalize(300f, 200f, 100f, 500f, 1080, 2400))
        assertEquals(expected, RegionSelectLogic.normalize(100f, 500f, 300f, 200f, 1080, 2400))
    }

    @Test
    fun begrenztAnBildschirm() {
        val box = RegionSelectLogic.normalize(-50f, -10f, 2000f, 3000f, 1080, 2400)
        assertEquals(RegionSelectLogic.Box(0, 0, 1080, 2400), box)
    }

    @Test
    fun zuKleineAuswahlIstAbbruch() {
        assertTrue(RegionSelectLogic.isTooSmall(RegionSelectLogic.Box(10, 10, 30, 200)))
        assertTrue(RegionSelectLogic.isTooSmall(RegionSelectLogic.Box(10, 10, 200, 33)))
        assertFalse(RegionSelectLogic.isTooSmall(RegionSelectLogic.Box(10, 10, 34, 34)))
        assertTrue(RegionSelectLogic.isTooSmall(RegionSelectLogic.Box(5, 5, 5, 5)))
    }

    @Test
    fun groessenUndVerhaeltnisText() {
        val box = RegionSelectLogic.Box(0, 0, 640, 480)
        assertEquals("640 × 480", RegionSelectLogic.sizeText(box))
        assertEquals("4:3", RegionSelectLogic.ratioText(box))
        assertEquals("–", RegionSelectLogic.ratioText(RegionSelectLogic.Box(1, 1, 1, 9)))
    }

    @Test
    fun rechnetInBitmapKoordinatenUm() {
        val box = RegionSelectLogic.Box(100, 200, 300, 400)
        val out = RegionSelectLogic.toBitmap(box, 1000, 2000, 500, 1000)
        assertEquals(RegionSelectLogic.Box(50, 100, 150, 200), out)
        assertEquals("100 × 100", RegionSelectLogic.sizeText(box, 1000, 2000, 500, 1000))
    }

    @Test
    fun bitmapBoxBleibtImBild() {
        val out = RegionSelectLogic.toBitmap(RegionSelectLogic.Box(900, 1900, 1000, 2000), 1000, 2000, 500, 1000)
        assertEquals(RegionSelectLogic.Box(450, 950, 500, 1000), out)
        val tiny = RegionSelectLogic.toBitmap(RegionSelectLogic.Box(999, 1999, 1000, 2000), 1000, 2000, 10, 10)
        assertTrue(tiny.width >= 1 && tiny.height >= 1 && tiny.right <= 10 && tiny.bottom <= 10)
    }

    @Test
    fun bewegungSchwelle() {
        assertFalse(RegionSelectLogic.hasMoved(10f, 10f, 14f, 12f, 8f))
        assertTrue(RegionSelectLogic.hasMoved(10f, 10f, 10f, 30f, 8f))
    }
}
