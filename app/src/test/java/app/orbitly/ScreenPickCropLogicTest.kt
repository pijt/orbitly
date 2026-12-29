package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Zuschnitt: Griffe treffen, ziehen, verschieben, Grenzen. */
class ScreenPickCropLogicTest {
    private val box = ScreenPickCropBox(200f, 300f, 600f, 900f)

    private fun grip(x: Float, y: Float, b: ScreenPickCropBox? = box) = ScreenPickCropLogic.gripAt(b, x, y, 40f)
    private fun drag(g: ScreenPickCropGrip, dx: Float, dy: Float, start: ScreenPickCropBox? = box) =
        ScreenPickCropLogic.drag(g, start, 400f, 600f, 400f + dx, 600f + dy, 1000f, 2000f, 10f)

    @Test fun trifftEckenKantenInneresUndAussen() {
        assertEquals(ScreenPickCropGrip.TOP_LEFT, grip(190f, 310f))
        assertEquals(ScreenPickCropGrip.TOP_RIGHT, grip(630f, 270f))
        assertEquals(ScreenPickCropGrip.BOTTOM_LEFT, grip(200f, 900f))
        assertEquals(ScreenPickCropGrip.BOTTOM_RIGHT, grip(570f, 930f))
        assertEquals(ScreenPickCropGrip.LEFT, grip(200f, 600f))
        assertEquals(ScreenPickCropGrip.RIGHT, grip(600f, 600f))
        assertEquals(ScreenPickCropGrip.TOP, grip(400f, 300f))
        assertEquals(ScreenPickCropGrip.BOTTOM, grip(400f, 935f))
        assertEquals(ScreenPickCropGrip.MOVE, grip(400f, 600f))
        assertEquals(ScreenPickCropGrip.NEW, grip(400f, 941f))
        assertEquals(ScreenPickCropGrip.NEW, grip(100f, 600f))
        assertEquals(ScreenPickCropGrip.NEW, grip(400f, 600f, null))
    }

    @Test fun kleineAuswahlLaesstSichNochVerschieben() {
        val klein = ScreenPickCropBox(100f, 100f, 130f, 130f)
        assertEquals(ScreenPickCropGrip.MOVE, grip(115f, 115f, klein))
        assertEquals(ScreenPickCropGrip.TOP_LEFT, grip(80f, 80f, klein))
        assertEquals(ScreenPickCropGrip.BOTTOM_RIGHT, grip(150f, 150f, klein))
    }

    @Test fun eckeUndKanteBewegenNurSich() {
        assertEquals(ScreenPickCropBox(220f, 330f, 600f, 900f), drag(ScreenPickCropGrip.TOP_LEFT, 20f, 30f))
        assertEquals(ScreenPickCropBox(200f, 300f, 650f, 900f), drag(ScreenPickCropGrip.RIGHT, 50f, 70f))
    }

    @Test fun kantenBleibenImBildUndKreuzenSichNicht() {
        // Bis zum unteren Bildrand wählbar
        assertEquals(2000f, drag(ScreenPickCropGrip.BOTTOM, 0f, 5000f).bottom, 0f)
        assertEquals(0f, drag(ScreenPickCropGrip.LEFT, -5000f, 0f).left, 0f)
        assertEquals(590f, drag(ScreenPickCropGrip.LEFT, 5000f, 0f).left, 0f)
        assertEquals(310f, drag(ScreenPickCropGrip.BOTTOM, 0f, -5000f).bottom, 0f)
    }

    @Test fun verschiebenBehaeltDieGroesse() {
        assertEquals(ScreenPickCropBox(210f, 280f, 610f, 880f), drag(ScreenPickCropGrip.MOVE, 10f, -20f))
        assertEquals(ScreenPickCropBox(600f, 1400f, 1000f, 2000f), drag(ScreenPickCropGrip.MOVE, 9000f, 9000f))
        assertEquals(ScreenPickCropBox(0f, 0f, 400f, 600f), drag(ScreenPickCropGrip.MOVE, -9000f, -9000f))
    }

    @Test fun ausserhalbBeginntNeuInJedeRichtung() {
        assertEquals(ScreenPickCropBox(300f, 550f, 400f, 600f), drag(ScreenPickCropGrip.NEW, -100f, -50f))
        assertEquals(ScreenPickCropBox(400f, 600f, 1000f, 2000f), drag(ScreenPickCropGrip.NEW, 9000f, 9000f, null))
        assertTrue(ScreenPickCropLogic.isTooSmall(drag(ScreenPickCropGrip.NEW, 0f, 0f), 10f))
        assertFalse(ScreenPickCropLogic.isTooSmall(drag(ScreenPickCropGrip.NEW, 10f, 10f), 10f))
    }
}
