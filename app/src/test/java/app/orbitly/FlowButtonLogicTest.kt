package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test

class FlowButtonLogicTest {
    @Test
    fun schwelleNieUnterSlop() {
        assertEquals(20f, FlowButtonLogic.swipeMin(20, 10f), 0.001f)
    }

    @Test
    fun reglerWirktOberhalbSlop() {
        assertEquals(40f, FlowButtonLogic.swipeMin(20, 40f), 0.001f)
        assertEquals(30f, FlowButtonLogic.swipeMin(20, 30f), 0.001f)
    }
}
