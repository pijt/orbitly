package app.orbitly

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Runde 16: Wischen über mehrere Ansichten und Wiedergabeliste mit doppelten Dateien. */
@RunWith(AndroidJUnit4::class)
class Runde16MedienTest {
    @get:Rule
    val rule = createComposeRule()

    /** Der zweite Wisch muss von der aktuellen Ansicht ausgehen, nicht von der zuerst gezeigten. */
    @Test
    fun wischenZaehltAbDerAktuellenAnsicht() {
        rule.setContent {
            var index by remember { mutableIntStateOf(0) }
            val shown = index
            Box(
                Modifier.fillMaxSize().testTag("flaeche").appNavSwipe(
                    onPrev = { index = shown - 1 },
                    onNext = { index = shown + 1 },
                ),
            ) { Text("Ansicht $shown") }
        }
        rule.onNodeWithTag("flaeche").performTouchInput { swipeLeft() }
        rule.onNodeWithText("Ansicht 1").assertIsDisplayed()
        rule.onNodeWithTag("flaeche").performTouchInput { swipeLeft() }
        rule.onNodeWithText("Ansicht 2").assertIsDisplayed()
        rule.onNodeWithTag("flaeche").performTouchInput { swipeRight() }
        rule.onNodeWithText("Ansicht 1").assertIsDisplayed()
    }

    /** Importierte Listen können dieselbe Datei mehrfach enthalten; das darf die Ansicht nicht beenden. */
    @Test
    fun wiedergabelisteZeigtDoppelteDatei() {
        val item = FileItem("r16-doppelt.mp3", "/sdcard/r16-doppelt.mp3", false, 1L, 0L)
        rule.setContent { FloatTheme { MediaPlaylistDialog(initial = listOf(item, item), onDismiss = {}) } }
        val second = hasText("2. r16-doppelt.mp3", substring = true)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(second)
        rule.onNode(second).assertIsDisplayed()
    }
}
