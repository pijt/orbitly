package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class JobErrorTextTest {
    @Test
    fun netzwerkfehlerOhneRohtext() {
        val raw = listOf(
            UnknownHostException("Unable to resolve host \"nas\""),
            ConnectException("failed to connect to /192.0.2.1 (port 21): ECONNREFUSED"),
            SocketTimeoutException("timeout"),
            SSLHandshakeException("Trust anchor for certification path not found."),
        )
        for (e in raw) {
            val text = JobErrorText.describe(e)
            assertFalse(text, e.message!! in text)
            assertTrue(text, "Bitte" in text)
        }
    }

    @Test
    fun systemtexteWerdenUebersetzt() {
        assertTrue("Speicherplatz" in JobErrorText.describe(IOException("write failed: ENOSPC (No space left on device)")))
        assertTrue("Kein Zugriff" in JobErrorText.describe(FileNotFoundException("/x/y: open failed: EACCES (Permission denied)")))
        assertTrue("nicht gefunden" in JobErrorText.text("open failed: ENOENT (No such file or directory)"))
        assertTrue("schreibgeschützt" in JobErrorText.text("mv: Read-only file system"))
    }

    @Test
    fun eigeneMeldungenBleibenUndLeeresWirdErklaert() {
        assertEquals("Ordner nicht lesbar", JobErrorText.describe(IOException("Ordner nicht lesbar")))
        assertEquals(JobErrorText.UNKNOWN, JobErrorText.describe(IOException()))
        assertEquals(JobErrorText.UNKNOWN, JobErrorText.text("  "))
    }

    @Test
    fun anmeldungUndServerantwortNennenDenNaechstenSchritt() {
        assertTrue("Passwort" in JobErrorText.network(IOException("Anmeldung fehlgeschlagen")))
        assertTrue("Port" in JobErrorText.network(IOException("Ungültige Antwort: SSH-2.0")))
        assertTrue("503" in JobErrorText.network(IOException("Serverfehler 503")))
        assertEquals("Ordner nicht gefunden", JobErrorText.network(IOException("Ordner nicht gefunden")))
    }

    @Test
    fun httpCodesBleibenSichtbar() {
        for (c in listOf(401, 403, 404, 410, 418, 429, 500, 503)) assertTrue("$c" in JobErrorText.http(c))
    }

    @Test
    fun zusammenfassungNenntAnzahl() {
        assertEquals("", JobErrorText.summary(emptyList()))
        assertEquals("Fehler: a", JobErrorText.summary(listOf("a")))
        assertEquals("3 Fehler, der erste: a", JobErrorText.summary(listOf("a", "b", "c")))
    }

    @Test
    fun ergebnisMitMehrerenFehlern() {
        val o = JobOutcome.fromOpResult(OpResult(5, 0, listOf("a", "b"), emptyList()), "Kopiert")
        assertEquals("Kopiert: 5. 2 Fehler, der erste: a", o.message)
        assertFalse(o.failed)
    }
}
