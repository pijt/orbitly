package app.orbitly

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppSettingsTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun designUndAkzentWerdenGesetzt() {
        AppSettings.setThemeMode(context, ThemeMode.DARK)
        AppSettings.setAccent(context, Accent.GREEN)
        assertEquals(ThemeMode.DARK, AppSettings.themeMode)
        assertEquals(Accent.GREEN, AppSettings.accent)
        val p = context.getSharedPreferences("orbitly_prefs", android.content.Context.MODE_PRIVATE)
        assertEquals("DARK", p.getString("theme", null))
        assertEquals("GREEN", p.getString("accent", null))
    }

    @Test
    fun schalterWerdenGesetzt() {
        AppSettings.setAutoHide(context, false)
        AppSettings.setWatermark(context, true)
        AppSettings.setConfirmScreenshot(context, true)
        AppSettings.setHideDuringRecording(context, false)
        assertFalse(AppSettings.autoHide)
        assertTrue(AppSettings.watermark)
        assertTrue(AppSettings.confirmScreenshot)
        assertFalse(AppSettings.hideDuringRecording)
    }

    @Test
    fun gestenZuordnungWirdGespeichert() {
        AppSettings.setGestureAction(context, Gesture.SWIPE_UP, GestureAction.TEXT_PICKER)
        assertEquals(GestureAction.TEXT_PICKER, AppSettings.actionFor(Gesture.SWIPE_UP))
        val p = context.getSharedPreferences("orbitly_prefs", android.content.Context.MODE_PRIVATE)
        assertEquals("TEXT_PICKER", p.getString("gesture_SWIPE_UP", null))
    }

    @Test
    fun gestenZeitenWerdenBegrenztUndGespeichert() {
        AppSettings.setDoubleTapMs(context, 5000)
        AppSettings.setLongPressMs(context, 100)
        AppSettings.setSwipeSensitivity(context, 150)
        assertEquals(600L, AppSettings.doubleTapTimeoutMs())
        assertEquals(200L, AppSettings.longPressTimeoutMs())
        assertEquals(40f, AppSettings.swipeThresholdPx(30), 0.001f)
        val p = context.getSharedPreferences("orbitly_prefs", android.content.Context.MODE_PRIVATE)
        assertEquals(600, p.getInt("flow_double_tap_ms", -1))
        AppSettings.resetGestureTuning(context)
        assertEquals(300L, AppSettings.doubleTapTimeoutMs())
    }

    @Test
    fun suchmaschinenVorlagenEnthaltenPlatzhalter() {
        SearchEngine.entries.forEach {
            assertTrue(it.template.contains("%s"))
            assertTrue(it.home.startsWith("https://"))
        }
    }
}
