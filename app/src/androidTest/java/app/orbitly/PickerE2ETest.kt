package app.orbitly

import android.content.Intent
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Bedienungshilfe, Text-Auswahl und Overlay-Dienst auf einem echten Emulator. */
@RunWith(AndroidJUnit4::class)
class PickerE2ETest {

    private val component get() = "${TestUtil.pkg}/app.orbitly.FloatAccessibilityService"

    @After
    fun aufraeumen() {
        val ctx = TestUtil.context
        ctx.stopService(Intent(ctx, OverlayService::class.java))
        TestUtil.shell("settings put secure enabled_accessibility_services ''")
        TestUtil.shell("settings put secure accessibility_enabled 0")
    }

    @Test
    fun bedienungshilfeLiestTextAndererAppsUndPickerOeffnetSich() {
        val ctx = TestUtil.context
        TestUtil.grantOverlayAndNotifications()
        TestUtil.shell("settings put secure enabled_accessibility_services $component")
        TestUtil.shell("settings put secure accessibility_enabled 1")
        TestUtil.eventually(30_000, "Bedienungshilfe verbunden") { FloatAccessibilityService.instance != null }

        ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var boxes = emptyList<PickBox>()
        TestUtil.eventually(15_000, "Text der Einstellungen-App gelesen") {
            TestUtil.instrumentation.runOnMainSync { boxes = FloatAccessibilityService.instance!!.readScreenText() }
            boxes.isNotEmpty()
        }
        TestUtil.screenshot("11_einstellungen_app")
        assertTrue("Keine Textflächen gefunden (${boxes.size})", boxes.isNotEmpty())

        ctx.startForegroundService(Intent(ctx, OverlayService::class.java))
        TestUtil.eventually(15_000, "Overlay-Dienst läuft") { OverlayBus.running }
        // Nach dem Fensternamen suchen, nicht Nennungen der App zählen: Verschwindet gleichzeitig ein altes
        // Fenster der App, bliebe die Zahl sonst gleich, obwohl der Picker offen ist.
        fun pickerShown() = TextPickerOverlay.WINDOW_TITLE in TestUtil.shell("dumpsys window windows")
        TestUtil.instrumentation.runOnMainSync { OverlayService.instance!!.perform(GestureAction.TEXT_PICKER) }
        runCatching { TestUtil.eventually(30_000, "Picker-Fenster erscheint") { pickerShown() } }.onFailure {
            TestUtil.screenshot("12_text_picker_fehlt")
            var now = emptyList<PickBox>()
            TestUtil.instrumentation.runOnMainSync { now = FloatAccessibilityService.instance?.readScreenText().orEmpty() }
            val windows = TestUtil.shell("dumpsys window windows").lines().filter { l -> "Window #" in l }.joinToString(" | ") { l -> l.trim() }
            throw AssertionError("${it.message}: Aufnahme gefragt=${ScreenPickResume.hasPending} Texte=${boxes.size}/${now.size} Fenster=$windows")
        }
        Thread.sleep(800)
        TestUtil.screenshot("12_text_picker")
    }

    @Test
    fun antippenDesButtonsLoestDieTextAuswahlAus() {
        // Standardbelegung: Tippen -> Text-Auswahl. Muss ohne Bedienungshilfe nicht abstürzen,
        // sondern auf Texterkennung bzw. den Hinweis ausweichen.
        val ctx = TestUtil.context
        TestUtil.grantOverlayAndNotifications()
        ctx.startForegroundService(Intent(ctx, OverlayService::class.java))
        TestUtil.eventually(15_000, "Overlay-Dienst läuft") { OverlayBus.running }
        TestUtil.instrumentation.runOnMainSync { OverlayService.instance!!.perform(GestureAction.TEXT_PICKER) }
        Thread.sleep(1000)
        assertTrue("Dienst ist abgestürzt", OverlayBus.running)
        TestUtil.screenshot("13_picker_ohne_bedienungshilfe")
        // Offenen Erlaubnisdialog ablehnen: Danach darf nichts vorgemerkt bleiben.
        TestUtil.eventually(20_000, "Vormerkung nach dem Ablehnen verworfen") {
            if (ScreenPickResume.hasPending) TestUtil.shell("input keyevent KEYCODE_BACK")
            Thread.sleep(500)
            !ScreenPickResume.hasPending
        }
    }
}
