package app.orbitly

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShiftMatcherTest {
    private val w = 60
    private val bandH = 300

    private fun rowColor(y: Int): Int {
        val h = (y * 2654435761L).toInt()
        return Color.rgb((h ushr 16) and 255, (h ushr 8) and 255, h and 255)
    }

    /** Bild a: Zeile y hat eine eindeutige Farbe. Bild b: Inhalt um [shift] Zeilen nach oben gerutscht. */
    private fun frames(shift: Int): Pair<IntArray, IntArray> {
        val a = IntArray(w * bandH) { rowColor(it / w) }
        val stripTop = ShiftMatcher.stripTop(bandH)
        val strip = IntArray(w * ShiftMatcher.STRIP_H) { rowColor(stripTop + it / w + shift) }
        return a to strip
    }

    @Test
    fun findetEchtenVersatzStattWischweg() {
        val (a, strip) = frames(90)
        assertEquals(90, ShiftMatcher.find(a, strip, w, bandH, nominal = 120))
    }

    @Test
    fun ohneTrefferGiltDerWischweg() {
        val a = IntArray(w * bandH) { Color.BLACK }
        val strip = IntArray(w * ShiftMatcher.STRIP_H) { Color.WHITE }
        assertEquals(120, ShiftMatcher.find(a, strip, w, bandH, nominal = 120))
    }

    @Test
    fun passendeBilderSindSicher() {
        val (a, strip) = frames(90)
        assertEquals(ShiftMatcher.Match(90, certain = true), ShiftMatcher.match(a, strip, w, bandH, nominal = 120))
    }

    @Test
    fun unpassendeBilderSindUnsicher() {
        val a = IntArray(w * bandH) { Color.BLACK }
        val strip = IntArray(w * ShiftMatcher.STRIP_H) { Color.WHITE }
        assertEquals(ShiftMatcher.Match(120, certain = false), ShiftMatcher.match(a, strip, w, bandH, nominal = 120))
    }

    @Test
    fun leererStreifenIstUnsicher() {
        // Weiß auf Weiß passt überall: Der Wischweg ist dann nur geraten.
        val a = IntArray(w * bandH) { Color.WHITE }
        val strip = IntArray(w * ShiftMatcher.STRIP_H) { Color.WHITE }
        assertEquals(ShiftMatcher.Match(120, certain = false), ShiftMatcher.match(a, strip, w, bandH, nominal = 120))
    }

    @Test
    fun andererStreifenFindetDenVersatz() {
        val a = IntArray(w * bandH) { rowColor(it / w) }
        for (stripTop in ShiftMatcher.stripTops(bandH)) {
            val strip = IntArray(w * ShiftMatcher.STRIP_H) { rowColor(stripTop + it / w + 90) }
            assertEquals(
                ShiftMatcher.Match(90, certain = true),
                ShiftMatcher.match(a, strip, w, bandH, nominal = 120, stripTop = stripTop),
            )
        }
    }

    @Test
    fun zuKleinesBandGibtWischweg() {
        assertEquals(5, ShiftMatcher.find(IntArray(0), IntArray(0), w, 40, nominal = 5))
    }

    @Test
    fun screenshotDateiname() {
        val saved = TimeZone.getDefault()
        val savedLocale = Locale.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            assertEquals("Orbitly_20231114_221320.png", ScreenshotStore.imageName(Date(1_700_000_000_000L)))
        } finally {
            TimeZone.setDefault(saved)
            Locale.setDefault(savedLocale)
        }
    }
}
