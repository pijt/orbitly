package app.orbitly

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Nach dem Wiederherstellen gelten die Werte sofort, ohne Neustart der App. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupRestoreR18Test {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @After fun aufraeumen() {
        HideRules.current().patterns.forEach { HideRules.removePattern(context, it) }
        HideRules.setAutoForget(context, true)
        AppSettings.setAccent(context, Accent.BLUE)
        AppSettings.setGestureAction(context, Gesture.SWIPE_UP, GestureAction.NONE)
        BrowserSettings.updateHomepage("")
    }

    @Test fun werteGeltenSofort() {
        HideRules.setAutoForget(context, false)
        AppSettings.load(context)
        BrowserSettings.load(context)
        AppSettings.setAccent(context, Accent.BLUE)
        HideRules.addPattern(context, "r18-alt*")
        HideRules.addPattern(context, "r18-bleibt*")

        val data = mapOf<String, Map<String, Any>>(
            "orbitly_prefs" to mapOf("accent" to "GREEN", "gesture_SWIPE_UP" to "TEXT_PICKER"),
            "hide_rules" to mapOf("patterns" to "r18-bleibt*\nr18-neu*", "auto_forget" to false),
            "orbitly_browser" to mapOf("homepage" to "https://r18.example"),
        )
        BackupIo.write(context, data)
        BackupIo.refresh(context, data)

        assertEquals(Accent.GREEN, AppSettings.accent)
        assertEquals(GestureAction.TEXT_PICKER, AppSettings.actionFor(Gesture.SWIPE_UP))
        assertEquals(listOf("r18-bleibt*", "r18-neu*"), HideRules.current().patterns)
        assertFalse(HideRules.autoForget(context))
        assertEquals("https://r18.example", BrowserSettings.homepage)
    }

    @Test fun hinweiseNennenInhaltOhnePrivatenBereich() {
        val text = BackupPreviewLogic.CREATE_TEXT
        assertTrue(text.contains("nicht verschlüsselt") && text.contains("Pfade und Verläufe im Klartext"))
        for (t in listOf(text, BackupPreviewLogic.RESTORED_TEXT)) {
            assertFalse(t.contains("privat", ignoreCase = true) || t.contains("ausgeblendet", ignoreCase = true))
        }
        assertFalse(BackupPreviewLogic.RESTORED_TEXT.contains("Gerät"))
    }
}
