package app.orbitly

import android.app.Activity
import android.content.Intent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runde 12: Filter im Zwischenablage-Verlauf (Suchfeld und Knöpfe "Angeheftet" / "Heute").
 * Einträge kommen direkt über [ClipboardStore]; sie haben ein eindeutiges Kennzeichen und werden am Ende gelöscht.
 * Nichts davon ist bisher gelaufen; erst die CI zeigt, ob es besteht.
 */
@RunWith(AndroidJUnit4::class)
class Runde12ClipboardFilterTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @org.junit.Before
    fun ruhigerStart() {
        TestUtil.prepareScreen()
    }

    @Test
    fun suchfeldUndFilterknoepfe() {
        val ctx = TestUtil.context
        ClipboardStore.init(ctx)
        val stamp = System.currentTimeMillis()
        val alpha = "r12alpha$stamp"
        val beta = "r12beta$stamp"
        ClipboardStore.add(alpha)
        ClipboardStore.add(beta)
        val ids = ClipboardStore.query("r12", 10).filter { it.text == alpha || it.text == beta }
        try {
            assertTrue("beide Einträge gespeichert", ids.size == 2)
            ClipboardStore.setPinned(ids.first { it.text == alpha }.id, true)

            ActivityScenario.launch<Activity>(
                Intent(ctx, ClipboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ).use {
                rule.waitForTextSafe(alpha, substring = true)
                Thread.sleep(300)
                TestUtil.screenshot("r12_01_zwischenablage_alle")

                // Suchfeld: nur der passende Eintrag bleibt
                rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput(alpha)
                rule.waitUntil("beta nach Suche weg", 15_000) { !rule.hasTextSafe(beta, substring = true) }
                assertTrue("alpha nach Suche sichtbar", rule.hasTextSafe(alpha, substring = true))
                Thread.sleep(300)
                TestUtil.screenshot("r12_02_zwischenablage_suche")

                // Suche leeren, Filter "Angeheftet": der angeheftete Eintrag bleibt sichtbar
                rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("")
                rule.onAllNodesWithText("Angeheftet").onFirst().performClick()
                rule.waitUntil("alpha unter Angeheftet sichtbar", 15_000) { rule.hasTextSafe(alpha, substring = true) }
                Thread.sleep(300)
                TestUtil.screenshot("r12_03_zwischenablage_angeheftet")
            }
        } finally {
            ids.forEach { ClipboardStore.delete(it.id) }
        }
    }
}
