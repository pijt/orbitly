package app.orbitly

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowChromeLogicTest {
    @Test fun zeigtKopfzeileNormal() = assertTrue(WindowChromeLogic.showChrome(true, false, true))
    @Test fun versteckeBeiAusgeblendetenLeisten() = assertFalse(WindowChromeLogic.showChrome(true, false, false))
    @Test fun versteckeOhneTitelleiste() = assertFalse(WindowChromeLogic.showChrome(false, false, true))
    @Test fun streifenTippZeigtKurz() = assertTrue(WindowChromeLogic.showChrome(false, true, true))
    @Test fun streifenTippBeiVersteckteLeistenBleibtAus() = assertFalse(WindowChromeLogic.showChrome(false, true, false))
}
