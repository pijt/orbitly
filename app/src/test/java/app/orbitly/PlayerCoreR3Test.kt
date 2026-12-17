package app.orbitly

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerCoreR3Test {
    @Test fun boostSplitAndCombine() {
        assertEquals(0.5f to 100, VolumeBoostMath.split(0.5f))
        assertEquals(1f to 100, VolumeBoostMath.split(1f))
        assertEquals(1f to 150, VolumeBoostMath.split(1.5f))
        assertEquals(1f to 200, VolumeBoostMath.split(5f))
        assertEquals(1.5f, VolumeBoostMath.combined(0.2f, 150), 0.001f)
        assertEquals(0.4f, VolumeBoostMath.combined(0.4f, 100), 0.001f)
    }

    @Test fun boostDragClamps() {
        assertEquals(2f, VolumeBoostMath.afterDrag(1.9f, -1000f, 1000f), 0f)
        assertEquals(0f, VolumeBoostMath.afterDrag(0.1f, 1000f, 1000f), 0f)
    }

    @Test fun brightnessMemory() {
        assertEquals(0.3f, BrightnessMemory.initial(0.3f, 0.8f, true)!!, 0f)
        assertEquals(0.8f, BrightnessMemory.initial(null, 0.8f, true)!!, 0f)
        assertNull(BrightnessMemory.initial(null, 0.8f, false))
        assertNull(BrightnessMemory.initial(null, null, true))
    }

    @Test fun rotation() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, OrientationLogic.rotated(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, OrientationLogic.rotated(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT))
    }

    @Test fun zoomResetOnlyWhenCenterFree() {
        val c = PlayerGestureMath.TapZone.TOGGLE
        assertTrue(PlayerGestureMath.doubleTapResetsZoom(DoubleTapAction.NONE, c, 2f))
        assertFalse(PlayerGestureMath.doubleTapResetsZoom(DoubleTapAction.PLAY_PAUSE, c, 2f))
        assertFalse(PlayerGestureMath.doubleTapResetsZoom(DoubleTapAction.NONE, c, 1f))
        assertFalse(PlayerGestureMath.doubleTapResetsZoom(DoubleTapAction.NONE, PlayerGestureMath.TapZone.BACK, 2f))
    }

    @Test fun speedsSingleSource() {
        assertEquals(PlayerHudLogic.SPEEDS, PlayerGestureMath.SPEEDS)
    }
}
