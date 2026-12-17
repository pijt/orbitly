package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserPermLogicTest {
    @Test
    fun androidFor_mapsCameraAndMic() {
        val r = BrowserPermLogic.androidFor(listOf("v", "a", "x", "v"), "v", "a")
        assertEquals(listOf("android.permission.CAMERA", "android.permission.RECORD_AUDIO"), r)
    }

    @Test
    fun missing_filtersGranted() {
        assertEquals(listOf("b"), BrowserPermLogic.missing(listOf("a", "b")) { it == "a" })
    }

    @Test
    fun locationGranted_anyOne() {
        assertTrue(BrowserPermLogic.locationGranted(mapOf("f" to false, "c" to true)))
        assertFalse(BrowserPermLogic.locationGranted(mapOf("f" to false)))
        assertFalse(BrowserPermLogic.locationGranted(emptyMap()))
    }

    @Test
    fun allGranted_requiresAll() {
        assertTrue(BrowserPermLogic.allGranted(mapOf("a" to true)))
        assertFalse(BrowserPermLogic.allGranted(mapOf("a" to true, "b" to false)))
        assertFalse(BrowserPermLogic.allGranted(emptyMap()))
    }
}
