package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowDockTest {
    @Test fun dockLinksUndRechts() {
        assertEquals(0, FlowDock.dockX(100, 100, 1080))
        assertEquals(980, FlowDock.dockX(700, 100, 1080))
    }

    @Test fun mitteGehtNachRechts() {
        assertFalse(FlowDock.isLeft(490, 100, 1080))
        assertTrue(FlowDock.isLeft(489, 100, 1080))
    }

    @Test fun yWirdBegrenzt() {
        assertEquals(0, FlowDock.clampY(-50, 100, 2000))
        assertEquals(1900, FlowDock.clampY(2500, 100, 2000))
        assertEquals(0, FlowDock.clampY(10, 3000, 2000))
    }

    @Test fun leerlaufRagtUeberDenRand() {
        assertEquals(-50, FlowDock.idleX(true, 100, 1080, 0.5f))
        assertEquals(1030, FlowDock.idleX(false, 100, 1080, 0.5f))
        assertEquals(0, FlowDock.idleX(true, 100, 1080, 0f))
        assertEquals(-60, FlowDock.idleX(true, 100, 1080, 5f))
    }

    @Test fun groesseWirdBegrenzt() {
        assertEquals(FlowDock.MIN_SIZE_DP, FlowDock.clampSizeDp(1))
        assertEquals(FlowDock.MAX_SIZE_DP, FlowDock.clampSizeDp(500))
        assertEquals(56, FlowDock.clampSizeDp(56))
    }

    @Test fun clampXOhneAndocken() {
        assertEquals(0, FlowDock.clampX(-5, 100, 1080))
        assertEquals(980, FlowDock.clampX(2000, 100, 1080))
    }
}

class FlowDockSnapTest {
    @Test fun keinLeerlaufBeiOffenemMenue() {
        assertFalse(FlowDock.mayGoIdle(true))
        assertTrue(FlowDock.mayGoIdle(false))
    }

    @Test fun andockSchritt() {
        assertEquals(100, FlowDock.snapStep(100, 0, 0f))
        assertEquals(50, FlowDock.snapStep(100, 0, 0.5f))
        assertEquals(0, FlowDock.snapStep(100, 0, 1f))
        assertEquals(0, FlowDock.snapStep(100, 0, 7f))
    }
}
