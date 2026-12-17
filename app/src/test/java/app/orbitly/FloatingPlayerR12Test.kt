package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingPlayerR12Test {
    @Test fun listRoundTrip() {
        val items = listOf("content://a/1", "file:///sdcard/b.mp4")
        assertEquals(items, FloatingPlayerLogic.decodeList(FloatingPlayerLogic.encodeList(items)))
    }

    @Test fun emptyEntriesDropped() {
        assertEquals("x", FloatingPlayerLogic.encodeList(listOf("", " ", "x")))
        assertTrue(FloatingPlayerLogic.decodeList(null).isEmpty())
        assertTrue(FloatingPlayerLogic.decodeList("").isEmpty())
    }

    @Test fun clampIndex() {
        assertEquals(0, FloatingPlayerLogic.clampIndex(5, 0))
        assertEquals(2, FloatingPlayerLogic.clampIndex(9, 3))
        assertEquals(0, FloatingPlayerLogic.clampIndex(-1, 3))
        assertEquals(1, FloatingPlayerLogic.clampIndex(1, 3))
    }
}
