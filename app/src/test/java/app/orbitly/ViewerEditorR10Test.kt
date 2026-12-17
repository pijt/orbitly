package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test

class ViewerEditorR10Test {
    @Test
    fun schriftgroesseBleibtInGrenzen() {
        assertEquals(14, EditorFontLogic.step(13, 1))
        assertEquals(EditorFontLogic.MIN, EditorFontLogic.step(EditorFontLogic.MIN, -1))
        assertEquals(EditorFontLogic.MAX, EditorFontLogic.step(EditorFontLogic.MAX, 1))
    }

    @Test
    fun diashowSchaltetMitUmbruchWeiter() {
        assertEquals(1, SlideshowLogic.next(3, 0))
        assertEquals(0, SlideshowLogic.next(3, 2))
        assertEquals(-1, SlideshowLogic.next(0, 0))
    }
}
