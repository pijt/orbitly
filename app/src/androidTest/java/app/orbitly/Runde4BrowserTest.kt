package app.orbitly

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runde 4: Browser-Oberfläche in einer Test-Activity (der echte Browser läuft im Overlay-Fenster und ist
 * mit Compose-Tests nicht erreichbar). Die Seite kommt aus eingebettetem HTML, es braucht kein Netz.
 */
@RunWith(AndroidJUnit4::class)
class Runde4BrowserTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun hasText(text: String): Boolean =
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun seiteMenueUndBrowserdatenDialog() {
        var browser: BrowserController? = null
        rule.runOnUiThread {
            browser = BrowserController(TestUtil.context).also { it.load("about:blank") }
        }
        val b = browser!!
        rule.setContent { FloatTheme { BrowserScreen(b) } }

        rule.runOnUiThread {
            b.current.webView.loadDataWithBaseURL(
                "https://beispiel.invalid/",
                "<html><body style='font-size:32px'><h1>Runde 4</h1><p>Testseite ohne Netz</p></body></html>",
                "text/html", "utf-8", null,
            )
        }
        Thread.sleep(2000)
        TestUtil.screenshot("r4_01_browser_seite")

        // Einstellungs-Panel (Menü)
        rule.runOnUiThread { b.panelOpen = true }
        rule.waitUntil(10_000) { hasText("Browserdaten löschen") }
        Thread.sleep(500)
        TestUtil.screenshot("r4_02_browser_menue")

        // Browserdaten-Dialog mit Auswahl; "Löschen" ist mit der Vorauswahl (Cache) aktiv
        rule.runOnUiThread { b.panelOpen = false; b.clearDialogOpen = true }
        rule.waitUntil(10_000) { hasText("Cookies (meldet dich bei Seiten ab)") }
        Thread.sleep(500)
        TestUtil.screenshot("r4_03_browser_browserdaten_dialog")
        rule.onAllNodesWithText("Löschen").onFirst().performClick()
        rule.waitUntil(10_000) { !b.clearDialogOpen }
        assertFalse("Dialog schließt sich nach dem Löschen", b.clearDialogOpen)
        Thread.sleep(500)
        TestUtil.screenshot("r4_04_browser_nach_loeschen")

        rule.runOnUiThread { b.destroy() }
    }
}
