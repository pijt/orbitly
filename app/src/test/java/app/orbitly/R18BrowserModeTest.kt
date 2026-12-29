package app.orbitly

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Runde 18: Jeder Tab bleibt in dem Modus, in dem er entstand; nichts Privates landet in normalen Speichern. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class R18BrowserModeTest {
    private val context: Context = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = context.getSharedPreferences("orbitly_browser", Context.MODE_PRIVATE)
    private var browser: BrowserController? = null

    @Before fun setUp() {
        PrivateMode.leave()
        prefs.edit().remove("session_tabs").commit()
    }

    @After fun tearDown() {
        browser?.destroy()
        PrivateMode.leave()
    }

    private fun open() = BrowserController(context).also { browser = it }

    /** Meldet der Seite des Tabs Beginn und Ende des Ladens, wie es die WebView täte. */
    private fun visit(tab: BrowserTab, url: String) {
        val client = shadowOf(tab.webView).webViewClient
        client.onPageStarted(tab.webView, url, null)
        client.onPageFinished(tab.webView, url)
    }

    private fun normalHistoryHas(url: String): Boolean {
        check(!PrivateMode.active)
        return BrowserStore.history(url, 5).isNotEmpty()
    }

    @Test fun normaleTabsKommenUnveraendertZurueckUndPrivateSchliessen() {
        val b = open()
        b.newTab("https://normal.example/")
        val normal = b.tabs.toList()
        val index = b.index
        PrivateMode.enter()
        assertTrue(b.tabs.all { it.isPrivate })
        assertTrue(b.tabs.none { it in normal })
        val secret = b.tabs.single()
        PrivateMode.leave()
        assertEquals(normal, b.tabs.toList())
        assertEquals(index, b.index)
        assertTrue(shadowOf(secret.webView).wasDestroyCalled())
        assertFalse(shadowOf(normal[0].webView).wasDestroyCalled())
    }

    @Test fun privateSeiteKommtAuchNachDemBeendenNichtInDenNormalenVerlauf() {
        val b = open()
        PrivateMode.enter()
        val tab = b.current
        visit(tab, "https://geheim1.example/")
        PrivateMode.leave()
        visit(tab, "https://geheim2.example/")
        assertFalse(normalHistoryHas("geheim1.example"))
        assertFalse(normalHistoryHas("geheim2.example"))
    }

    @Test fun normalerTabSchreibtImPrivatModusInDenNormalenVerlauf() {
        val b = open()
        val tab = b.current
        PrivateMode.enter()
        visit(tab, "https://normal-spaet.example/")
        assertTrue(BrowserStore.history("normal-spaet.example", 5).isEmpty())
        PrivateMode.leave()
        assertTrue(normalHistoryHas("normal-spaet.example"))
    }

    @Test fun sitzungEnthaeltNurNormaleTabs() {
        val b = open()
        visit(b.current, "https://normal.example/")
        PrivateMode.enter()
        visit(b.current, "https://geheim.example/")
        b.saveSession()
        assertEquals("https://normal.example/", prefs.getString("session_tabs", null))
    }

    @Test fun seiteneinstellungenPrivaterTabsWerdenNichtGespeichert() {
        val b = open()
        PrivateMode.enter()
        visit(b.current, "https://geheim.example/")
        b.updateSite(b.site.copy(desktop = true))
        assertTrue(b.site.desktop)
        assertTrue(prefs.all.keys.none { it.contains("geheim") })
    }

    @Test fun rueckgaengigNurBeiNormalenTabs() {
        val b = open()
        b.newTab("https://a.example/")
        b.newTab("https://b.example/")
        visit(b.tabs[1], "https://a.example/")
        b.close(1)
        assertNotNull(b.closedTab)
        b.undoClose()
        assertEquals(3, b.tabs.size)
        assertEquals(1, b.index)
        assertNull(b.closedTab)

        PrivateMode.enter()
        b.newTab("https://geheim.example/")
        visit(b.current, "https://geheim.example/")
        b.close(b.index)
        assertNull(b.closedTab)
    }

    @Test fun systemDownloadImPrivatModusOhneDateiname() {
        val url = "https://a.example/geheim.pdf"
        assertTrue(Downloader.enqueue(context, url, null, null, "application/pdf", skipAsk = true, isPrivate = true))
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val requests = shadowOf(dm)
        val r = shadowOf((0L..3L).mapNotNull { requests.getRequest(it) }.single())
        assertEquals("Download", r.title.toString())
    }

    @Test fun anmeldungWirdBeimBeendenAbgebrochen() {
        val b = open()
        PrivateMode.enter()
        var user: String? = "offen"
        b.askAuth(BrowserAuthAsk(b.current, "a.example", "", "https://a.example/", false, false) { u, _ -> user = u })
        assertNotNull(b.authAsk)
        PrivateMode.leave()
        assertNull(b.authAsk)
        assertNull(user)
    }

    @Test fun eineAnmeldungGiltFuerGleicheAnfragenAberNichtFuerAndereServer() {
        val b = open()
        val got = ArrayList<String>()
        fun ask(server: String, id: String) =
            b.askAuth(BrowserAuthAsk(b.current, server, "", "https://a.example/", false, false) { u, p -> got.add("$id:$u:$p") })
        ask("a.example", "1"); ask("a.example", "2"); ask("b.example", "3")
        b.answerAuth("u", "p")
        assertEquals(listOf("1:u:p", "2:u:p"), got)
        assertEquals("b.example", b.authAsk?.server)
    }

    @Test fun absturzErsetztNurDieSeitenanzeigeDiesesTabs() {
        val b = open()
        b.newTab("https://a.example/")
        val other = b.tabs[0].webView
        val tab = b.tabs[1]
        visit(tab, "https://a.example/")
        val dead = tab.webView
        assertTrue(shadowOf(dead).webViewClient.onRenderProcessGone(dead, null))
        assertNotSame(dead, tab.webView)
        assertTrue(shadowOf(dead).wasDestroyCalled())
        assertSame(other, b.tabs[0].webView)
        assertNull("lädt erst beim Anzeigen", shadowOf(tab.webView).lastLoadedUrl)
        tab.startIfNeeded()
        assertEquals("https://a.example/", shadowOf(tab.webView).lastLoadedUrl)
    }

    @Test fun ordnerGehtAnDenEigenenDateimanager() {
        val i = DownloadsActivity.folderIntent(context, "/storage/emulated/0/Download/Orbitly")
        assertEquals(FileManagerActivity::class.java.name, i.component?.className)
        assertEquals("/storage/emulated/0/Download/Orbitly", i.getStringExtra("app.orbitly.extra.OPEN_FOLDER"))
    }
}
