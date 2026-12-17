package app.orbitly

import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Assert.fail

/**
 * Gemeinsame Warte-Helfer für Compose-Tests. Mit `createEmptyComposeRule` gibt es direkt nach dem Start
 * der Activity oft noch keine Compose-Hierarchie; `fetchSemanticsNodes` wirft dann IllegalStateException
 * ("No compose hierarchies found"). Das zählt hier als "noch nicht da".
 */
fun ComposeTestRule.hasTextSafe(text: String, substring: Boolean = false): Boolean =
    try {
        onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    } catch (e: IllegalStateException) {
        false
    }

/** Wartet, bis [text] da ist; bei Zeitüberschreitung Fehler mit Fenster-/Fokus-Auskunft des Systems. */
fun ComposeTestRule.waitForTextSafe(text: String, substring: Boolean = false, timeoutMs: Long = 20_000) {
    try {
        waitUntil(timeoutMs) { hasTextSafe(text, substring) }
    } catch (e: ComposeTimeoutException) {
        fail("Zeitüberschreitung: Text '$text' fehlt. ${TestUtil.focusInfo()}")
    }
}
