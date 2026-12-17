package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserR10ETest {

    @Test
    fun zoomSchritteHochUndRunter() {
        assertEquals(110, BrowserLogic.nextZoom(100, true))
        assertEquals(90, BrowserLogic.nextZoom(100, false))
        assertEquals(110, BrowserLogic.nextZoom(105, true))
        assertEquals(100, BrowserLogic.nextZoom(105, false))
    }

    @Test
    fun zoomBleibtImBereich() {
        assertEquals(300, BrowserLogic.nextZoom(300, true))
        assertEquals(50, BrowserLogic.nextZoom(50, false))
        assertEquals(50, BrowserLogic.clampZoom(0))
        assertEquals(300, BrowserLogic.clampZoom(999))
    }

    @Test
    fun desktopUmschaltenAendertNurDesktop() {
        val a = SiteSettings(adblock = true, javascript = false, desktop = false, dark = true)
        val b = BrowserLogic.toggleDesktop(a)
        assertTrue(b.desktop)
        assertEquals(a.copy(desktop = true), b)
        assertFalse(BrowserLogic.toggleDesktop(b).desktop)
    }

    @Test
    fun tabUntertitel() {
        assertEquals("a.example/x", BrowserLogic.tabSubtitle("https://a.example/x/"))
        assertEquals("Leer", BrowserLogic.tabSubtitle(""))
    }

    @Test
    fun zurueckSchliesstTabUebersichtVorSeite() {
        assertEquals(BackStep.SHEET, BackLogic.next(false, false, BrowserController.TAB_SHEET, false, false, true, 3))
    }
}
