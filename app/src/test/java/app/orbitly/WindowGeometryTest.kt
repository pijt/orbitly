package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowGeometryTest {
    @Test fun groesseWirdBegrenzt() {
        assertEquals(240 to 200, WindowGeometry.clampSize(10, 10, 240, 200, 1000, 1000))
        assertEquals(500 to 600, WindowGeometry.clampSize(5000, 5000, 240, 200, 500, 600))
        assertEquals(300 to 300, WindowGeometry.clampSize(300, 300, 240, 200, 1000, 1000))
    }

    @Test fun maximumKleinerAlsMinimumErgibtMinimum() {
        assertEquals(240 to 200, WindowGeometry.clampSize(300, 300, 240, 200, 100, 100))
    }

    @Test fun positionBleibtImBildschirm() {
        assertEquals(0 to 0, WindowGeometry.clampPosition(-50, -5, 400, 600, 1080, 2000))
        assertEquals(680 to 1400, WindowGeometry.clampPosition(900, 1900, 400, 600, 1080, 2000))
    }

    @Test fun andockenNurNahAmRand() {
        assertEquals(0, WindowGeometry.snapAxis(20, 400, 1080, 30))
        assertEquals(680, WindowGeometry.snapAxis(660, 400, 1080, 30))
        assertEquals(300, WindowGeometry.snapAxis(300, 400, 1080, 30))
        assertEquals(0 to 300, WindowGeometry.snap(10, 300, 400, 600, 1080, 2000, 30))
    }

    @Test fun kugelRastetSeitlichEin() {
        assertEquals(0 to 500, WindowGeometry.bubblePosition(100, 500, 56, 1080, 2000))
        assertEquals(1024 to 1944, WindowGeometry.bubblePosition(900, 5000, 56, 1080, 2000))
    }

    @Test fun transparenzBegrenzt() {
        assertEquals(0.2f, WindowGeometry.clampAlpha(0f), 0f)
        assertEquals(1f, WindowGeometry.clampAlpha(3f), 0f)
        assertEquals(0.6f, WindowGeometry.clampAlpha(0.6f), 0f)
    }
}
