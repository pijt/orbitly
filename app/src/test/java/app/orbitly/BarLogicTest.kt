package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BarLogicTest {
    @Test fun scrollDownHides() = assertFalse(BarLogic.nextVisible(true, 200, 100))
    @Test fun scrollUpShows() = assertTrue(BarLogic.nextVisible(false, 100, 200))
    @Test fun smallMoveKeepsState() {
        assertTrue(BarLogic.nextVisible(true, 104, 100))
        assertFalse(BarLogic.nextVisible(false, 96, 100))
    }
    @Test fun topAlwaysShows() = assertTrue(BarLogic.nextVisible(false, 0, 50))
    @Test fun tabBarOnlyWithMultipleTabs() {
        assertFalse(BarLogic.showTabBar(1, false))
        assertTrue(BarLogic.showTabBar(2, false))
        assertTrue(BarLogic.showTabBar(1, true))
    }
    @Test fun barsShown() {
        assertTrue(BarLogic.barsShown(false, false, false))
        assertFalse(BarLogic.barsShown(false, true, false))
        assertTrue(BarLogic.barsShown(true, true, false))
        assertFalse(BarLogic.barsShown(true, false, true))
    }
}
