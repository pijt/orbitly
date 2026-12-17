package app.orbitly

import android.content.pm.ActivityInfo
import android.net.Uri
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayerCoreTest {
    @Test fun orientationByVideo() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, OrientationLogic.requested(PlayerOrientation.VIDEO, 1920, 1080))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, OrientationLogic.requested(PlayerOrientation.VIDEO, 1080, 1920))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR, OrientationLogic.requested(PlayerOrientation.VIDEO, 0, 0))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, OrientationLogic.requested(PlayerOrientation.PORTRAIT, 1920, 1080))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, OrientationLogic.requested(PlayerOrientation.LANDSCAPE, 1080, 1920))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR, OrientationLogic.requested(PlayerOrientation.AUTO, 1080, 1920))
    }

    @Test fun endBehaviorMapping() {
        assertEquals(Player.REPEAT_MODE_OFF, EndBehavior.NEXT.repeatMode)
        assertEquals(Player.REPEAT_MODE_ALL, EndBehavior.LOOP_ALL.repeatMode)
        assertEquals(Player.REPEAT_MODE_ONE, EndBehavior.LOOP_ONE.repeatMode)
        assertTrue(EndBehavior.STOP.pauseAtEnd)
        assertFalse(EndBehavior.NEXT.pauseAtEnd)
        assertEquals(EndBehavior.NEXT, EndBehavior.fromKey("unbekannt"))
    }

    @Test fun streamDetection() {
        assertTrue(StreamUri.isStream(Uri.parse("https://x.de/a.m3u8?t=1")))
        assertFalse(StreamUri.isStream(Uri.parse("content://media/1")))
        assertEquals("application/x-mpegURL", StreamUri.mimeHint(Uri.parse("https://x.de/a.m3u8?t=1")))
        assertEquals("application/dash+xml", StreamUri.mimeHint(Uri.parse("http://x.de/a.MPD")))
        assertNull(StreamUri.mimeHint(Uri.parse("https://x.de/a.mp4")))
    }
}
