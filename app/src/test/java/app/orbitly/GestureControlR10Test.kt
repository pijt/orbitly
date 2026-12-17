package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureControlR10Test {
    private val slop = 8

    @Test
    fun effektiverWegEntsprichtStandardUndNieUnterSlop() {
        assertEquals(16f, GestureTuning.effectiveSwipePx(slop, 100), 0.001f)
        assertEquals(8f, GestureTuning.effectiveSwipePx(slop, 200), 0.001f)
        assertEquals(32f, GestureTuning.effectiveSwipePx(slop, 50), 0.001f)
    }

    @Test
    fun loslassenUnterSchwelleIstTippen() {
        assertNull(GestureTuning.classifyRelease(10f, 0f, slop, 100, false))
    }

    @Test
    fun loslassenUeberSchwelleLiefertRichtung() {
        assertEquals(Gesture.SWIPE_RIGHT, GestureTuning.classifyRelease(20f, 0f, slop, 100, false))
        assertEquals(Gesture.SWIPE_UP, GestureTuning.classifyRelease(0f, -20f, slop, 100, false))
        assertEquals(Gesture.SWIPE_DOWN_LEFT, GestureTuning.classifyRelease(-15f, 15f, slop, 100, true))
    }

    @Test
    fun empfindlichkeitVerschiebtDieSchwelle() {
        assertNull(GestureTuning.classifyRelease(20f, 0f, slop, 50, false))
        assertEquals(Gesture.SWIPE_RIGHT, GestureTuning.classifyRelease(20f, 0f, slop, 200, false))
    }

    @Test
    fun schwelleGenauAmRandZaehltAlsWischen() {
        assertEquals(Gesture.SWIPE_RIGHT, GestureTuning.classifyRelease(16f, 0f, slop, 100, false))
    }

    @Test
    fun haptikHauptschalterGiltImmer() {
        HapticEvent.entries.forEach {
            assertFalse(GestureHaptics.shouldVibrate(it, false, true))
        }
    }

    @Test
    fun haptikWischTickNurMitEigenemSchalter() {
        assertTrue(GestureHaptics.shouldVibrate(HapticEvent.SWIPE_RECOGNIZED, true, true))
        assertFalse(GestureHaptics.shouldVibrate(HapticEvent.SWIPE_RECOGNIZED, true, false))
        assertTrue(GestureHaptics.shouldVibrate(HapticEvent.ARMED, true, false))
    }

    @Test
    fun vorschauText() {
        val m = mapOf(Gesture.SWIPE_UP to GestureAction.HOME)
        assertEquals("Nach oben wischen: Home", GesturePreviewLogic.resultText(Gesture.SWIPE_UP, m))
        assertEquals("Nach links wischen: keine Aktion", GesturePreviewLogic.resultText(Gesture.SWIPE_LEFT, m))
        assertEquals("Tippen (Weg unter dem Mindestweg): keine Aktion", GesturePreviewLogic.resultText(null, m))
    }

    @Test
    fun sektorgrenzen() {
        assertEquals(listOf(45.0, 135.0, 225.0, 315.0), GesturePreviewLogic.sectorBoundaryAngles(false))
        assertEquals(8, GesturePreviewLogic.sectorBoundaryAngles(true).size)
        assertEquals(22.5, GesturePreviewLogic.sectorBoundaryAngles(true).first(), 0.0001)
    }
}
