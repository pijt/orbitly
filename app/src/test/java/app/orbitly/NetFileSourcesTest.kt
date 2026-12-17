package app.orbitly

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetFileSourcesTest {

    private val now = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear(); set(2026, Calendar.DECEMBER, 9, 12, 0)
    }.timeInMillis

    @Test
    fun ftpUnixList() {
        val txt = """
            total 12
            drwxr-xr-x   2 ftp ftp      4096 Jan 12  2024 Bilder
            -rw-r--r--   1 ftp ftp      1234 Dec 01 10:30 a b.txt
            lrwxrwxrwx   1 ftp ftp         3 Jan 01  2020 link -> bilder
            drwxr-xr-x   2 ftp ftp      4096 Jan 12  2024 .
            drwxr-xr-x   2 ftp ftp      4096 Jan 12  2024 ..
        """.trimIndent()
        val l = NetFileSources.parseFtpList(txt, "/pub", now)
        assertEquals(listOf("Bilder", "a b.txt", "link"), l.map { it.name })
        assertTrue(l[0].isDir)
        assertEquals("/pub/Bilder", l[0].path)
        assertEquals(1234L, l[1].size)
        assertFalse(l[1].isDir)
        assertTrue(l[1].modified > 0)
    }

    @Test
    fun ftpFutureTimeBelongsToLastYear() {
        val l = NetFileSources.parseFtpList("-rw-r--r-- 1 u g 5 Dec 20 10:00 x", "/", now)
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = l[0].modified }
        assertEquals(2025, c.get(Calendar.YEAR))
    }

    @Test
    fun ftpDosList() {
        val txt = "01-12-24  03:15PM       <DIR>          Ordner\r\n01-12-24  03:15PM              2048 Datei.txt\r\n"
        val l = NetFileSources.parseFtpList(txt, "/", now)
        assertEquals(listOf("Ordner", "Datei.txt"), l.map { it.name })
        assertTrue(l[0].isDir)
        assertEquals(2048L, l[1].size)
        assertEquals("/Datei.txt", l[1].path)
    }

    @Test
    fun pasvPort() {
        assertEquals(5 * 256 + 6, NetFileSources.parsePasvPort("227 Entering Passive Mode (1,2,3,4,5,6)."))
        assertNull(NetFileSources.parsePasvPort("500 nein"))
    }

    @Test
    fun propfind() {
        val xml = """<?xml version="1.0"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response><d:href>/dav/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
              <d:response><d:href>/dav/Mein%20Ordner/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
              <d:response><d:href>http://h/dav/a%20b.txt</d:href><d:propstat><d:prop>
                <d:resourcetype/><d:getcontentlength>42</d:getcontentlength>
                <d:getlastmodified>Mon, 01 Jan 2024 10:00:00 GMT</d:getlastmodified></d:prop></d:propstat></d:response>
            </d:multistatus>"""
        val l = NetFileSources.parsePropfind(xml, "/dav/")
        assertEquals(listOf("Mein Ordner", "a b.txt"), l.map { it.name })
        assertTrue(l[0].isDir)
        assertEquals("/dav/Mein Ordner", l[0].path)
        assertEquals(42L, l[1].size)
        assertEquals("/dav/a b.txt", l[1].path)
        assertEquals(1704103200000L, l[1].modified)
    }

    @Test
    fun encodePath() {
        assertEquals("/dav/a%20b/%C3%A4.txt", NetFileSources.encodePath("/dav/a b/ä.txt"))
    }

    @Test
    fun connectionJsonRoundTripOhnePasswort() {
        val c = NetConnection(name = "Server", type = NetType.WEBDAVS, host = "h.example", user = "user")
        val j = c.toJson()
        assertFalse(j.has("password"))
        assertEquals(c, NetConnection.fromJson(JSONObject(j.toString())))
        assertEquals(443, c.port)
        assertNotNull(c.id)
    }
}
