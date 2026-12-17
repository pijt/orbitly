package app.orbitly

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrowserSettingsTest {

    @Before
    fun setUp() {
        BrowserSettings.load(ApplicationProvider.getApplicationContext())
        BrowserSettings.updateEngine(SearchEngine.DUCKDUCKGO)
        BrowserSettings.updateHomepage("")
    }

    @Test
    fun suchbegriffWirdZurSuche() {
        assertEquals("https://duckduckgo.com/?q=hallo+welt", BrowserSettings.resolveInput("hallo welt"))
        assertEquals("https://duckduckgo.com/?q=wetter", BrowserSettings.resolveInput("wetter"))
    }

    @Test
    fun domainBekommtHttps() {
        assertEquals("https://example.com", BrowserSettings.resolveInput("example.com"))
        assertEquals("https://example.com/pfad?x=1", BrowserSettings.resolveInput("example.com/pfad?x=1"))
    }

    @Test
    fun lokaleAdressenBekommenHttp() {
        assertEquals("http://192.168.1.5:8080", BrowserSettings.resolveInput("192.168.1.5:8080"))
        assertEquals("http://nas.local", BrowserSettings.resolveInput("nas.local"))
        assertEquals("http://localhost:3000/x", BrowserSettings.resolveInput("localhost:3000/x"))
    }

    @Test
    fun vollstaendigeAdresseBleibt() {
        assertEquals("http://nas.lan/seite", BrowserSettings.resolveInput("http://nas.lan/seite"))
        assertEquals("about:blank", BrowserSettings.resolveInput("about:blank"))
    }

    @Test
    fun leereEingabeFuehrtZurStartseite() {
        assertEquals("https://duckduckgo.com", BrowserSettings.resolveInput("   "))
        BrowserSettings.updateHomepage("https://start.example")
        assertEquals("https://start.example", BrowserSettings.resolveInput(""))
    }

    @Test
    fun suchmaschineWirdBeachtet() {
        BrowserSettings.updateEngine(SearchEngine.GOOGLE)
        assertEquals("https://www.google.com/search?q=a+b", BrowserSettings.resolveInput("a b"))
        assertEquals("https://www.google.com", BrowserSettings.startUrl())
    }

    @Test
    fun seitenEinstellungenWerdenGespeichert() {
        val value = SiteSettings(adblock = false, javascript = true, desktop = true, dark = true)
        BrowserSettings.setSite("zq-site.example", value)
        assertEquals(value, BrowserSettings.siteFor("zq-site.example"))
        BrowserSettings.resetSite("zq-site.example")
        assertEquals(
            SiteSettings(BrowserSettings.adblockDefault, true, BrowserSettings.desktopDefault, false),
            BrowserSettings.siteFor("zq-site.example"),
        )
    }

    @Test
    fun unbekannteSeiteBekommtStandard() {
        assertEquals(
            SiteSettings(BrowserSettings.adblockDefault, true, BrowserSettings.desktopDefault, false),
            BrowserSettings.siteFor("zq-unbekannt.example"),
        )
    }

    @Test
    fun leistenSchalterWerdenGespeichert() {
        BrowserSettings.updateCompact(true)
        BrowserSettings.updateAutohideBars(true)
        BrowserSettings.updateFullscreenReading(true)
        BrowserSettings.updateTabsAlways(true)
        assertEquals(true, BrowserSettings.browserCompact())
        assertEquals(true, BrowserSettings.browserAutohideBars())
        assertEquals(true, BrowserSettings.browserFullscreenReading())
        assertEquals(true, BrowserSettings.browserTabsAlways())
        BrowserSettings.updateCompact(false)
        BrowserSettings.updateAutohideBars(false)
        BrowserSettings.updateFullscreenReading(false)
        BrowserSettings.updateTabsAlways(false)
        assertEquals(false, BrowserSettings.browserCompact())
    }
}
