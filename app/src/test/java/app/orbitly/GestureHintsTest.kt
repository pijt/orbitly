package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureHintsTest {
    @Test
    fun konflikteNurBeiBelegtenAbweichenden() {
        assertTrue(GestureTuning.recommendedConflicts(GestureTuning.RECOMMENDED).isEmpty())
        assertTrue(GestureTuning.recommendedConflicts(emptyMap()).isEmpty())
        val m = mapOf(Gesture.SWIPE_UP to GestureAction.HOME, Gesture.TAP to GestureAction.NONE)
        assertEquals(listOf(Gesture.SWIPE_UP), GestureTuning.recommendedConflicts(m))
    }

    @Test
    fun nurFreieFuellenBehaeltBelegtes() {
        val m = mapOf(Gesture.TAP to GestureAction.HOME, Gesture.SWIPE_UP to GestureAction.BACK)
        val r = GestureTuning.fillUnassigned(m)
        assertEquals(GestureAction.HOME, r[Gesture.TAP])
        assertEquals(GestureAction.BACK, r[Gesture.SWIPE_UP])
        assertEquals(GestureAction.FLOW_MENU, r[Gesture.DOUBLE_TAP])
        assertEquals(GestureAction.TOGGLE_WINDOW, r[Gesture.LONG_PRESS])
    }

    @Test
    fun ziehHinweisNenntBelegung() {
        assertTrue(GestureTuning.dragHint(GestureAction.FLOW_MENU).contains("Flow-Menü öffnen"))
        assertFalse(GestureTuning.dragHint(GestureAction.NONE).contains("löst „"))
    }

    @Test
    fun bedienungshilfeHinweis() {
        val m = mapOf(Gesture.SWIPE_UP to GestureAction.HOME, Gesture.SWIPE_UP_LEFT to GestureAction.BACK)
        assertNull(GestureTuning.accessibilityWarning(m, false, true))
        val w = GestureTuning.accessibilityWarning(m, false, false)
        assertNotNull(w)
        assertTrue(w!!.contains("Nach oben wischen"))
        assertFalse(w.contains("links oben"))
        assertNull(GestureTuning.accessibilityWarning(GestureTuning.RECOMMENDED, true, false))
    }

    @Test
    fun doppeltippWartezeitHinweis() {
        assertTrue(GestureTuning.doubleTapWaitHint(GestureTuning.RECOMMENDED, 300)!!.contains("300 ms"))
        assertNull(GestureTuning.doubleTapWaitHint(mapOf(Gesture.DOUBLE_TAP to GestureAction.NONE), 300))
    }

    @Test
    fun neueSuchbegriffe() {
        assertTrue(settingsMatches("vibration", SettingsSection.FLOW_BUTTON))
        assertTrue(settingsMatches("tastatur", SettingsSection.FLOW_BUTTON))
        assertTrue(settingsMatches("halte-dauer", SettingsSection.GESTURES))
    }
}
