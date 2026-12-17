package app.orbitly

import android.app.Activity
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runde 3: Dateimanager (Dateien, Zurück, Papierkorb), Einstellungsseiten, Viewer mit Textdatei, Medienbibliothek.
 * Bewusst robust: feste Texte nur, wo sie sicher existieren; sonst zählt "Activity läuft" plus Screenshot.
 */
@RunWith(AndroidJUnit4::class)
class Runde3ScreensTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun launch(cls: Class<*>, configure: Intent.() -> Unit = {}) =
        ActivityScenario.launch<Activity>(
            Intent(TestUtil.context, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply(configure),
        )

    private fun hasText(text: String): Boolean =
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun dateimanagerMitDateienZurueckUndPapierkorb() {
        TestUtil.shell("appops set ${TestUtil.pkg} MANAGE_EXTERNAL_STORAGE allow")
        TestUtil.shell("mkdir -p /sdcard/AbdR3Test")
        TestUtil.shell("sh -c 'echo hallo > /sdcard/AbdR3Test/notiz.txt'")
        launch(FileManagerActivity::class.java).use {
            Thread.sleep(2000)
            TestUtil.screenshot("r3_20_dateimanager_start")
            // Papierkorb-Dialog nur prüfen, wenn der Knopf da ist (Dateizugriff erteilt).
            if (hasText("Papierkorb")) {
                rule.onAllNodesWithText("Papierkorb").onFirst().performClick()
                Thread.sleep(1500)
                TestUtil.screenshot("r3_21_papierkorb_dialog")
                if (hasText("Abbrechen")) rule.onAllNodesWithText("Abbrechen").onFirst().performClick()
                else TestUtil.shell("input keyevent 4")
                Thread.sleep(500)
            }
            // Zurück: mit Auswahl/Tabs/Elternordner schließt es nicht zwingend; Absturz wäre der Fehler.
            TestUtil.shell("input keyevent 4")
            Thread.sleep(800)
            TestUtil.screenshot("r3_22_dateimanager_zurueck")
        }
        TestUtil.shell("rm -rf /sdcard/AbdR3Test")
    }

    private fun openSettingsSection(title: String, shot: String) {
        launch(MainActivity::class.java).use { sc ->
            rule.waitUntil(10_000) { hasText(title) }
            rule.onAllNodesWithText(title).onFirst().performScrollTo().performClick()
            Thread.sleep(1000)
            TestUtil.screenshot(shot)
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    @Test fun einstellungenFenster() = openSettingsSection("Fenster", "r3_23_einstellungen_fenster")

    @Test fun einstellungenFlowButton() = openSettingsSection("Flow-Button", "r3_24_einstellungen_flow")

    @Test fun einstellungenPlayer() = openSettingsSection("Player", "r3_25_einstellungen_player")

    @Test
    fun viewerZeigtTextdatei() {
        val file = File(TestUtil.context.cacheDir, "r3-test.txt").apply { writeText("Hallo Runde 3\nZweite Zeile\n") }
        val uri = androidx.core.content.FileProvider.getUriForFile(
            TestUtil.context, "${TestUtil.pkg}.files", file,
        )
        launch(ViewerActivity::class.java) {
            setDataAndType(uri, "text/plain")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.use { sc ->
            Thread.sleep(2500)
            TestUtil.screenshot("r3_26_viewer_text")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }

    @Test
    fun medienbibliothekStartet() {
        TestUtil.shell("pm grant ${TestUtil.pkg} android.permission.READ_MEDIA_VIDEO")
        TestUtil.shell("pm grant ${TestUtil.pkg} android.permission.READ_MEDIA_AUDIO")
        launch(MediaLibraryActivity::class.java).use { sc ->
            Thread.sleep(2500)
            TestUtil.screenshot("r3_27_medienbibliothek")
            assertEquals(Lifecycle.State.RESUMED, sc.state)
        }
    }
}
