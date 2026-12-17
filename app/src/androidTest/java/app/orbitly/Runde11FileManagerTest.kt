package app.orbitly

import android.app.Activity
import android.content.Intent
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runde 11: Zuletzt-geöffnet-Dialog und Mehrstufige Sortierung über den echten Dateimanager
 * (Orte-Menü bzw. Sortier-Menü). Die Dialoge selbst prüft [Runde11DialogsTest] direkt.
 * Der Dateizugriff wird per appops erteilt wie in `Runde4ScreensTest`.
 */
@RunWith(AndroidJUnit4::class)
class Runde11FileManagerTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun launchFileManager() =
        ActivityScenario.launch<Activity>(
            Intent(TestUtil.context, FileManagerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )

    @org.junit.Before
    fun ruhigerStart() {
        TestUtil.prepareScreen()
    }

    private fun hasText(text: String, substring: Boolean = false): Boolean = rule.hasTextSafe(text, substring)

    /** Der Lebenszyklus wechselt nach dem Schließen eines Dialogs nicht sofort; kurz warten, bei Fehler Fokus nennen. */
    private fun assertResumed(sc: ActivityScenario<Activity>) {
        val end = System.currentTimeMillis() + 10_000
        while (sc.state != Lifecycle.State.RESUMED && System.currentTimeMillis() < end) Thread.sleep(250)
        assertEquals(TestUtil.focusInfo(), Lifecycle.State.RESUMED, sc.state)
    }

    private fun waitFor(what: String, timeoutMs: Long = 30_000, check: () -> Boolean) {
        try {
            rule.waitUntil(timeoutMs, check)
        } catch (e: ComposeTimeoutException) {
            fail("Zeitüberschreitung: $what. ${TestUtil.focusInfo()}")
        }
    }

    @Test
    fun zuletztGeoeffnetUeberOrteMenue() {
        val ctx = TestUtil.context
        TestUtil.shell("appops set ${TestUtil.pkg} MANAGE_EXTERNAL_STORAGE allow")
        val dir = File(ctx.cacheDir, "r11fm").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "notiz-r11.txt").apply { writeText("R11") }
        FmRecents.clear(ctx)
        FmRecents.record(ctx, file.path)
        try {
            launchFileManager().use { sc ->
                waitFor("Knopf Orte") { hasText("Orte") }
                rule.onAllNodesWithText("Orte").onFirst().performClick()
                waitFor("Menüpunkt Zuletzt geöffnet") { hasText("Zuletzt geöffnet …") }
                rule.onAllNodesWithText("Zuletzt geöffnet …").onFirst().performClick()
                waitFor("Dialog mit der Datei") { hasText("notiz-r11.txt") }
                Thread.sleep(500)
                TestUtil.screenshot("r11_60_dateimanager_zuletzt")
                rule.onAllNodesWithText("Schließen").onLast().performClick()
                waitFor("Dialog zu") { !hasText("notiz-r11.txt") }
                assertResumed(sc)
            }
        } finally {
            FmRecents.clear(ctx)
            dir.deleteRecursively()
        }
    }

    @Test
    fun mehrstufigeSortierungUeberSortierMenue() {
        TestUtil.shell("appops set ${TestUtil.pkg} MANAGE_EXTERNAL_STORAGE allow")
        launchFileManager().use { sc ->
            waitFor("Sortier-Knopf") { hasText("Sortieren:", substring = true) }
            rule.onAllNodesWithText("Sortieren:", substring = true).onFirst().performClick()
            waitFor("Menüpunkt Mehrstufige Sortierung") { hasText("Mehrstufige Sortierung", substring = true) }
            Thread.sleep(300)
            TestUtil.screenshot("r11_61_dateimanager_sortiermenue")
            rule.onAllNodesWithText("Mehrstufige Sortierung", substring = true).onFirst().performClick()
            // Nach dem Klick ist das Menü zu; der Dialog hat die Überschrift ohne "…" und den Knopf "Anwenden".
            waitFor("Dialog Mehrstufige Sortierung") { hasText("Anwenden") }
            waitFor("Knopf Kriterium hinzufügen") { hasText("Kriterium hinzufügen") }
            Thread.sleep(500)
            TestUtil.screenshot("r11_62_dateimanager_sortier_kette")
            rule.onAllNodesWithText("Abbrechen").onFirst().performClick()
            waitFor("Dialog zu") { !hasText("Anwenden") }
            assertResumed(sc)
        }
    }
}
