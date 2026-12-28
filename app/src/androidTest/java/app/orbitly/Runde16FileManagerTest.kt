package app.orbitly

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Runde 16: Lesezeichen über das Kontextmenü eines Ordners; Hinweis im leeren Ordner. */
@RunWith(AndroidJUnit4::class)
class Runde16FileManagerTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    // Beginnt mit „0“, damit der Ordner oben in der Liste steht
    private val name = "0_r16_leer"

    @Test
    fun lesezeichenImKontextmenueUndLeererOrdner() {
        val ctx = TestUtil.context
        TestUtil.prepareScreen()
        TestUtil.shell("appops set ${TestUtil.pkg} MANAGE_EXTERNAL_STORAGE allow")
        TestUtil.shell("mkdir -p /sdcard/$name")
        // Gemerkte Reiter vergessen: der Dateimanager soll im Hauptspeicher starten
        ctx.getSharedPreferences("fm_prefs", Context.MODE_PRIVATE).edit().remove("fm_open_tabs").commit()
        val before = StorageRoots.bookmarks(ctx)
        try {
            ActivityScenario.launch<Activity>(
                Intent(ctx, FileManagerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ).use {
                rule.waitUntil(30_000) {
                    rule.onAllNodesWithContentDescription("Menü für $name").fetchSemanticsNodes().isNotEmpty()
                }
                rule.onAllNodesWithContentDescription("Menü für $name").onFirst().performClick()
                rule.waitForTextSafe("Als Lesezeichen speichern")
                TestUtil.screenshot("r16_50_dateimanager_kontextmenue")
                rule.onAllNodesWithText("Als Lesezeichen speichern").onFirst().performClick()
                TestUtil.eventually(10_000, "Lesezeichen gespeichert") {
                    StorageRoots.bookmarks(ctx).any { it.path.endsWith("/$name") }
                }
                rule.onAllNodesWithContentDescription("Ordner, $name", substring = true).onFirst().performClick()
                rule.waitForTextSafe("Dieser Ordner ist leer")
                TestUtil.screenshot("r16_51_dateimanager_leerer_ordner")
            }
        } finally {
            StorageRoots.saveBookmarks(ctx, before)
            TestUtil.shell("rm -rf /sdcard/$name")
        }
    }
}
