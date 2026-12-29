package app.orbitly

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runde 18: Texte der Server-Anmeldung, Herkunftsseite, private Downloads ohne Namen. */
class R18BrowserLogicTest {
    @Test fun anmeldungWarntBeiUnverschluesselterSeite() {
        assertTrue(BrowserTexts.authInsecure("nas.local", "http://nas.local:8080/x", null))
        assertFalse(BrowserTexts.authInsecure("a.de", "https://a.de/x", null))
        // Weiterleitung von http nach https: die Adresse der Seite zählt, nicht die erste Anfrage.
        assertFalse(BrowserTexts.authInsecure("a.de", "https://a.de/x", true))
    }

    @Test fun anmeldungFremderServerZaehltDieLetzteAnfrage() {
        assertTrue(BrowserTexts.authInsecure("bild.de", "https://a.de/", true))
        assertFalse(BrowserTexts.authInsecure("bild.de", "http://a.de/", false))
        assertTrue(BrowserTexts.authInsecure("bild.de", "http://a.de/", null))
        assertTrue(BrowserTexts.authInsecure("bild.de", null, null))
    }

    @Test fun anmeldungErkenntServerDerSeite() {
        assertTrue(BrowserTexts.authSameHost("A.de", "https://a.de:8443/x?y"))
        assertTrue(BrowserTexts.authSameHost("[::1]", "http://[::1]:80/"))
        assertFalse(BrowserTexts.authSameHost("a.de", "https://a.de@boese.example/"))
        assertFalse(BrowserTexts.authSameHost("a.de", "https://a.de.boese.example/"))
        assertFalse(BrowserTexts.authSameHost("", ""))
    }

    @Test fun anmeldungNenntServerUndSeite() {
        val t = BrowserTexts.authText("login.example", "http://seite.example/a")
        assertTrue(t.contains("login.example"))
        assertTrue(t.contains("http://seite.example"))
    }

    @Test fun herkunftsseite() {
        assertEquals("https://a.de/v?x=1", BrowserLogic.refererFor("https://a.de/v?x=1#t", "https://cdn.de/a.mp4"))
        assertEquals("https://a.de/v", BrowserLogic.refererFor("https://ich:geheim@a.de/v", "https://cdn.de/a.mp4"))
        assertEquals("https://a.de/@name", BrowserLogic.refererFor("https://a.de/@name", "https://cdn.de/a.mp4"))
        assertNull(BrowserLogic.refererFor("https://a.de/", "http://cdn.de/a.mp4"))
        assertNull(BrowserLogic.refererFor("https://a.de/a.mp4#x", "https://a.de/a.mp4"))
        assertNull(BrowserLogic.refererFor("about:blank", "https://a.de/a.mp4"))
        assertNull(BrowserLogic.refererFor(null, "https://a.de/a.mp4"))
    }

    @Test fun privateTabsLassenSichNichtZurueckholen() {
        assertTrue(BrowserLogic.canReopen(false, "https://a.de"))
        assertFalse(BrowserLogic.canReopen(true, "https://a.de"))
        assertFalse(BrowserLogic.canReopen(false, "about:blank"))
    }

    @Test fun wiederholterAbsturzLaedtNichtVonSelbst() {
        assertFalse(BrowserLogic.crashedAgain(null, 5))
        assertTrue(BrowserLogic.crashedAgain(1_000, 30_000))
        assertFalse(BrowserLogic.crashedAgain(1_000, 100_000))
    }

    @Test fun privateDownloadTexteNennenKeinenNamen() {
        val name = "Geheim.pdf"
        for (m in listOf(
            "„Geheim (1).pdf“ konnte nicht gespeichert werden. Bitte den Zielordner prüfen.",
            "Der Zielordner „Geheim“ konnte nicht angelegt werden. Bitte einen anderen Ordner wählen.",
            "Die Datei „Geheim.pdf“ konnte nicht gespeichert werden.",
            "geheim.pdf: Fehler",
        )) assertFalse(m, DownloadPrivateLogic.message(m, true, name).contains("geheim", ignoreCase = true))
        assertEquals("Der Server antwortet nicht.", DownloadPrivateLogic.message("Der Server antwortet nicht.", true, name))
        assertEquals("Heruntergeladen", DownloadPrivateLogic.message("Heruntergeladen: Geheim.pdf (3 B)", false, name))
    }

    @Test fun privaterDownloadMeldetWederImFortschrittNochImErgebnisDenNamen() {
        val seen = ArrayList<OpProgress>()
        val ctx = JobContext(1, { seen.add(it) }, { false }, { System.currentTimeMillis() })
        val work: JobWork = { c ->
            c.bytes(5, 10, "Geheim.pdf")
            JobOutcome("Heruntergeladen: Geheim.pdf", payload = "/x/Geheim.pdf")
        }
        val r = runBlocking { DownloadPrivateLogic.withoutNames("Geheim.pdf", work)(ctx) }
        assertEquals(5L, seen.single().doneBytes)
        assertEquals("", seen.single().current)
        assertFalse(r.message.contains("Geheim"))
        assertEquals("Zielpfad bleibt für „Öffnen“", "/x/Geheim.pdf", r.payload)
    }

    @Test fun listeZeigtNamenNurImPrivatModus() {
        assertEquals("a.pdf", DownloadPrivateLogic.listTitle("Download", "a.pdf", true))
        assertEquals("Download", DownloadPrivateLogic.listTitle("Download", "a.pdf", false))
        assertEquals("b.pdf", DownloadPrivateLogic.listTitle("b.pdf", "a.pdf", true))
    }
}
