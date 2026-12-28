package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class BrowserTextsTest {
    @Test
    fun fehlerseitenUnterscheidenUrsachen() {
        assertEquals("Keine Internetverbindung", BrowserTexts.errorPage(-2, "net::ERR_INTERNET_DISCONNECTED").title)
        assertEquals("Adresse nicht gefunden", BrowserTexts.errorPage(-2, "net::ERR_NAME_NOT_RESOLVED").title)
        assertEquals("Die Seite antwortet nicht", BrowserTexts.errorPage(-8, null).title)
        assertEquals("Keine sichere Verbindung", BrowserTexts.errorPage(-11, null).title)
    }

    @Test
    fun fehlerseitenZeigenKeineTechnischenTexte() {
        for (code in -16..0) {
            val p = BrowserTexts.errorPage(code, "net::ERR_X")
            assertFalse((p.title + p.hint).contains("ERR_"))
        }
    }

    @Test
    fun zertifikatsseiteNenntGrundUndSchutz() {
        assertTrue(BrowserTexts.certificatePage(1).hint.contains("abgelaufen"))
        for (primary in 0..5) assertTrue(BrowserTexts.certificatePage(primary).hint.contains("nicht geöffnet"))
    }

    @Test
    fun gleicheAdresse() {
        assertTrue(BrowserTexts.sameAddress("https://a.example/", "http://a.example#x"))
        assertFalse(BrowserTexts.sameAddress("https://a.example/bild.png", "https://a.example/"))
        assertFalse(BrowserTexts.sameAddress(null, "https://a.example"))
    }

    @Test
    fun berechtigungsfrageNenntSeiteUndZugriff() {
        assertEquals(
            "meet.example möchte auf deine Kamera und dein Mikrofon zugreifen.",
            BrowserTexts.permissionText("https://meet.example/", listOf("Kamera", "Mikrofon")),
        )
        assertEquals("http://a.example:8080", BrowserTexts.siteName("http://a.example:8080/x"))
        assertEquals("Diese Seite", BrowserTexts.siteName(""))
    }

    @Test
    fun schonErteilteRechteZaehlenMit() {
        assertEquals(
            mapOf("kamera" to true, "mikro" to true),
            BrowserPermLogic.merge(listOf("kamera", "mikro"), listOf("mikro"), mapOf("mikro" to true)),
        )
        // Abgelehnt oder ohne Ergebnis bleibt verweigert.
        assertEquals(
            mapOf("kamera" to true, "mikro" to false),
            BrowserPermLogic.merge(listOf("kamera", "mikro"), listOf("mikro"), emptyMap()),
        )
    }

    @Test
    fun downloadFehlerInAlltagssprache() {
        assertTrue(BrowserTexts.downloadFailure(UnknownHostException("a.example")).contains("Internetverbindung"))
        assertTrue(BrowserTexts.downloadFailure(SocketTimeoutException("timeout")).contains("antwortet nicht"))
        assertTrue(BrowserTexts.downloadFailure(IOException("write failed: ENOSPC")).contains("Speicher ist voll"))
        assertFalse(BrowserTexts.downloadFailure(IOException("Connection reset")).contains("reset"))
        assertTrue(DownloadsLogic.statusText(DownloadsLogic.FAILED, 0, 0, 404).contains("nicht mehr"))
        assertTrue(DownloadsLogic.statusText(DownloadsLogic.PAUSED, 0, 0, 2).contains("Internetverbindung"))
    }

    @Test
    fun ordnerVerstaendlich() {
        assertEquals("Downloads/Orbitly", DownloadsLogic.friendlyFolder("/storage/emulated/0/Download/Orbitly/a.zip"))
        assertEquals("Interner Speicher", DownloadsLogic.friendlyFolder("/storage/emulated/0/a.zip"))
        assertEquals("Interner Speicher/Movies", DownloadsLogic.friendlyFolder("/sdcard/Movies/a.mp4"))
        assertEquals("/storage/1234-ABCD/x", DownloadsLogic.friendlyFolder("/storage/1234-ABCD/x/a.zip"))
        assertTrue(DownloadsLogic.isAppPrivate("/storage/emulated/0/Android/data/app.x/files/Download/a.ts"))
        assertNull(DownloadsLogic.failureText(1000))
    }
}
