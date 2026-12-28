package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatThemeTest {
    @Test fun jederAkzentIstHellUndDunkelLesbar() {
        for (a in Accent.entries) for (dark in listOf(false, true)) {
            val c = FloatThemeLogic.readableAccent(argb = a.argb, dark = dark)
            val surface = if (dark) FloatThemeLogic.DARK_SURFACE else FloatThemeLogic.LIGHT_SURFACE
            assertTrue("$a dunkel=$dark Text", FloatThemeLogic.contrast(c, surface) >= FloatThemeLogic.MIN_CONTRAST)
            assertTrue("$a dunkel=$dark Knopf", FloatThemeLogic.contrast(c, FloatThemeLogic.onAccent(c)) >= FloatThemeLogic.MIN_CONTRAST)
        }
    }

    @Test fun kontrastGrenzwerte() {
        assertEquals(21.0, FloatThemeLogic.contrast(FloatThemeLogic.WHITE, FloatThemeLogic.BLACK), 0.01)
        assertEquals(1.0, FloatThemeLogic.contrast(FloatThemeLogic.WHITE, FloatThemeLogic.WHITE), 0.0)
    }

    @Test fun lesbarerAkzentBleibtUnveraendert() {
        assertEquals(Accent.PURPLE.argb, FloatThemeLogic.readableAccent(argb = Accent.PURPLE.argb, dark = false))
    }
}
