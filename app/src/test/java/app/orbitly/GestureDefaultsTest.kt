package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureDefaultsTest {
    @Test
    fun tippenStartetDieTextAuswahlLangesDrueckenOeffnetDasFenster() {
        assertEquals(GestureAction.TEXT_PICKER, AppSettings.actionFor(Gesture.TAP))
        assertEquals(GestureAction.TOGGLE_WINDOW, AppSettings.actionFor(Gesture.LONG_PRESS))
        assertEquals(GestureAction.FLOW_MENU, AppSettings.actionFor(Gesture.DOUBLE_TAP))
    }

    @Test
    fun empfohleneBelegungEntsprichtDenStandardwerten() {
        Gesture.entries.forEach {
            assertEquals(GestureTuning.RECOMMENDED[it] ?: GestureAction.NONE, AppSettings.actionFor(it))
        }
        assertTrue(AppSettings.flowMenuAssigned())
    }

    @Test
    fun flowMenuHinweisNurOhneZuordnung() {
        val ohne = mapOf(Gesture.TAP to GestureAction.TEXT_PICKER)
        assertFalse(GestureTuning.flowMenuAssigned(ohne, false))
        assertTrue(GestureTuning.flowMenuAssigned(GestureTuning.RECOMMENDED, false))
        // Diagonale zählt nur im 8-Richtungen-Modus
        val diag = mapOf(Gesture.SWIPE_UP_LEFT to GestureAction.FLOW_MENU)
        assertFalse(GestureTuning.flowMenuAssigned(diag, false))
        assertTrue(GestureTuning.flowMenuAssigned(diag, true))
    }

    @Test
    fun wischgestenSindStandardmaessigFrei() {
        (Gesture.entries - Gesture.TAP - Gesture.DOUBLE_TAP - Gesture.LONG_PRESS).forEach {
            assertEquals(GestureAction.NONE, AppSettings.actionFor(it))
        }
    }

    @Test
    fun alleAktionenHabenEinenEindeutigenNamen() {
        val labels = GestureAction.entries.map { it.label }
        assertTrue(labels.all { it.isNotBlank() })
        assertEquals(labels.size, labels.toSet().size)
    }

    @Test
    fun nurSystemaktionenLaufenUeberDieBedienungshilfe() {
        // Aktionen mit needsAccessibility werden an FloatAccessibilityService.run() weitergereicht,
        // das nur diese Systemaktionen kennt. Jede andere würde stillschweigend nichts tun.
        assertEquals(
            setOf(
                GestureAction.BACK,
                GestureAction.HOME,
                GestureAction.RECENTS,
                GestureAction.APP_SWITCH,
                GestureAction.QUICK_SETTINGS,
            ),
            GestureAction.entries.filter { it.needsAccessibility }.toSet(),
        )
    }

    @Test
    fun alleGestenHabenEinenNamen() {
        assertTrue(Gesture.entries.all { it.label.isNotBlank() })
    }

    @Test
    fun vierRichtungenTeilenDenKreisInViertel() {
        assertEquals(Gesture.SWIPE_RIGHT, Gesture.swipe(10f, 3f, false))
        assertEquals(Gesture.SWIPE_UP, Gesture.swipe(3f, -10f, false))
        assertEquals(Gesture.SWIPE_LEFT, Gesture.swipe(-10f, -3f, false))
        assertEquals(Gesture.SWIPE_DOWN, Gesture.swipe(-3f, 10f, false))
        assertEquals(Gesture.SWIPE_UP, Gesture.swipe(10f, -10.5f, false))
    }

    @Test
    fun achtRichtungenKennenDiagonalen() {
        assertEquals(Gesture.SWIPE_UP_RIGHT, Gesture.swipe(10f, -10f, true))
        assertEquals(Gesture.SWIPE_UP_LEFT, Gesture.swipe(-10f, -10f, true))
        assertEquals(Gesture.SWIPE_DOWN_LEFT, Gesture.swipe(-10f, 10f, true))
        assertEquals(Gesture.SWIPE_DOWN_RIGHT, Gesture.swipe(10f, 10f, true))
        assertEquals(Gesture.SWIPE_RIGHT, Gesture.swipe(10f, -2f, true))
        assertEquals(Gesture.SWIPE_DOWN, Gesture.swipe(1f, 10f, true))
    }

    @Test
    fun diagonalenNurImAchtRichtungenModusBelegbar() {
        assertTrue(Gesture.available(false).none { it.isDiagonal })
        assertEquals(Gesture.entries.toList(), Gesture.available(true))
        assertTrue(Gesture.DOUBLE_TAP in Gesture.available(false))
    }
}

class GestureTuningTest {
    @Test
    fun zeitenUndEmpfindlichkeitWerdenBegrenzt() {
        assertEquals(150, GestureTuning.clampDoubleTapMs(10))
        assertEquals(600, GestureTuning.clampDoubleTapMs(9999))
        assertEquals(200, GestureTuning.clampLongPressMs(0))
        assertEquals(1000, GestureTuning.clampLongPressMs(5000))
        assertEquals(50, GestureTuning.clampSensitivity(1))
        assertEquals(200, GestureTuning.clampSensitivity(999))
    }

    @Test
    fun schwelleSinktBeiHoehererEmpfindlichkeit() {
        assertEquals(40f, GestureTuning.swipeThresholdPx(20, 100), 0.001f)
        assertEquals(26.667f, GestureTuning.swipeThresholdPx(20, 150), 0.01f)
        assertEquals(20f, GestureTuning.swipeThresholdPx(20, 200), 0.001f)
        assertEquals(80f, GestureTuning.swipeThresholdPx(20, 50), 0.001f)
    }

    @Test
    fun schwelleLiegtNieUnterTouchSlop() {
        for (s in GestureTuning.SENSITIVITY_MIN..GestureTuning.SENSITIVITY_MAX) {
            assertTrue(GestureTuning.swipeThresholdPx(20, s) >= 20f)
        }
        assertTrue(GestureTuning.swipeThresholdPx(20, 120) < GestureTuning.swipeThresholdPx(20, 100))
    }

    @Test
    fun jedeAktionHatBeschreibungUndGruppe() {
        assertTrue(GestureAction.entries.all { it.description.isNotBlank() })
        assertEquals(GestureAction.entries.size, GestureAction.grouped().sumOf { it.second.size })
        assertTrue(Gesture.entries.all { it.description.isNotBlank() })
        assertEquals(GestureGroup.TAPS, Gesture.DOUBLE_TAP.group)
        assertEquals(GestureGroup.SWIPES, Gesture.SWIPE_UP.group)
    }

    @Test
    fun fensterAktionenBrauchenKeineBedienungshilfe() {
        assertFalse(GestureAction.NEW_WINDOW.needsAccessibility)
        assertFalse(GestureAction.NEXT_WINDOW.needsAccessibility)
        assertFalse(GestureAction.CLOSE_ALL_WINDOWS.needsAccessibility)
        assertEquals(ActionGroup.GENERAL, GestureAction.NEW_WINDOW.group)
    }
}
