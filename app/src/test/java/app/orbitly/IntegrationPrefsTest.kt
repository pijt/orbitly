package app.orbitly

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Einstellungsschlüssel flow_*, win_*, player_* (von den Einstellungsabschnitten gesetzt). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IntegrationPrefsTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun flowEinstellungenWerdenBegrenztUndGespeichert() {
        FlowPrefs.setSizeDp(context, 500)
        assertEquals(FlowDock.MAX_SIZE_DP, FlowPrefs.sizeDp(context))
        FlowPrefs.setIdleAlpha(context, 0f)
        assertEquals(0.1f, FlowPrefs.idleAlpha(context), 0f)
        FlowPrefs.setIdleDelayMs(context, 10)
        assertEquals(500, FlowPrefs.idleDelayMs(context))
        FlowPrefs.setIdleHide(context, 2f)
        assertEquals(0.6f, FlowPrefs.idleHide(context), 0f)
        FlowPrefs.setDock(context, false)
        FlowPrefs.setRemember(context, false)
        assertFalse(FlowPrefs.dock(context))
        assertFalse(FlowPrefs.remember(context))
    }

    @Test
    fun fensterEinstellungen() {
        WinPrefs.setAlpha(context, 0f)
        assertEquals(0.2f, WinPrefs.alpha(context), 0f)
        WinPrefs.setAlpha(context, 0.7f)
        assertEquals(0.7f, WinPrefs.alpha(context), 0f)
        WinPrefs.setDock(context, false)
        assertFalse(WinPrefs.dock(context))
    }

    @Test
    fun playerPositionenUndUntertitelgroesse() {
        val store = PlayerStore(context)
        store.savePosition("content://a/1", 30_000, 100_000)
        store.savePosition("content://a/2", 1_000, 100_000) // zu früh: wird nicht gemerkt
        assertEquals(mapOf("content://a/1" to 30_000L), store.allPositions())
        store.clearPosition("content://a/1")
        assertTrue(store.allPositions().isEmpty())
        store.subtitleSize = 0.08f
        assertEquals(0.08f, PlayerStore(context).subtitleSize, 0f)
    }

    @Test
    fun flowMenuIstOhneBedienungshilfeBelegbar() {
        assertFalse(GestureAction.FLOW_MENU.needsAccessibility)
        assertEquals(GestureAction.FLOW_MENU, AppSettings.actionFor(Gesture.DOUBLE_TAP))
    }
}
