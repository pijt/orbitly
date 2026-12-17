package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowGeometryR4Test {
    @Test fun verschiebezoneNurMitSichtbarerKopfzeile() {
        assertEquals(120, WindowGeometry.moveZone(true, 120))
        assertEquals(40, WindowGeometry.moveZone(false, 120))
        assertEquals(1, WindowGeometry.moveZone(false, 1))
    }

    @Test fun groesseVonLinks() {
        // rechte Kante (100+400=500) bleibt fest
        assertEquals(50 to 450, WindowGeometry.resizeFromLeft(100, 400, -50, 200))
        assertEquals(300 to 200, WindowGeometry.resizeFromLeft(100, 400, 300, 200))
        // nicht über den linken Bildschirmrand hinaus
        assertEquals(0 to 500, WindowGeometry.resizeFromLeft(100, 400, -300, 200))
    }

    @Test fun speichernNurMitGueltigenMassen() {
        assertTrue(WindowGeometry.boundsSavable(300, 400))
        assertFalse(WindowGeometry.boundsSavable(-1, 400))
        assertFalse(WindowGeometry.boundsSavable(300, 0))
    }

    @Test fun schmaleKopfzeileKompakt() {
        assertTrue(WindowChromeLogic.compactHeader(300f))
        assertFalse(WindowChromeLogic.compactHeader(360f))
    }
}
