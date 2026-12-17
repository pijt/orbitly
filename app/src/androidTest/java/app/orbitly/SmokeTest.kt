package app.orbitly

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Startseite der Einstellungen. Seit Runde 10 zeigt sie Kacheln; die Knöpfe "Dateimanager öffnen",
 * "Komprimieren / Schneiden öffnen", "Medienbibliothek öffnen" und "Verlauf mit Suche öffnen" stehen
 * jetzt in den Bereichen Dateien, Player und Zwischenablage.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    @get:Rule
    val rule = createEmptyComposeRule()
    private var scenario: ActivityScenario<MainActivity>? = null

    @org.junit.Before
    fun ruhigerStart() {
        TestUtil.prepareScreen()
        scenario = ActivityScenario.launch(
            Intent(TestUtil.context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    @org.junit.After
    fun aufraeumen() {
        scenario?.close()
    }

    private fun has(text: String): Boolean = rule.hasTextSafe(text)

    private var phase = "Start"

    private fun waitHas(text: String) {
        try {
            rule.waitUntil(20_000) { has(text) }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val sichtbar = try {
                rule.onRoot(useUnmergedTree = true).printToString(60)
            } catch (t: Throwable) { "kein Baum: ${t.message}" }
            throw AssertionError("Phase '$phase': Text nicht gefunden: '$text'. ${TestUtil.focusInfo()} Baum:\n$sichtbar")
        }
    }

    /** Öffnet die Kachel, wartet auf "‹ Zurück" und liefert die Prüfung im Bereich; danach zurück zur Übersicht. */
    private fun inSection(title: String, check: () -> Unit) {
        phase = "Übersicht vor Kachel $title"
        waitHas("Einstellungen durchsuchen")
        phase = "Kachel $title öffnen"
        rule.onAllNodesWithText(title).onFirst().performScrollTo().performClick()
        phase = "Bereich $title offen"
        waitHas("‹ Zurück")
        check()
        phase = "Zurück aus $title"
        rule.onAllNodesWithText("‹ Zurück").onFirst().performScrollTo().performClick()
        waitHas("Einstellungen durchsuchen")
    }

    @Test
    fun startscreenZeigtAlleBereiche() {
        waitHas("Einstellungen durchsuchen")
        SettingsSection.entries.forEach { s -> assertTrue("Kachel ${s.title}", has(s.title)) }
        TestUtil.screenshot("01_startscreen")

        inSection(SettingsSection.FILES.title) {
            waitHas("Dateimanager öffnen")
        }
        inSection(SettingsSection.PLAYER.title) {
            waitHas("Komprimieren / Schneiden öffnen")
            waitHas("Medienbibliothek öffnen")
        }
        inSection(SettingsSection.CLIPBOARD.title) {
            waitHas("Verlauf mit Suche öffnen")
        }
    }
}
