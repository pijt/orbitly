package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test
import app.orbitly.PlayerGestureMath as M

class PlayerGestureMathTest {
    @Test fun klassifiziert() {
        assertEquals(M.Kind.NONE, M.classify(2f, 3f, 10f, 1000f, 8f))
        assertEquals(M.Kind.SEEK, M.classify(40f, 10f, 10f, 1000f, 8f))
        assertEquals(M.Kind.BRIGHTNESS, M.classify(5f, -40f, 100f, 1000f, 8f))
        assertEquals(M.Kind.VOLUME, M.classify(5f, -40f, 900f, 1000f, 8f))
    }

    @Test fun pegel() {
        assertEquals(0.75f, M.levelAfterDrag(0.5f, -250f, 1000f), 0.001f)
        assertEquals(1f, M.levelAfterDrag(0.9f, -500f, 1000f), 0.001f)
        assertEquals(0f, M.levelAfterDrag(0.1f, 500f, 1000f), 0.001f)
    }

    @Test fun suchen() {
        assertEquals(70_000L, M.seekTarget(10_000, 500f, 1000f, 600_000)) // +60 s
        assertEquals(0L, M.seekTarget(10_000, -1000f, 1000f, 600_000))
        assertEquals(600_000L, M.seekTarget(590_000, 1000f, 1000f, 600_000))
    }

    @Test fun doppeltippen() {
        assertEquals(M.TapZone.BACK, M.tapZone(100f, 900f))
        assertEquals(M.TapZone.TOGGLE, M.tapZone(450f, 900f))
        assertEquals(M.TapZone.FORWARD, M.tapZone(800f, 900f))
        assertEquals(0L, M.skipTarget(5_000, M.TapZone.BACK, 100_000))
        assertEquals(100_000L, M.skipTarget(95_000, M.TapZone.FORWARD, 100_000))
    }

    @Test fun zoomUndTempo() {
        assertEquals(5f, M.clampZoom(9f), 0f)
        assertEquals(1f, M.clampZoom(0.3f), 0f)
        assertEquals(50f, M.clampPan(80f, 2f, 100f), 0f)
        assertEquals(1.25f, M.nextSpeed(1f), 0f)
        assertEquals(0.25f, M.nextSpeed(8f), 0f)
        assertEquals(AspectMode.FIT, AspectMode.ORIGINAL.next())
        assertEquals("1:05:09", M.formatTime(3_909_000))
    }
}
