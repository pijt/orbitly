package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloaderTest {
    @Test
    fun dateinameOhnePfad() {
        assertEquals("passwd", Downloader.safeFileName("../../etc/passwd"))
        assertEquals("a.txt", Downloader.safeFileName("C:\\x\\a.txt"))
    }

    @Test
    fun unzulaessigeZeichenUndLeerer() {
        assertEquals("a_b_c.pdf", Downloader.safeFileName("a:b*c.pdf"))
        assertEquals("download", Downloader.safeFileName("..."))
        assertEquals("download", Downloader.safeFileName(""))
    }

    @Test
    fun fehlerTexteVerstaendlich() {
        assertTrue(Downloader.errorText(SecurityException()).contains("nicht erlaubt"))
        assertTrue(Downloader.errorText(IllegalArgumentException()).contains("ungültig"))
    }
}

class BrowserTabMediaTest {
    @Test
    fun contentTypeErkennung() {
        assertTrue(BrowserTab.isMediaContentType("video/mp4"))
        assertTrue(BrowserTab.isMediaContentType("Audio/MPEG; charset=x"))
        assertTrue(BrowserTab.isMediaContentType("application/vnd.apple.mpegurl"))
        assertFalse(BrowserTab.isMediaContentType("text/html"))
        assertFalse(BrowserTab.isMediaContentType(null))
    }

    @Test
    fun medienAnfrageErkennung() {
        assertTrue(BrowserTab.looksLikeMediaRequest(mapOf("Range" to "bytes=0-")))
        assertTrue(BrowserTab.looksLikeMediaRequest(mapOf("accept" to "video/webm,*/*")))
        assertFalse(BrowserTab.looksLikeMediaRequest(mapOf("Accept" to "text/css")))
        assertFalse(BrowserTab.looksLikeMediaRequest(null))
    }
}
