package app.orbitly

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WindowPrefsTest {
    private val c: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun boundsRoundTrip() {
        assertArrayEquals(intArrayOf(1, 2, 300, 400), WindowPrefs.decodeBounds(WindowPrefs.encodeBounds(1, 2, 300, 400)))
        assertNull(WindowPrefs.decodeBounds("1,2,0,4"))
        assertNull(WindowPrefs.decodeBounds("a,2,3,4"))
        assertNull(WindowPrefs.decodeBounds(null))
    }

    @Test fun boundsPerTypeAndRememberSwitch() {
        WindowPrefs.setRememberBounds(c, true)
        WindowPrefs.saveBounds(c, WindowPrefs.TYPE_MAIN, 10, 20, 500, 600)
        assertArrayEquals(intArrayOf(10, 20, 500, 600), WindowPrefs.bounds(c, WindowPrefs.TYPE_MAIN))
        assertNull(WindowPrefs.bounds(c, WindowPrefs.TYPE_PLAYER))
        WindowPrefs.setRememberBounds(c, false)
        assertNull(WindowPrefs.bounds(c, WindowPrefs.TYPE_MAIN))
        WindowPrefs.setRememberBounds(c, true)
        WindowPrefs.clearBounds(c)
        assertNull(WindowPrefs.bounds(c, WindowPrefs.TYPE_MAIN))
    }

    @Test fun thresholdAndAlphaClamped() {
        WindowPrefs.setDockThresholdDp(c, 999)
        assertEquals(WindowPrefs.MAX_THRESHOLD_DP, WindowPrefs.dockThresholdDp(c))
        WindowPrefs.setAlpha(c, 0f)
        assertEquals(0.2f, WindowPrefs.alpha(c), 0f)
        WindowPrefs.setTitleBar(c, false)
        assertFalse(WindowPrefs.titleBar(c))
    }

    @Test fun fitBoundsKeepsWindowOnScreen() {
        val r = WindowGeometry.fitBounds(2000, 2000, 5000, 100, 240, 200, 1080, 2000)
        assertArrayEquals(intArrayOf(0, 1800, 1080, 200), r)
    }
}
