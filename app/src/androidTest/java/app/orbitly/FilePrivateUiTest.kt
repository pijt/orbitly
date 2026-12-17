package app.orbitly

import android.app.Activity
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Privat-Modus im Dateimanager: Hinweisleiste erscheint und verschwindet mit „Beenden“. */
@RunWith(AndroidJUnit4::class)
class FilePrivateUiTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun leisteMitBeenden() {
        TestUtil.prepareScreen()
        PrivateMode.enter()
        try {
            ActivityScenario.launch<Activity>(
                Intent(TestUtil.context, FileManagerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ).use {
                rule.waitForTextSafe("Privat-Modus")
                TestUtil.screenshot("r15A-dateimanager-privat")
                rule.onAllNodesWithText("Beenden")[0].performClick()
                rule.waitUntil(10_000) { !rule.hasTextSafe("Privat-Modus") }
                assertFalse(PrivateMode.active)
                TestUtil.screenshot("r15A-dateimanager-normal")
            }
        } finally {
            PrivateMode.leave()
        }
    }
}
