package app.orbitly

import android.content.Intent
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaEditorTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun audioWirdZuM4aUmgewandelt() {
        val uri = MediaFixtures.wav(TestUtil.context)
        val intent = Intent(TestUtil.context, MediaEditorActivity::class.java)
            .setDataAndType(uri, "audio/wav")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<MediaEditorActivity>(intent).use {
            rule.waitUntil(15_000) { rule.onAllNodesWithText("Audio speichern").fetchSemanticsNodes().isNotEmpty() }
            TestUtil.screenshot("08_editor_audio")
            rule.onNodeWithText("Audio speichern").performClick()
            rule.waitUntil(120_000) {
                rule.onAllNodes(hasText("Fertig:", substring = true) or hasText("Fehlgeschlagen:", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            TestUtil.screenshot("09_editor_ergebnis")
            rule.onNodeWithText("Fehlgeschlagen:", substring = true).assertDoesNotExist()
            rule.onNodeWithText("Fertig:", substring = true).assertExists()
        }
    }
}
