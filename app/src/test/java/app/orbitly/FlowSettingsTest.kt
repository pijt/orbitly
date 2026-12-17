package app.orbitly

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FlowSettingsTest {
    @Test fun alphaFor() {
        assertEquals(0.8f, FlowDock.alphaFor(false, 0.8f, 0.4f), 0f)
        assertEquals(0.4f, FlowDock.alphaFor(true, 0.8f, 0.4f), 0f)
        assertEquals(0.5f, FlowDock.alphaFor(true, 0.5f, 0.9f), 0f)
        assertEquals(0.3f, FlowDock.alphaFor(false, 0f, 0.4f), 0f)
    }

    @Test fun clamps() {
        assertEquals(5, FlowDock.clampVibrateMs(0))
        assertEquals(100, FlowDock.clampVibrateMs(999))
        assertEquals(1f, FlowDock.clampActiveAlpha(3f), 0f)
    }

    @Test fun visible() {
        assertFalse(FlowDock.visible(true, true))
        assertTrue(FlowDock.visible(true, false))
        assertTrue(FlowDock.visible(false, true))
    }

    @Test fun shapeSymbolKeys() {
        assertEquals(FlowShape.SQUARE, FlowShape.fromKey("square"))
        assertEquals(FlowShape.CIRCLE, FlowShape.fromKey("unbekannt"))
        assertEquals(FlowSymbol.PLUS, FlowSymbol.fromKey("plus"))
        assertEquals(FlowSymbol.DOT, FlowSymbol.fromKey(null))
    }

    @Test fun prefsRoundtripUndListener() {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>()
        var n = 0
        val l = FlowPrefs.register(c) { n++ }
        FlowPrefs.setShape(c, FlowShape.ROUNDED)
        FlowPrefs.setSymbol(c, FlowSymbol.RING)
        FlowPrefs.setAlpha(c, 0.1f)
        FlowPrefs.setVibrate(c, false)
        FlowPrefs.setVibrateMs(c, 500)
        FlowPrefs.setHideOnKeyboard(c, true)
        FlowPrefs.savePos(c, true, 1, 2) // löst keine Meldung aus
        assertEquals(FlowShape.ROUNDED, FlowPrefs.shape(c))
        assertEquals(FlowSymbol.RING, FlowPrefs.symbol(c))
        assertEquals(0.3f, FlowPrefs.alpha(c), 0f)
        assertFalse(FlowPrefs.vibrate(c))
        assertEquals(100, FlowPrefs.vibrateMs(c))
        assertTrue(FlowPrefs.hideOnKeyboard(c))
        assertEquals(6, n)
        FlowPrefs.unregister(c, l)
    }
}
