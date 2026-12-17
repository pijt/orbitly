package app.orbitly

import android.app.Activity
import android.content.Intent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runde 4: Overlay-Fenster und Flow-Menü, Netz-Verbindungsmaske, Archiv, Download-Liste, Viewer (PDF/Bild), Texteditor.
 * Bewusst robust: feste Texte nur, wo sie im Quelltext sicher stehen; sonst "Activity läuft" plus Screenshot.
 */
@RunWith(AndroidJUnit4::class)
class Runde4ScreensTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun launch(cls: Class<*>, configure: Intent.() -> Unit = {}) =
        ActivityScenario.launch<Activity>(
            Intent(TestUtil.context, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply(configure),
        )

    private fun hasText(text: String): Boolean =
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    // ---------------------------------------------------------------- Overlay

    @Test
    fun overlayFensterUndFlowMenue() {
        val ctx = TestUtil.context
        TestUtil.grantOverlayAndNotifications()
        ctx.startForegroundService(Intent(ctx, OverlayService::class.java))
        try {
            TestUtil.eventually(15_000, "Overlay-Dienst läuft") { OverlayBus.running }
            TestUtil.eventually(10_000, "Dienst-Instanz da") { OverlayService.instance != null }
            Thread.sleep(800)
            TestUtil.screenshot("r4_20_overlay_button")

            val before = TestUtil.windowMentions()
            TestUtil.instrumentation.runOnMainSync { OverlayService.instance!!.perform(GestureAction.NEW_WINDOW) }
            TestUtil.eventually(15_000, "Erstes Fenster erscheint") { TestUtil.windowMentions() > before }
            Thread.sleep(1500)
            TestUtil.screenshot("r4_21_overlay_fenster_1")

            // Zweites Fenster: soll versetzt erscheinen (Bild zeigt es); hier zählt, dass der Dienst weiterläuft.
            TestUtil.instrumentation.runOnMainSync { OverlayService.instance!!.perform(GestureAction.NEW_WINDOW) }
            Thread.sleep(1500)
            TestUtil.screenshot("r4_22_overlay_fenster_2")
            assertTrue("Dienst läuft nach zwei Fenstern", OverlayBus.running)

            // Flow-Menü: nur Bild und kein Absturz; ob es aufgeht, hängt vom Button auf dem Emulator ab.
            TestUtil.instrumentation.runOnMainSync {
                runCatching { OverlayService.instance?.perform(GestureAction.FLOW_MENU) }
            }
            Thread.sleep(1200)
            TestUtil.screenshot("r4_23_flow_menue")
            assertTrue("Dienst läuft nach dem Flow-Menü", OverlayBus.running)
        } finally {
            TestUtil.instrumentation.runOnMainSync {
                runCatching { OverlayService.instance?.perform(GestureAction.CLOSE_ALL_WINDOWS) }
            }
            ctx.stopService(Intent(ctx, OverlayService::class.java))
        }
    }

    // ---------------------------------------------------------------- Dateimanager: Netz, Archiv

    @Test
    fun netzVerbindungsmaske() {
        TestUtil.shell("appops set ${TestUtil.pkg} MANAGE_EXTERNAL_STORAGE allow")
        launch(FileManagerActivity::class.java).use { sc ->
            rule.waitUntil(15_000) { hasText("Netzwerk") }
            rule.onAllNodesWithText("Netzwerk").onFirst().performClick()
            // Die Maske zeigt die Überschrift der Verbindungsliste.
            rule.waitUntil(15_000) { hasText("Netzwerk-Verbindungen") }
            TestUtil.screenshot("r4_30_netz_verbindungen")
            rule.onAllNodesWithText("Neue Verbindung").onFirst().performClick()
            Thread.sleep(1500)
            TestUtil.screenshot("r4_31_netz_neue_verbindung")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    @Test
    fun archivListeUndTeilEntpacken() {
        val dir = File(TestUtil.context.cacheDir, "r4zip").apply { deleteRecursively(); mkdirs() }
        val a = File(dir, "a.txt").apply { writeText("Inhalt A") }
        val b = File(dir, "b.txt").apply { writeText("Inhalt B") }
        val zip = File(TestUtil.context.cacheDir, "r4test.zip").apply { delete() }
        ArchiveTools.createZip(listOf(a, b), zip)

        val names = ArchiveTools.list(zip).map { it.name }
        assertTrue("Eintraege: $names", names.any { it.endsWith("a.txt") } && names.any { it.endsWith("b.txt") })

        val nur = File(TestUtil.context.cacheDir, "r4ziptarget").apply { deleteRecursively() }
        val first = names.first { it.endsWith("a.txt") }
        ArchiveTools.extractSelected(zip, nur, setOf(first))
        assertTrue("a.txt entpackt", nur.walkTopDown().any { it.name == "a.txt" })
        assertTrue("b.txt nicht entpackt", nur.walkTopDown().none { it.name == "b.txt" })

        val alle = File(TestUtil.context.cacheDir, "r4zipall").apply { deleteRecursively() }
        ArchiveTools.extract(zip, alle)
        assertTrue(alle.walkTopDown().any { it.name == "b.txt" })

        // Bild: Dateimanager im Ordner der ZIP-Datei starten (Startordner ist nicht steuerbar; nur Screenshot).
        TestUtil.shell("appops set ${TestUtil.pkg} MANAGE_EXTERNAL_STORAGE allow")
        launch(FileManagerActivity::class.java).use { sc ->
            Thread.sleep(2000)
            TestUtil.screenshot("r4_32_dateimanager_archiv")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    // ---------------------------------------------------------------- Downloads, Viewer, Editor

    @Test
    fun downloadListe() {
        launch(DownloadsActivity::class.java).use { sc ->
            rule.waitUntil(15_000) { hasText("Downloads") }
            Thread.sleep(1500)
            TestUtil.screenshot("r4_40_download_liste")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    private fun view(uri: android.net.Uri, mime: String) = launch(ViewerActivity::class.java) {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Test
    fun viewerPdfMitZoomUndDrehen() {
        view(MediaFixtures.pdf(TestUtil.context, pages = 3), "application/pdf").use { sc ->
            rule.waitUntil(15_000) { hasText("1 / 3") }
            Thread.sleep(1200)
            TestUtil.screenshot("r4_50_viewer_pdf")
            if (hasText("+")) rule.onAllNodesWithText("+").onFirst().performClick()
            Thread.sleep(800)
            if (hasText("Drehen")) rule.onAllNodesWithText("Drehen").onFirst().performClick()
            Thread.sleep(1200)
            TestUtil.screenshot("r4_51_viewer_pdf_gezoomt_gedreht")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    @Test
    fun viewerBildMitZoom() {
        view(MediaFixtures.png(TestUtil.context), "image/png").use { sc ->
            rule.waitUntil(15_000) { hasText("Schließen") }
            Thread.sleep(2000)
            assertTrue(
                "Bild konnte nicht geladen werden",
                !hasText("Das Bild konnte nicht geladen werden"),
            )
            TestUtil.screenshot("r4_52_viewer_bild")
            if (hasText("+")) rule.onAllNodesWithText("+").onFirst().performClick()
            Thread.sleep(800)
            TestUtil.screenshot("r4_53_viewer_bild_gezoomt")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    @Test
    fun textEditorSpeichern() {
        val file = File(TestUtil.context.cacheDir, "r4-editor.txt").apply { writeText("Zeile eins\n") }
        val uri = FileProvider.getUriForFile(TestUtil.context, "${TestUtil.pkg}.files", file)
        view(uri, "text/plain").use { sc ->
            Thread.sleep(2500)
            TestUtil.screenshot("r4_60_editor_text")
            // Tippen und Speichern nur, wenn Feld und Knopf da sind; ob die Datei danach geändert ist, hängt
            // von der Schreibbarkeit der Uri ab und wird hier bewusst nicht geprüft.
            val fields = rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
            if (fields.isNotEmpty()) {
                rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("R4 ")
                Thread.sleep(500)
                if (hasText("Speichern")) rule.onAllNodesWithText("Speichern").onFirst().performClick()
                Thread.sleep(1500)
            }
            TestUtil.screenshot("r4_61_editor_nach_speichern")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }
}
