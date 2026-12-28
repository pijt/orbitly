package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class R16PrivateLogicTest {
    @Test fun sehrWeiteMuster() {
        for (p in listOf("*", "**", "*.*", "*a*", "a", "e*", " * ")) assertTrue(p, HideRulesLogic.isBroadPattern(p))
        for (p in listOf("", ".mkv", "*.mkv", "*.c", "geheim", "Urlaub*.jpg", "a?.txt", "?.txt")) assertFalse(p, HideRulesLogic.isBroadPattern(p))
    }

    @Test fun beispielAusDerHilfePasst() {
        assertTrue(HideRulesLogic.matchesName("Urlaub1.jpg", "Urlaub*.jpg"))
        assertTrue(HideRulesLogic.matchesName("Urlaub-Strand.jpg", "Urlaub*.jpg"))
        assertFalse(HideRulesLogic.matchesName("Mein Urlaub.jpg", "Urlaub*.jpg"))
    }

    @Test fun musterWirdErklaert() {
        assertEquals("Trifft alle Dateien und Ordner.", HideRulesLogic.describePattern("*"))
        assertEquals("Trifft alle Dateien und Ordner, deren Name auf „.mkv“ endet.", HideRulesLogic.describePattern("*.mkv"))
        assertEquals("Trifft alle Dateien und Ordner, deren Name auf „.mkv“ endet.", HideRulesLogic.describePattern(" .mkv "))
        assertTrue(HideRulesLogic.describePattern("geheim").contains("„geheim“ im Namen"))
        assertTrue(HideRulesLogic.describePattern("Urlaub*.jpg").contains("ganzer Name"))
        assertEquals("", HideRulesLogic.describePattern(" "))
    }

    @Test fun webseitenEingabe() {
        assertTrue(HideRulesLogic.isValidDomain("https://www.beispiel.de/x"))
        assertFalse(HideRulesLogic.isValidDomain("https://"))
        assertFalse(HideRulesLogic.isValidDomain("zwei wörter"))
        assertTrue(HideRulesLogic.isBroadDomain("de"))
        assertFalse(HideRulesLogic.isBroadDomain("beispiel.de"))
    }

    @Test fun zeichenDieNichtInsDateiformatPassen() {
        val latin = TextEditorLogic.decode(byteArrayOf('M'.code.toByte(), 0xFC.toByte())).charset
        assertTrue(TextEditorLogic.canEncode("Müll €", latin))
        assertFalse(TextEditorLogic.canEncode("Smiley 😀", latin))
        assertTrue(TextEditorLogic.canEncode("Smiley 😀", Charsets.UTF_8))
    }

    @Test fun fehlermeldungOhneTechnischenText() {
        assertFalse(TextEditorLogic.saveErrorMessage(java.io.IOException("xyz-intern")).contains("xyz-intern"))
    }

    @Test fun einzahlUndMehrzahl() {
        assertEquals("1 Eintrag", clipCountText(1))
        assertEquals("0 Einträge", clipCountText(0))
    }
}
