package app.orbitly

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Jede Seite muss ohne Absturz starten und ihren Titel zeigen. */
@RunWith(AndroidJUnit4::class)
class ActivitiesTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun open(cls: Class<*>) =
        ActivityScenario.launch<android.app.Activity>(Intent(TestUtil.context, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    @Test
    fun dateimanager() {
        open(FileManagerActivity::class.java).use {
            rule.onNodeWithText("Dateien").assertExists()
            TestUtil.screenshot("02_dateimanager")
        }
    }

    @Test
    fun zwischenablageVerlauf() {
        open(ClipboardActivity::class.java).use {
            rule.onNodeWithText("Zwischenablage-Verlauf").assertExists()
            rule.onNodeWithText("Jetzt übernehmen").assertExists()
            TestUtil.screenshot("03_zwischenablage")
        }
    }

    @Test
    fun medienEditor() {
        open(MediaEditorActivity::class.java).use {
            rule.onNodeWithText("Komprimieren und Schneiden").assertExists()
            rule.onNodeWithText("Datei(en) wählen").assertExists()
            TestUtil.screenshot("04_editor_leer")
        }
    }
}
