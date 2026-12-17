package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserLogicTest {

    @Test
    fun sitzungBehaeltNurHttpOhneDoppelteUndBegrenzt() {
        val urls = listOf("https://a.example", "about:blank", "", "https://a.example", "javascript:x", "http://b.example") +
            (1..20).map { "https://t$it.example" }
        val r = BrowserLogic.sessionUrls(urls)
        assertEquals("https://a.example", r[0])
        assertEquals("http://b.example", r[1])
        assertEquals(BrowserLogic.MAX_SESSION_TABS, r.size)
    }

    @Test
    fun sitzungHinUndZurueck() {
        val raw = BrowserLogic.encodeSession(listOf("https://a.example/x?y=1", "https://b.example"))
        assertEquals(listOf("https://a.example/x?y=1", "https://b.example"), BrowserLogic.decodeSession(raw))
        assertTrue(BrowserLogic.decodeSession(null).isEmpty())
        assertTrue(BrowserLogic.decodeSession("  ").isEmpty())
    }

    @Test
    fun bildNameUndTyp() {
        val n = BrowserLogic.imageCacheName("https://x.example/a/b.PNG?v=2")
        assertTrue(n.endsWith(".png"))
        assertEquals(n, BrowserLogic.imageCacheName("https://x.example/a/b.PNG?v=2"))
        assertTrue(BrowserLogic.imageCacheName("https://x.example/bild").endsWith(".jpg"))
        assertEquals("image/png", BrowserLogic.imageMime(n))
        assertEquals("image/jpeg", BrowserLogic.imageMime("a.jpg"))
    }

    @Test
    fun nurHttpIstLadbar() {
        assertTrue(BrowserLogic.isFetchable("https://a.example/i.png"))
        assertFalse(BrowserLogic.isFetchable("data:image/png;base64,AAAA"))
        assertFalse(BrowserLogic.isFetchable("file:///sdcard/a.png"))
    }

    @Test
    fun loeschauswahlOhneHakenIstLeer() {
        assertFalse(ClearOptions().any)
        assertTrue(ClearOptions(cache = true).any)
    }

    @Test
    fun lesezeichenHtmlRundlauf() {
        val html = BookmarkHtml.build(
            listOf(
                Triple("Eins & <Zwei>", "https://a.example/?x=1&y=2", ""),
                Triple("Drei", "https://b.example", "Arbeit"),
                Triple("Vier", "https://c.example", "Arbeit"),
            ),
        )
        val back = BookmarkHtml.parse(html)
        assertEquals(3, back.size)
        assertEquals(ParsedBookmark("Eins & <Zwei>", "https://a.example/?x=1&y=2", ""), back[0])
        assertEquals("Arbeit", back[1].folder)
        assertEquals("Arbeit", back[2].folder)
    }

    @Test
    fun lesezeichenImportAusFremdemFormat() {
        val html = """
            <DL><p>
              <DT><H3 ADD_DATE="1">Ordner A</H3>
              <DL><p>
                <DT><A HREF="https://x.example" ADD_DATE="2">X</A>
              </DL><p>
              <DT><A HREF="javascript:alert(1)">Böse</A>
              <DT><A HREF="https://y.example">Y</A>
            </DL><p>
        """.trimIndent()
        val r = BookmarkHtml.parse(html)
        assertEquals(2, r.size)
        assertEquals("Ordner A", r[0].folder)
        assertEquals("", r[1].folder)
        assertEquals("https://y.example", r[1].url)
    }

    @Test
    fun eigeneSuchvorlagePruefen() {
        assertTrue(BrowserSettings.isValidSearchTemplate("https://suche.example/?q=%s"))
        assertFalse(BrowserSettings.isValidSearchTemplate("https://suche.example/?q="))
        assertFalse(BrowserSettings.isValidSearchTemplate("ftp://x/%s"))
        assertFalse(BrowserSettings.isValidSearchTemplate("javascript:%s"))
    }
}
