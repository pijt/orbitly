package app.orbitly

import android.app.Activity
import android.content.Intent
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Runde 15: Navigationsleiste im Dateimanager (Pfad eintippen, Schnellsprung). */
@RunWith(AndroidJUnit4::class)
class Runde15NavTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun waitFor(what: String, timeoutMs: Long = 30_000, check: () -> Boolean) {
        try {
            rule.waitUntil(timeoutMs, check)
        } catch (e: ComposeTimeoutException) {
            fail("Zeitüberschreitung: $what. ${TestUtil.focusInfo()}")
        }
    }

    private fun hasDesc(d: String): Boolean =
        rule.onAllNodesWithContentDescription(d).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun pfadEintippenUndSchnellsprung() {
        TestUtil.prepareScreen()
        TestUtil.shell("appops set ${TestUtil.pkg} MANAGE_EXTERNAL_STORAGE allow")
        ActivityScenario.launch<Activity>(
            Intent(TestUtil.context, FileManagerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ).use {
            waitFor("Navigationsleiste") { hasDesc("Pfad eintippen") }
            rule.onAllNodesWithContentDescription("Pfad eintippen").onFirst().performClick()
            waitFor("Pfadfeld mit Öffnen") { rule.hasTextSafe("Öffnen", false) }
            Thread.sleep(300)
            TestUtil.screenshot("r15_70_dateimanager_pfad_eintippen")
            rule.onAllNodesWithText("Abbrechen").onFirst().performClick()
            waitFor("Pfadfeld zu") { !rule.hasTextSafe("Öffnen", false) }
            rule.onAllNodesWithContentDescription("Schnellsprung").onFirst().performClick()
            waitFor("Sprungmenü") { rule.hasTextSafe("Springen zu", false) }
            Thread.sleep(300)
            TestUtil.screenshot("r15_71_dateimanager_schnellsprung")
        }
    }
}
