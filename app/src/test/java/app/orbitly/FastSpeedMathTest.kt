package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FastSpeedMathTest {
    @Test fun ganzeBreiteNachLinksErreichtMinimum() =
        assertEquals(0.2f, FastSpeedMath.afterSwipe(8f, -1000f, 1000f), 0.001f)

    @Test fun ganzeBreiteNachRechtsErreichtMaximum() =
        assertEquals(8f, FastSpeedMath.afterSwipe(0.2f, 1000f, 1000f), 0.001f)

    @Test fun ohneWischenBleibtDasTempo() =
        assertEquals(2f, FastSpeedMath.afterSwipe(2f, 0f, 1000f), 0.001f)

    @Test fun rechtsIstSchnellerLinksLangsamer() {
        assertTrue(FastSpeedMath.afterSwipe(2f, 100f, 1000f) > 2f)
        assertTrue(FastSpeedMath.afterSwipe(2f, -100f, 1000f) < 2f)
    }

    @Test fun werteLiegenImBereichUndAufRasterschritten() {
        for (dx in -3000..3000 step 37) {
            val v = FastSpeedMath.afterSwipe(2f, dx.toFloat(), 1000f)
            assertTrue(v in 0.2f..8f)
        }
        assertEquals(0.35f, FastSpeedMath.round(0.3537f), 0.0001f)
        assertEquals(1.3f, FastSpeedMath.round(1.28f), 0.0001f)
    }

    @Test fun leistenPositionIstLogarithmisch() {
        assertEquals(0f, FastSpeedMath.fraction(0.2f), 0.001f)
        assertEquals(1f, FastSpeedMath.fraction(8f), 0.001f)
        assertEquals(0.5f, FastSpeedMath.fraction(Math.sqrt(0.2 * 8.0).toFloat()), 0.001f)
    }
}
