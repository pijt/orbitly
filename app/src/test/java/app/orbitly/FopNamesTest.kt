package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FopNamesTest {
    @Test
    fun ungueltigeNamen() {
        for (n in listOf("", "  ", ".", "..", "a/b", "a\nb", "ä".repeat(128))) assertNotNull("[$n]", FopNames.problem(n))
        for (n in listOf("a.txt", " a ", ".nomedia", "ä".repeat(127), "Version 1.2")) assertNull("[$n]", FopNames.problem(n))
    }

    @Test
    fun geaenderteEndungWirdGemeldet() {
        assertTrue(".jpg" in FopNames.hint("Bild.jpg", "Bild", true)!!)
        assertTrue(".jpg" in FopNames.hint("Bild.jpg", "Bild.png", true)!!)
        assertNull(FopNames.hint("Bild.jpg", "Urlaub.JPG", true))
        assertNull(FopNames.hint("Bild.jpg", "Bild", false))
        assertNull(FopNames.hint("Version 1.2", "Version 1.3", true))
    }

    @Test
    fun hinweisAufSonderzeichenUndPunkt() {
        assertTrue("?" in FopNames.hint("a", "wer?", false)!!)
        assertNull(FopNames.hint("wer?", "wer? 2", false))
        assertNotNull(FopNames.hint("a", ".a", false))
        assertNull(FopNames.hint(".a", ".b", false))
    }

    @Test
    fun vorauswahlOhneEndung() {
        assertEquals(4, FopNames.stemEnd("Bild.jpg"))
        assertEquals(11, FopNames.stemEnd("Version 1.2"))
        assertEquals(8, FopNames.stemEnd(".nomedia"))
        assertEquals(0, FopNames.stemEnd(""))
    }
}
