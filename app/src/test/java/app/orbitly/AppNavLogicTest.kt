package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AppNavLogicTest {
    @Test fun zurueckReihenfolge() {
        assertEquals(AppNavBackStep.END_SELECTION, AppNavLogic.backStep(true, true, true, false))
        assertEquals(AppNavBackStep.LEAVE_SEARCH, AppNavLogic.backStep(false, true, true, false))
        assertEquals(AppNavBackStep.LEAVE_SUBLEVEL, AppNavLogic.backStep(false, false, true, false))
        assertEquals(AppNavBackStep.TO_START_VIEW, AppNavLogic.backStep(false, false, false, false))
        assertEquals(AppNavBackStep.EXIT, AppNavLogic.backStep(false, false, false, true))
    }

    @Test fun wischrichtung() {
        assertEquals(1, AppNavLogic.swipeDirection(-200f))
        assertEquals(-1, AppNavLogic.swipeDirection(200f))
        assertEquals(0, AppNavLogic.swipeDirection(50f))
    }

    @Test fun nachbar() {
        assertEquals(2, AppNavLogic.neighbour(1, 4, 1))
        assertNull(AppNavLogic.neighbour(0, 4, -1))
        assertNull(AppNavLogic.neighbour(3, 4, 1))
        assertNull(AppNavLogic.neighbour(1, 4, 0))
    }

    @Test fun weitereAppsOhneAktuelle() {
        val list = AppNavLogic.otherApps(AppTarget.GALLERY)
        assertFalse(AppTarget.GALLERY in list)
        assertEquals(3, list.size)
        assertEquals(4, AppNavLogic.otherApps(null).size)
    }
}
