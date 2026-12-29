package app.orbitly

import android.app.Activity
import android.content.Intent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Runde 18: Kopieren schließt die Vollbildansicht; „Rückgängig“ holt einen gelöschten Eintrag samt Anheftung zurück. */
@RunWith(AndroidJUnit4::class)
class Runde18ClipboardTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val text = "r18clip${System.currentTimeMillis()}"

    @Before
    fun eintragAnlegen() {
        TestUtil.prepareScreen()
        ClipboardStore.init(TestUtil.context)
        ClipboardStore.add(text)
    }

    @After
    fun aufraeumen() {
        ClipboardStore.query(text, 5).forEach { ClipboardStore.delete(it.id) }
    }

    /** Öffnet die Ansicht und sucht nach [text], damit nur dieser Eintrag in der Liste steht. */
    private fun open(block: (ActivityScenario<Activity>) -> Unit) {
        ActivityScenario.launch<Activity>(
            Intent(TestUtil.context, ClipboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ).use { sc ->
            rule.waitForTextSafe("Im Verlauf suchen")
            rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput(text)
            rule.waitUntil("nur ein Treffer", 15_000) { rule.hasTextSafe("1 Eintrag ·", substring = true) }
            block(sc)
        }
    }

    @Test
    fun kopierenSchliesst() = open { sc ->
        rule.onAllNodesWithText("Kopieren").onFirst().performScrollTo().performClick()
        TestUtil.eventually(10_000, "Ansicht nach dem Kopieren geschlossen") { sc.state == Lifecycle.State.DESTROYED }
    }

    @Test
    fun rueckgaengigHoltEintragSamtAnheftung() {
        val id = ClipboardStore.query(text, 5).single().id
        ClipboardStore.setPinned(id, true)
        val before = ClipboardStore.query(text, 5).single()
        open {
            rule.onAllNodesWithText("Löschen").onFirst().performScrollTo().performClick()
            rule.waitForTextSafe("Diesen Eintrag löschen?")
            rule.onAllNodesWithText("Löschen").onLast().performScrollTo().performClick()
            rule.waitForTextSafe("Eintrag gelöscht")
            assertEquals(0, ClipboardStore.query(text, 5).size)
            TestUtil.screenshot("r18_17_zwischenablage_rueckgaengig")
            rule.onAllNodesWithText("Rückgängig").onFirst().performClick()
            TestUtil.eventually(5_000, "Eintrag zurück") { ClipboardStore.query(text, 5).singleOrNull() == before }
        }
    }
}
