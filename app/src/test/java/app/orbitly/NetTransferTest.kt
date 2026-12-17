package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.lang.reflect.Proxy
import javax.net.ssl.SSLSession

class NetTransferTest {
    @Test fun chunkedWirdDekodiert() {
        val raw = "5\r\nHallo\r\n6;x=1\r\n Welt!\r\n0\r\n\r\n"
        val out = ChunkedInputStream(ByteArrayInputStream(raw.toByteArray())).readBytes()
        assertEquals("Hallo Welt!", String(out))
    }

    @Test fun kopfLesen() {
        val head = NetFileSources.readHttpHead(ByteArrayInputStream("HTTP/1.0 200 OK\r\nContent-Length: 3\r\n\r\nabc".toByteArray()))
        assertEquals("HTTP/1.0 200 OK", head[0])
        assertEquals(2, head.size)
    }

    @Test fun kopieFortschrittUndAbbruch() {
        val data = ByteArray(100_000) { 1 }
        val out = ByteArrayOutputStream()
        var last = 0L
        val n = NetFileSources.copy(ByteArrayInputStream(data), out, data.size.toLong(), { d, _ -> last = d }, { false })
        assertEquals(100_000L, n); assertEquals(100_000L, last)
        try {
            NetFileSources.copy(ByteArrayInputStream(data), ByteArrayOutputStream(), -1, null, { true })
            fail()
        } catch (e: NetFileSources.CancelledException) { }
    }

    @Test fun hostPruefungNutztVerifizierer() {
        val session = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SSLSession::class.java)) { _, _, _ -> null } as SSLSession
        assertTrue(NetFileSources.hostMatches("a.de", session, { h, _ -> h == "a.de" }))
        assertFalse(NetFileSources.hostMatches("b.de", session, { h, _ -> h == "a.de" }))
        assertFalse(NetFileSources.hostMatches("b.de", session, { _, _ -> throw IllegalStateException() }))
    }

    @Test fun klartextWarnung() {
        assertNotNull(netPlaintextWarning(NetType.FTP))
        assertNotNull(netPlaintextWarning(NetType.WEBDAV))
        assertNull(netPlaintextWarning(NetType.WEBDAVS))
    }
}
