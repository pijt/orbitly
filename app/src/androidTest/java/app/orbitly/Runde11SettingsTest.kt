package app.orbitly

import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText as hasTextMatcher
import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runde 11: Einstellungs-Kacheln, Einstellungs-Suche (Übersicht und im Bereich), Sicherung-Bereich,
 * Player-Startansicht und der Dialog "Ordner und Versteckte" aus der Startansicht.
 * Texte stammen, wo es sie als Konstanten oder Funktionen gibt, aus dem Quelltext der App
 * (`settingsSummary`, `PlayerHomeLogic`); alle Wartezeiten sind großzügig, es gibt keine festen Indizes.
 */
@RunWith(AndroidJUnit4::class)
class Runde11SettingsTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun launch(cls: Class<*>) =
        ActivityScenario.launch<Activity>(Intent(TestUtil.context, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun hasText(text: String, substring: Boolean = false): Boolean = rule.hasTextSafe(text, substring)

    private fun waitFor(what: String, timeoutMs: Long = 20_000, check: () -> Boolean) {
        try {
            rule.waitUntil(timeoutMs, check)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val tree = runCatching {
                val roots = rule.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes()
                val texts = rule.onAllNodes(androidx.compose.ui.test.isRoot().not(), useUnmergedTree = true).fetchSemanticsNodes()
                    .mapNotNull { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString("|") { t -> t.text } }
                "Fenster=${roots.size} privat=${PrivateMode.active} Texte=" + texts.joinToString(" ; ").take(2500)
            }.getOrElse { e2 -> "Diagnose-Fehler: $e2" }
            org.junit.Assert.fail("Zeitüberschreitung: $what\n$tree")
        }
    }

    private fun waitOverview() = waitFor("Einstellungs-Übersicht (Suchfeld)") { hasText("Einstellungen durchsuchen") }

    private fun searchField() = rule.onAllNodes(hasSetTextAction()).onFirst()

    /** Öffnet die Kachel über die Suche (keine Scroll-Abhängigkeit) und wartet auf "‹ Zurück". */
    private fun openTileBySearch(query: String, title: String) {
        waitOverview()
        searchField().performTextInput(query)
        waitFor("Kachel $title nach Suche $query") { hasText(title) }
        rule.onAllNodesWithText(title).onFirst().performClick()
        waitFor("Bereich $title geöffnet") { hasText("‹ Zurück") }
    }

    // ---------------------------------------------------------------- Kacheln

    @Test
    fun uebersichtZeigtGruppenUndKachelnUndOeffnetBereich() {
        launch(MainActivity::class.java).use { sc ->
            waitOverview()
            SettingsTileGroup.entries.forEach { g -> waitFor("Gruppe ${g.title}") { hasText(g.title) } }
            SettingsSection.entries.forEach { s ->
                assertTrue("Kachel ${s.title}", hasText(s.title))
                assertTrue("Kurzbeschreibung ${s.title}", hasText(settingsSummary(s)))
            }
            Thread.sleep(500)
            TestUtil.screenshot("r11_01_einstellungen_kacheln")

            // Bereich öffnen: eine Kachel weiter unten, deshalb erst hinscrollen.
            rule.onAllNodesWithText(SettingsSection.APPEARANCE.title).onFirst().performScrollTo().performClick()
            waitFor("Bereich Aussehen") { hasText("‹ Zurück") }
            assertFalse("Übersicht ist verdeckt", hasText("Einstellungen durchsuchen"))
            Thread.sleep(500)
            TestUtil.screenshot("r11_02_einstellungen_bereich_aussehen")

            // Systemzurück führt in die Übersicht, die Seite bleibt offen.
            TestUtil.shell("input keyevent 4")
            waitOverview()
            assertEquals(Lifecycle.State.RESUMED, sc.state)

            // Knopf "‹ Zurück" führt ebenfalls zurück.
            rule.onAllNodesWithText(SettingsSection.APPEARANCE.title).onFirst().performScrollTo().performClick()
            waitFor("Bereich Aussehen (2)") { hasText("‹ Zurück") }
            rule.onAllNodesWithText("‹ Zurück").onFirst().performClick()
            waitOverview()
        }
    }

    // ---------------------------------------------------------------- Suche

    @Test
    fun uebersichtSucheFiltertKacheln() {
        launch(MainActivity::class.java).use { sc ->
            waitOverview()
            val field = searchField()

            field.performTextInput("sichern")
            waitFor("Treffer Sicherung") { hasText(SettingsSection.BACKUP.title) }
            assertFalse("Gruppenüberschriften entfallen bei der Suche", hasText(SettingsTileGroup.SETUP.title))
            Thread.sleep(500)
            TestUtil.screenshot("r11_03_suche_sichern")

            // Suchbegriff, der nur als Stichwort vorkommt (nicht im Titel): "akzent" gehört zu Aussehen.
            field.performTextClearance()
            field.performTextInput("akzent")
            waitFor("Treffer Aussehen") { hasText(SettingsSection.APPEARANCE.title) }
            waitFor("Sicherung ausgeblendet") { !hasText(SettingsSection.BACKUP.title) }
            TestUtil.screenshot("r11_04_suche_akzent")

            field.performTextClearance()
            field.performTextInput("gibtesnirgends")
            waitFor("Hinweis ohne Treffer") { hasText("Keine Einstellung gefunden.") }
            TestUtil.screenshot("r11_05_suche_ohne_treffer")

            // Leeren zeigt die Gruppen wieder.
            field.performTextClearance()
            waitFor("Gruppen kehren zurück") { hasText(SettingsTileGroup.SETUP.title) }
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    @Test
    fun sucheImBereichPlayerOhneTreffer() {
        launch(MainActivity::class.java).use { sc ->
            openTileBySearch("player", SettingsSection.PLAYER.title)
            waitFor("Suchfeld im Bereich") { hasText("In diesen Einstellungen suchen") }
            Thread.sleep(500)
            TestUtil.screenshot("r11_06_bereich_player")
            searchField().performTextInput("gibtesnirgends")
            waitFor("Hinweis im Bereich") { hasText("Keine Einstellung gefunden.") }
            TestUtil.screenshot("r11_07_bereich_player_ohne_treffer")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    // ---------------------------------------------------------------- Sprung

    /** Sprung-Intent (wie ⚙ im Browser): öffnet den Bereich Browser samt Suchfeld im Bereich, ohne die Kachel zu tippen. */
    @Test
    fun sprungIntentOeffnetBereichBrowser() {
        val intent = SettingsJump.intent(TestUtil.context, SettingsSection.BROWSER, "darstellung")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<Activity>(intent).use { sc ->
            waitFor("Bereich Browser offen") { hasText("‹ Zurück") }
            waitFor("Suchfeld im Bereich") { hasText("In diesen Einstellungen suchen") }
            assertFalse("Übersicht ist verdeckt", hasText("Einstellungen durchsuchen"))
            Thread.sleep(800)
            TestUtil.screenshot("r11_12_sprung_browser_darstellung")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    // ---------------------------------------------------------------- Sicherung

    @Test
    fun sicherungBereichZeigtKnoepfeUndErklaerung() {
        launch(MainActivity::class.java).use { sc ->
            openTileBySearch("sichern", SettingsSection.BACKUP.title)
            waitFor("Knopf Sichern") { hasText("Sichern") }
            assertTrue("Knopf Wiederherstellen", hasText("Wiederherstellen"))
            assertTrue("Erklärtext", hasText("Sichert alle Einstellungen", substring = true))
            Thread.sleep(500)
            TestUtil.screenshot("r11_08_sicherung_bereich")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    /** Ohne Dateiauswahl (die Systemseite ist im Emulator nicht verlässlich bedienbar): Sicherung als JSON und zurück lesen. */
    @Test
    fun sicherungJsonRundlauf() {
        val ctx = TestUtil.context
        val name = "r11_sicherungstest"
        val prefs = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
        prefs.edit().putString("text", "Wert äöü").putInt("zahl", 42).putBoolean("an", true)
            .putStringSet("menge", setOf("b", "a")).commit()
        try {
            val json = BackupLogic.toJson(BackupIo.readAll(ctx), 1_700_000_000_000L)
            val parsed = BackupLogic.parse(json)
            val mine = parsed[name]
            assertTrue("Testdatei in der Sicherung", mine != null)
            assertEquals("Wert äöü", mine!!["text"])
            assertEquals(42, mine["zahl"])
            assertEquals(true, mine["an"])
            assertEquals(setOf("a", "b"), mine["menge"])
            parsed.keys.forEach { assertTrue("Nur App-Dateien: $it", BackupLogic.isAppPrefs(it)) }
        } finally {
            prefs.edit().clear().commit()
            ctx.deleteSharedPreferences(name)
        }
    }

    // ---------------------------------------------------------------- Player-Startansicht

    private fun clearRecents(ctx: Context) {
        ctx.getSharedPreferences("playerhome", Context.MODE_PRIVATE).edit().remove("recent").commit()
    }

    @Test
    fun playerStartansichtLeer() {
        val ctx = TestUtil.context
        clearRecents(ctx)
        launch(PlayerHomeActivity::class.java).use { sc ->
            waitFor("Titel der Startansicht") { hasText("Orbitly Player") }
            PlayerHomeLogic.Entry.values().forEach { e -> assertTrue("Eintrag ${e.label}", hasText(e.label)) }
            assertTrue(hasText(PlayerHomeLogic.RECENT_LABEL))
            assertTrue(hasText(PlayerHomeLogic.RECENT_EMPTY))
            Thread.sleep(500)
            TestUtil.screenshot("r11_09_player_start_leer")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    @Test
    fun playerStartansichtMitZuletztGespieltUndOrdnerDialog() {
        val ctx = TestUtil.context
        clearRecents(ctx)
        val uri = MediaFixtures.wav(ctx)
        PlayerRecents(ctx).record(RecentItem(uri.toString(), "R11 Testton", true))
        try {
            launch(PlayerHomeActivity::class.java).use { sc ->
                waitFor("Eintrag in Zuletzt gespielt") { hasText("R11 Testton") }
                assertFalse("Leer-Hinweis weg", hasText(PlayerHomeLogic.RECENT_EMPTY))
                Thread.sleep(500)
                TestUtil.screenshot("r11_10_player_start_zuletzt")

                // Dialog "Ordner und Versteckte" aus der Startansicht.
                val entry = PlayerHomeLogic.Entry.FOLDER_FILTER.label
                // Die Seite selbst ansprechen: "Zuletzt gespielt" ist eine eigene (waagerechte) Scroll-Liste, hasScrollAction()
                // allein wäre mehrdeutig. Kein runCatching: Ein Fehler beim Scrollen soll den Test beenden.
                rule.onNode(hasScrollToNodeAction() and hasAnyDescendant(hasTextMatcher("Orbitly Player")))
                    .performScrollToNode(hasTextMatcher(entry))
                rule.waitForIdle()
                rule.onAllNodesWithText(entry).onFirst().performScrollTo().performClick()
                waitFor("Dialog Ordner und Versteckte") { hasText("Versteckte Dateien/Ordner zeigen") }
                assertTrue(hasText(".nomedia ignorieren"))
                Thread.sleep(500)
                TestUtil.screenshot("r11_11_player_start_ordner_dialog")
                rule.onAllNodesWithText("Fertig").onFirst().performClick()
                waitFor("Dialog geschlossen") { !hasText("Versteckte Dateien/Ordner zeigen") }
                assertEquals(Lifecycle.State.RESUMED, sc.state)
            }
        } finally {
            clearRecents(ctx)
        }
    }
}
