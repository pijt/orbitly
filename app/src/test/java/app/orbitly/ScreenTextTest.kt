package app.orbitly

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenTextTest {
    @Test
    fun gleicheZeileMitLeerzeichenNeueZeileMitUmbruch() {
        val boxes = listOf(
            PickBox("Zweite Zeile", Rect(0, 200, 300, 240)),
            PickBox("Welt", Rect(110, 105, 200, 145)),
            PickBox("Hallo", Rect(0, 100, 100, 140)),
        )
        assertEquals("Hallo Welt\nZweite Zeile", ScreenText.join(boxes))
    }

    @Test
    fun leereAuswahlGibtLeerenText() {
        assertEquals("", ScreenText.join(emptyList()))
    }

    @Test
    fun einzelnerAbschnitt() {
        assertEquals("Nur das", ScreenText.join(listOf(PickBox("Nur das", Rect(0, 0, 10, 10)))))
    }

    @Test
    fun versetzteOberkantenBehaltenLeseReihenfolge() {
        val boxes = listOf(
            PickBox("Welt", Rect(110, 98, 200, 138)),
            PickBox("Hallo", Rect(0, 104, 100, 144)),
            PickBox("du", Rect(210, 100, 240, 140)),
            PickBox("Neu", Rect(0, 200, 50, 240)),
        )
        assertEquals("Hallo Welt du\nNeu", ScreenText.join(boxes))
    }
}
