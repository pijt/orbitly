package app.orbitly

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Runde 18: übergebener Ordner, Archiv antippen, Suchtreffer in einem großen Ordner. */
@RunWith(AndroidJUnit4::class)
class Runde18FileManagerTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val dir = "/storage/emulated/0/0_r18"

    @Before fun vorbereiten() {
        TestUtil.prepareScreen()
        TestUtil.shell("appops set ${TestUtil.pkg} MANAGE_EXTERNAL_STORAGE allow")
        java.io.File("$dir/viele").mkdirs()
        java.io.File("$dir/.innen").mkdirs()
        java.io.File("$dir/a_paket.zip").writeText("kein echtes Archiv")
        for (i in 0 until 300) java.io.File("$dir/viele/datei_%03d.txt".format(i)).writeText("x")
        TestUtil.context.getSharedPreferences("fm_prefs", Context.MODE_PRIVATE).edit().remove("fm_open_tabs").commit()
    }

    @After fun aufraeumen() { java.io.File(dir).deleteRecursively() }

    private fun open(folder: String, block: () -> Unit) {
        ActivityScenario.launch<Activity>(
            Intent(TestUtil.context, FileManagerActivity::class.java)
                .putExtra(FileManagerActivity.EXTRA_OPEN_FOLDER, folder)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ).use { block() }
    }

    private fun waitForRow(name: String) = rule.waitUntil(30_000) {
        rule.onAllNodesWithContentDescription(name, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun ordnerExtraUndArchivAntippen() = open(dir) {
        waitForRow("Menü für a_paket.zip")
        rule.onAllNodesWithContentDescription("Datei, a_paket.zip", substring = true).onFirst().performClick()
        rule.waitForTextSafe("In aktuellen Ordner")
        TestUtil.screenshot("r18_50_archiv_antippen")
    }

    @Test fun versteckterOrdnerWirdAbgelehnt() = open("$dir/.innen") {
        rule.waitForTextSafe("Der Ordner lässt sich nicht öffnen. Vielleicht wurde er verschoben oder gelöscht.")
    }

    @Test fun suchtrefferIstSofortSichtbar() = open("$dir/viele") {
        waitForRow("Menü für datei_000.txt")
        rule.onAllNodesWithText("Suchen").onFirst().performClick()
        rule.waitForTextSafe("Sucht in diesem Ordner und allen Unterordnern.")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("datei_250")
        rule.onAllNodes(hasSetTextAction()).onFirst().performImeAction()
        rule.waitForTextSafe("1 Treffer")
        rule.onAllNodesWithText("datei_250.txt").onFirst().performClick()
        waitForRow("Menü für datei_250.txt")
        rule.onAllNodesWithContentDescription("Suchtreffer", substring = true).onFirst().assertIsDisplayed()
        TestUtil.screenshot("r18_51_suchtreffer")
    }
}
