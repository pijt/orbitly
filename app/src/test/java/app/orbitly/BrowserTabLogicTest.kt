package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserTabLogicTest {
    @Test
    fun secureNurHttps() {
        assertTrue(BrowserTab.isSecureUrl("https://a.de"))
        assertTrue(BrowserTab.isSecureUrl("HTTPS://a.de"))
        assertFalse(BrowserTab.isSecureUrl("http://a.de"))
        assertFalse(BrowserTab.isSecureUrl(""))
    }

    @Test
    fun htmlWirdMaskiert() {
        assertEquals("&lt;a href=&quot;x&quot;&gt;&amp;&#39;", BrowserTab.htmlEscape("<a href=\"x\">&'"))
    }

    @Test
    fun fehlerseiteEnthaeltMaskierteUrlUndLink() {
        val html = BrowserTab.errorPageHtml("http://a.de/?x=\"<b>", "net::ERR_X")
        assertTrue(html.contains("Erneut versuchen"))
        assertTrue(html.contains("net::ERR_X"))
        assertFalse(html.contains("<b>"))
        assertTrue(html.contains("href=\"http://a.de/?x=&quot;&lt;b&gt;\""))
    }

    @Test
    fun jsStringMaskiertGefaehrlicheZeichen() {
        assertEquals("\"a\\\"b\\\\c\\u003c/script>\\n\"", BrowserTab.jsString("a\"b\\c</script>\n"))
    }

    @Test
    fun blobJsRuftBrueckeMitBase64() {
        val js = BrowserTab.blobFetchJs("blob:https://a.de/1", "x.txt", "text/plain")
        assertTrue(js.contains("fetch(\"blob:https://a.de/1\")"))
        assertTrue(js.contains("AbdBlob.save("))
        assertTrue(js.contains("\"x.txt\""))
    }
}
