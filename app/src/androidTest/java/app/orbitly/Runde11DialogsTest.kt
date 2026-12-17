package app.orbitly

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runde 11: Dialoge und Listen, die in einer Test-Activity direkt gezeigt werden (Zustand bleibt unter Kontrolle,
 * keine Systemdialoge, kein Dateizugriff nötig): Ordner und Versteckte, Zuletzt geöffnet, Sortier-Kette,
 * Browser-Tab-Übersicht, Job-Liste. Die Wege über die echten Seiten stehen in [Runde11FileManagerTest].
 */
@RunWith(AndroidJUnit4::class)
class Runde11DialogsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun hasText(text: String, substring: Boolean = false): Boolean = rule.hasTextSafe(text, substring)

    private fun waitFor(what: String, timeoutMs: Long = 20_000, check: () -> Boolean) {
        try {
            rule.waitUntil(timeoutMs, check)
        } catch (e: ComposeTimeoutException) {
            fail("Zeitüberschreitung: $what")
        }
    }

    // ---------------------------------------------------------------- Ordner und Versteckte

    @Test
    fun ordnerUndVersteckteDialogFuegtAusschlussHinzuUndEntferntIhn() {
        val store = MediaFolderFilterStore(TestUtil.context)
        val original = store.load()
        store.save(FolderFilterConfig())
        try {
            var last: FolderFilterConfig? = null
            rule.setContent {
                FloatTheme { MediaFolderFilterDialog(emptyList(), onDismiss = {}, onChanged = { last = it }) }
            }
            waitFor("Dialog") { hasText("Versteckte Dateien/Ordner zeigen") }
            assertTrue(hasText(".nomedia ignorieren"))
            assertTrue(hasText("Nur diese Ordner einbeziehen"))
            assertTrue(hasText("Diese Ordner ausschließen"))
            Thread.sleep(500)
            TestUtil.screenshot("r11_20_ordner_dialog")

            rule.onAllNodes(hasSetTextAction()).onFirst().performScrollTo().performTextInput("Movies/R11Test")
            rule.onAllNodesWithText("Ausschließen").onFirst().performScrollTo().performClick()
            TestUtil.eventually(15_000, "Ausschluss gespeichert") { store.load().excludes.isNotEmpty() }
            assertTrue("Ausschluss nennt den Ordner", store.load().excludes.any { it.contains("R11Test") })
            assertNotNull("onChanged wurde gerufen", last)
            waitFor("Eintrag mit Entfernen-Knopf") { hasText("Entfernen") }
            Thread.sleep(500)
            TestUtil.screenshot("r11_21_ordner_dialog_mit_ausschluss")

            rule.onAllNodesWithText("Entfernen").onFirst().performScrollTo().performClick()
            TestUtil.eventually(15_000, "Ausschluss entfernt") { store.load().excludes.isEmpty() }
        } finally {
            store.save(original)
        }
    }

    // ---------------------------------------------------------------- Zuletzt geöffnet

    @Test
    fun zuletztGeoeffnetDialogZeigtDateienUndLeertDieListe() {
        val ctx = TestUtil.context
        val dir = File(ctx.cacheDir, "r11recent").apply { deleteRecursively(); mkdirs() }
        val a = File(dir, "erste-r11.txt").apply { writeText("a") }
        val b = File(dir, "zweite-r11.txt").apply { writeText("b") }
        val gone = File(dir, "geloescht-r11.txt").apply { writeText("c") }
        FmRecents.clear(ctx)
        try {
            FmRecents.record(ctx, a.path)
            FmRecents.record(ctx, gone.path)
            FmRecents.record(ctx, b.path) // zuletzt = oben
            gone.delete()
            var openedFolderOf: String? = null
            rule.setContent {
                FloatTheme { FmRecentDialog(onOpenFile = {}, onOpenFolder = { openedFolderOf = it }, onDismiss = {}) }
            }
            waitFor("Dialog") { hasText("Zuletzt geöffnet") }
            waitFor("Datei zweite") { hasText("zweite-r11.txt") }
            assertTrue(hasText("erste-r11.txt"))
            assertFalse("Gelöschte Datei erscheint nicht", hasText("geloescht-r11.txt"))
            Thread.sleep(500)
            TestUtil.screenshot("r11_22_zuletzt_geoeffnet")

            rule.onAllNodesWithText("Ordner").onFirst().performClick()
            TestUtil.eventually(10_000, "Ordner-Knopf meldet den Pfad") { openedFolderOf != null }
            assertTrue("Neueste Datei steht oben (war $openedFolderOf)", openedFolderOf!!.endsWith("zweite-r11.txt"))

            rule.onAllNodesWithText("Liste leeren").onFirst().performClick()
            waitFor("Leer-Hinweis") { hasText("Noch keine Dateien geöffnet.") }
            assertTrue(FmRecents.load(ctx).isEmpty())
            TestUtil.screenshot("r11_23_zuletzt_geoeffnet_leer")
        } finally {
            FmRecents.clear(ctx)
            dir.deleteRecursively()
        }
    }

    // ---------------------------------------------------------------- Sortier-Kette

    @Test
    fun sortierKetteDialogVerschiebtFuegtHinzuUndWendetAn() {
        var applied: List<FmCrit>? = null
        var reset = false
        rule.setContent {
            FloatTheme {
                FmChainDialog(
                    initial = listOf(FmCrit(FmSortKey.NAME, true), FmCrit(FmSortKey.DATE, false)),
                    onApply = { applied = it },
                    onReset = { reset = true },
                    onDismiss = {},
                )
            }
        }
        waitFor("Dialog") { hasText("Mehrstufige Sortierung") }
        waitFor("Zeile 1") { hasText("1. ${FmSortKey.NAME.label}") }
        assertTrue(hasText("2. ${FmSortKey.DATE.label}"))
        assertTrue(hasText("aufsteigend"))
        assertTrue(hasText("absteigend"))
        Thread.sleep(500)
        TestUtil.screenshot("r11_30_sortier_kette")

        // Erste Zeile nach unten: Datum steht dann vorn.
        rule.onAllNodesWithText("↓").onFirst().performClick()
        waitFor("Reihenfolge getauscht") { hasText("1. ${FmSortKey.DATE.label}") }
        assertTrue(hasText("2. ${FmSortKey.NAME.label}"))

        // Kriterium hinzufügen: Größe kommt als Nr. 3.
        rule.onAllNodesWithText("Kriterium hinzufügen").onFirst().performClick()
        waitFor("Auswahlmenü") { hasText(FmSortKey.SIZE.label) }
        rule.onAllNodesWithText(FmSortKey.SIZE.label).onFirst().performClick()
        waitFor("Zeile 3") { hasText("3. ${FmSortKey.SIZE.label}") }
        TestUtil.screenshot("r11_31_sortier_kette_drei_stufen")

        rule.onAllNodesWithText("Anwenden").onFirst().performClick()
        TestUtil.eventually(10_000, "Anwenden meldet die Kette") { applied != null }
        assertEquals(
            listOf(FmCrit(FmSortKey.DATE, false), FmCrit(FmSortKey.NAME, true), FmCrit(FmSortKey.SIZE, true)),
            applied,
        )
        assertFalse(reset)
    }

    @Test
    fun sortierKetteDialogZuruecksetzen() {
        var reset = false
        rule.setContent {
            FloatTheme { FmChainDialog(initial = emptyList(), onApply = {}, onReset = { reset = true }, onDismiss = {}) }
        }
        waitFor("Dialog") { hasText("Mehrstufige Sortierung") }
        waitFor("Leer-Hinweis") { hasText("Noch kein Kriterium.") }
        TestUtil.screenshot("r11_32_sortier_kette_leer")
        rule.onAllNodesWithText("Zurücksetzen auf einfache Sortierung").onFirst().performClick()
        TestUtil.eventually(10_000, "Zurücksetzen gemeldet") { reset }
    }

    // ---------------------------------------------------------------- Browser-Tab-Übersicht

    @Test
    fun browserTabUebersichtZeigtTabsUndWaehltEinen() {
        var browser: BrowserController? = null
        rule.runOnUiThread {
            browser = BrowserController(TestUtil.context).also {
                it.load("about:blank")
                it.newTab("about:blank")
            }
        }
        val b = browser!!
        try {
            rule.setContent { FloatTheme { BrowserScreen(b) } }
            val n = b.tabs.size
            assertTrue("Mindestens zwei Tabs (waren $n)", n >= 2)

            rule.runOnUiThread { b.openTabOverview() }
            waitFor("Kopfzeile der Tab-Übersicht") { hasText("Tabs ($n)") }
            assertTrue("Knopf Neuer Tab", hasText("Neuer Tab"))
            waitFor("Tab 1 in der Liste") {
                rule.onAllNodesWithContentDescription("Tab 1:", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(
                "Schließen-Knöpfe",
                rule.onAllNodesWithContentDescription("Tab schließen:", substring = true).fetchSemanticsNodes().size >= n,
            )
            Thread.sleep(500)
            TestUtil.screenshot("r11_40_browser_tab_uebersicht")

            // Tab 1 antippen: Auswahl springt auf Tab 1 und das Blatt schließt sich.
            rule.onAllNodesWithContentDescription("Tab 1:", substring = true).onFirst().performClick()
            TestUtil.eventually(10_000, "Tab 1 gewählt, Blatt zu") { b.index == 0 && b.sheet == 0 }
            Thread.sleep(500)
            TestUtil.screenshot("r11_41_browser_nach_tabwahl")
        } finally {
            rule.runOnUiThread { b.destroy() }
        }
    }

    // ---------------------------------------------------------------- Job-Liste

    @Test
    fun jobListeZeigtWartendeLaufendeUndAbgebrochene() {
        val runner = JobRunner.shared
        val release = AtomicBoolean(false)
        val work: JobWork = { ctx ->
            val end = System.currentTimeMillis() + 90_000
            while (!release.get() && System.currentTimeMillis() < end) {
                ctx.throwIfCancelled()
                Thread.sleep(50)
            }
            JobOutcome("R11 erledigt")
        }
        fun cleanUp() {
            release.set(true)
            runner.cancelAll()
            TestUtil.eventually(20_000, "Alle Aufgaben beendet") { runner.jobs.value.all { it.state.finished } }
            runner.jobs.value.forEach { runner.dismiss(it.id) }
        }
        try {
            rule.setContent { FloatTheme { JobListBar() } }
            // Höchstens 2 laufen gleichzeitig; die dritte wartet.
            runner.submit(JobKind.FILE, "R11 Aufgabe 1", work)
            runner.submit(JobKind.FILE, "R11 Aufgabe 2", work)
            runner.submit(JobKind.FILE, "R11 Aufgabe 3", work)
            waitFor("Aufgabe 3 sichtbar") { hasText("R11 Aufgabe 3") }
            waitFor("Aufgabe 3 wartet") { hasText("Wartet auf einen freien Platz") }
            assertTrue(hasText("R11 Aufgabe 1") && hasText("R11 Aufgabe 2"))
            Thread.sleep(500)
            TestUtil.screenshot("r11_50_jobliste_laufend")

            // Abbrechen (erste Zeile, die noch läuft): Zustand "Abgebrochen", Knopf wechselt auf "Schließen".
            rule.onAllNodesWithText("Abbrechen").onFirst().performClick()
            waitFor("Eine Aufgabe abgebrochen") { hasText("Abgebrochen") }
            waitFor("Schließen-Knopf") { hasText("Schließen") }
            TestUtil.screenshot("r11_51_jobliste_abgebrochen")

            // Rest fertig laufen lassen.
            release.set(true)
            waitFor("Ergebnistext der fertigen Aufgaben") { hasText("R11 erledigt") }
            TestUtil.screenshot("r11_52_jobliste_fertig")

            // Schließen räumt die Zeile weg.
            val before = runner.jobs.value.size
            rule.onAllNodesWithText("Schließen").onFirst().performClick()
            TestUtil.eventually(10_000, "Eine Zeile weniger") { runner.jobs.value.size < before }
        } finally {
            cleanUp()
        }
    }
}
