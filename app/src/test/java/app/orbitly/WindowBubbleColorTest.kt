package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowBubbleColorTest {
    @Test fun alphaIsCCAndRgbKept() {
        val c = WindowGeometry.bubbleColor(0xFF1E6FD9)
        assertEquals(0xCC, (c ushr 24) and 0xFF)
        assertEquals(0x1E6FD9, c and 0xFFFFFF)
    }

    @Test fun everyAccentKeepsRgb() {
        Accent.values().forEach {
            assertEquals((it.argb and 0xFFFFFF).toInt(), WindowGeometry.bubbleColor(it.argb) and 0xFFFFFF)
        }
    }
}
