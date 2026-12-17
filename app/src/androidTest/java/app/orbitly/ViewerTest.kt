package app.orbitly

import android.content.Intent
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ViewerTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun view(uri: android.net.Uri, mime: String) = ActivityScenario.launch<ViewerActivity>(
        Intent(TestUtil.context, ViewerActivity::class.java)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    @Test
    fun pdfWirdSeitenweiseGerendert() {
        view(MediaFixtures.pdf(TestUtil.context, pages = 2), "application/pdf").use {
            rule.waitUntil(15_000) { rule.onAllNodesWithText("1 / 2").fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(1500)
            TestUtil.screenshot("05_pdf")
        }
    }

    @Test
    fun bildWirdGeladen() {
        view(MediaFixtures.png(TestUtil.context), "image/png").use {
            rule.onNodeWithText("Schließen").assertExists()
            Thread.sleep(2500)
            assertTrue(
                "Bild konnte nicht geladen werden",
                rule.onAllNodesWithText("Das Bild konnte nicht geladen werden").fetchSemanticsNodes().isEmpty(),
            )
            TestUtil.screenshot("06_bild")
        }
    }

    @Test
    fun audioWirdAbgespieltUndDauerErkannt() {
        view(MediaFixtures.wav(TestUtil.context), "audio/wav").use {
            rule.waitUntil(20_000) { rule.onAllNodesWithText("0:01").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(
                rule.onAllNodes(hasText("Pause") or hasText("Abspielen")).fetchSemanticsNodes().isNotEmpty(),
            )
            TestUtil.screenshot("07_audio")
        }
    }
}
