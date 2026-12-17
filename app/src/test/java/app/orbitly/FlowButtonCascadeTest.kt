package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test

class FlowButtonCascadeTest {
    @Test
    fun ersteFensterBleibtAnGemerkterLage() {
        assertEquals(100 to 200, FlowButtonLogic.cascade(100, 200, 300, 400, 0, 28, 1080, 2400))
    }

    @Test
    fun weitereFensterWerdenVersetzt() {
        assertEquals(156 to 256, FlowButtonLogic.cascade(100, 200, 300, 400, 2, 28, 1080, 2400))
    }

    @Test
    fun versatzWirdInDenBildschirmGeklemmt() {
        assertEquals(780 to 2000, FlowButtonLogic.cascade(770, 1990, 300, 400, 3, 28, 1080, 2400))
    }
}
