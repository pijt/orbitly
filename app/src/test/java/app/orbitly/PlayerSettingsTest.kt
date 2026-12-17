package app.orbitly

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerSettingsTest {
    private val c get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun standardwerte() {
        assertEquals(1f, PlayerSettings.defaultSpeed(c), 0f)
        assertEquals(10_000L, PlayerSettings.seekStepMs(c))
        assertTrue(PlayerSettings.gesturesEnabled(c))
        assertEquals(PlayerOrientation.VIDEO, PlayerSettings.orientation(c))
        assertEquals(AspectMode.FIT, PlayerSettings.defaultAspect(c))
        assertEquals(DoubleTapAction.SEEK_ZONES, PlayerSettings.doubleTapAction(c))
        assertEquals(100, PlayerSettings.volumeBoostPercent(c))
    }

    @Test fun schreibenUndLesen() {
        PlayerSettings.setDefaultSpeed(c, 9f)
        assertEquals(8f, PlayerSettings.defaultSpeed(c), 0f)
        PlayerSettings.setSeekStepSeconds(c, 30)
        assertEquals(30_000L, PlayerSettings.seekStepMs(c))
        PlayerSettings.setGesturesEnabled(c, false)
        assertFalse(PlayerSettings.seekGestureEnabled(c))
        PlayerSettings.setGesturesEnabled(c, true)
        PlayerSettings.setSeekGestureEnabled(c, false)
        assertFalse(PlayerSettings.seekGestureEnabled(c))
        PlayerSettings.setOrientation(c, PlayerOrientation.PORTRAIT)
        assertEquals(PlayerOrientation.PORTRAIT, PlayerSettings.orientation(c))
        PlayerSettings.setDefaultAspect(c, AspectMode.FILL)
        assertEquals(AspectMode.FILL, PlayerSettings.defaultAspect(c))
        PlayerSettings.setVolumeBoostPercent(c, 500)
        assertEquals(200, PlayerSettings.volumeBoostPercent(c))
    }

    @Test fun teilenSchluesselMitPlayerStore() {
        PlayerStore(c).resumeEnabled = false
        assertFalse(PlayerSettings.resumeEnabled(c))
        PlayerStore(c).backgroundAudio = true
        assertTrue(PlayerSettings.backgroundPlayback(c))
    }

    @Test fun logik() {
        assertEquals(0, PlayerSettingsLogic.boostGainMb(100))
        assertEquals(602, PlayerSettingsLogic.boostGainMb(200))
        assertEquals(0.25f, PlayerSettingsLogic.sensitivity(0f), 0f)
        assertEquals(2f, PlayerSettingsLogic.scaled(1f, 2f), 0f)
        assertEquals(0xFFFFFF00.toInt(), PlayerSettingsLogic.parseColor("#FFFF00"))
        assertEquals(0xFFFFFFFF.toInt(), PlayerSettingsLogic.parseColor("xyz"))
        assertNull(PlayerSettingsLogic.landscapeFor(PlayerOrientation.AUTO, 1920, 1080))
        assertEquals(true, PlayerSettingsLogic.landscapeFor(PlayerOrientation.VIDEO, 1920, 1080))
        assertEquals(false, PlayerSettingsLogic.landscapeFor(PlayerOrientation.VIDEO, 1080, 1920))
        assertNull(PlayerSettingsLogic.landscapeFor(PlayerOrientation.VIDEO, 0, 0))
        assertEquals(PlayerOrientation.VIDEO, PlayerOrientation.parse("kaputt"))
    }
}
