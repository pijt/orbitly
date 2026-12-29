package app.orbitly

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Runde 18: Server-Anmeldung und „Rückgängig“ nach dem Schließen eines Tabs (ohne Netz, in einer Test-Activity). */
@RunWith(AndroidJUnit4::class)
class R18BrowserUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun hasText(text: String): Boolean =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun withBrowser(block: (BrowserController) -> Unit) {
        var browser: BrowserController? = null
        rule.runOnUiThread { browser = BrowserController(TestUtil.context).also { it.load("about:blank") } }
        val b = browser!!
        try {
            rule.setContent { FloatTheme { BrowserScreen(b) } }
            block(b)
        } finally {
            rule.runOnUiThread { b.destroy() }
        }
    }

    @Test
    fun serverAnmeldungWarntUndReichtDieEingabeWeiter() = withBrowser { b ->
        var got = ""
        rule.runOnUiThread {
            b.askAuth(
                BrowserAuthAsk(b.current, "geraet.invalid", "", "http://geraet.invalid/", insecure = true, rejected = false) { u, p -> got = "$u:$p" },
            )
        }
        rule.waitUntil(10_000) { hasText("Anmeldung nötig") }
        rule.waitUntil(10_000) { hasText("nicht verschlüsselt") }
        rule.onNodeWithText("Benutzername").performTextInput("ich")
        rule.onNodeWithText("Passwort").performTextInput("test")
        Thread.sleep(500)
        TestUtil.screenshot("r18_01_browser_anmeldung")
        rule.onNodeWithText("Anmelden").performClick()
        rule.waitUntil(10_000) { got.isNotEmpty() }
        assertEquals("ich:test", got)
        assertNull(b.authAsk)
    }

    @Test
    fun geschlossenerTabKommtAnAlterStelleZurueck() = withBrowser { b ->
        rule.runOnUiThread {
            b.newTab("https://seite.invalid/")
            b.newTab("about:blank")
        }
        rule.waitUntil(20_000) { b.tabs[1].currentUrl.startsWith("https://seite.invalid") }
        rule.runOnUiThread { b.close(1) }
        rule.waitUntil(5_000) { hasText("Tab geschlossen") }
        TestUtil.screenshot("r18_02_browser_rueckgaengig")
        rule.onNodeWithText("Rückgängig").performClick()
        rule.waitUntil(5_000) { b.tabs.size == 3 && b.index == 1 }
        assertNull(b.closedTab)
    }
}
