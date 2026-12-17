package app.orbitly

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DownloadsLogicTest {
    private fun item(id: Long, status: Int) = DownloadItem(id, "n$id", status, 100, 50, null, 0)

    @Test
    fun anteilUndGroesse() {
        assertEquals(0.5f, DownloadsLogic.fraction(50, 100)!!, 0.001f)
        assertNull(DownloadsLogic.fraction(10, -1))
        assertEquals(1f, DownloadsLogic.fraction(200, 100)!!, 0.001f)
        assertEquals("512 B", DownloadsLogic.formatSize(512))
        assertEquals("1,5 KB", DownloadsLogic.formatSize(1536))
    }

    @Test
    fun sortierungLaufendeZuerst() {
        val s = DownloadsLogic.sorted(listOf(item(1, DownloadsLogic.RUNNING), item(3, DownloadsLogic.SUCCESSFUL), item(2, DownloadsLogic.SUCCESSFUL)))
        assertEquals(listOf(1L, 3L, 2L), s.map { it.id })
        assertTrue(DownloadsLogic.isActive(DownloadsLogic.PAUSED))
        assertFalse(DownloadsLogic.isActive(DownloadsLogic.FAILED))
    }

    @Test
    fun statusTexte() {
        assertEquals("Fehlgeschlagen", DownloadsLogic.statusText(DownloadsLogic.FAILED, 0, 0))
        assertTrue(DownloadsLogic.statusText(DownloadsLogic.RUNNING, 1024, 2048).startsWith("Lädt"))
    }

    @Test
    fun urlValidierung() {
        assertEquals("https://a.de/x.zip", Downloader.validHttpUrl(" https://a.de/x.zip "))
        assertNull(Downloader.validHttpUrl("file:///sdcard/x"))
        assertNull(Downloader.validHttpUrl("content://a/b"))
        assertNull(Downloader.validHttpUrl("javascript:alert(1)"))
        assertNull(Downloader.validHttpUrl("https://"))
        assertNull(Downloader.validHttpUrl("https://a.de/" + "x".repeat(2100)))
        assertNull(Downloader.validHttpUrl(null))
    }

    @Test
    fun urlAusGeteiltemText() {
        assertEquals("https://a.de/x.pdf", Downloader.firstUrlIn("Schau mal: https://a.de/x.pdf."))
        assertNull(Downloader.firstUrlIn("kein Link"))
        assertNull(Downloader.firstUrlIn(null))
    }

    @Test
    fun dataUrl() {
        val b = Downloader.parseDataUrl("data:text/plain;base64,SGFsbG8=")
        assertNotNull(b)
        assertEquals("text/plain", b!!.mime)
        assertArrayEquals("Hallo".toByteArray(), b.bytes)
        val p = Downloader.parseDataUrl("data:text/plain,a%20b+c")
        assertEquals("a b+c", String(p!!.bytes))
        assertNull(Downloader.parseDataUrl("data:text/plain;base64,###"))
        assertNull(Downloader.parseDataUrl("https://a.de"))
        assertNull(Downloader.parseDataUrl("data:text/plain"))
    }

    @Test
    fun dateiendungErgaenzen() {
        assertEquals("bild.png", Downloader.nameWithExtension("bild", "png"))
        assertEquals("bild.jpg", Downloader.nameWithExtension("bild.jpg", "png"))
        assertEquals("bild", Downloader.nameWithExtension("bild", null))
    }
}
