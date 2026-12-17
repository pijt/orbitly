package app.orbitly

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecordingSettingsTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun werteWerdenBegrenztGespeichertUndGeladen() {
        RecordingSettings.update(context, 500, 5, true)
        assertEquals(RecordingLogic.MAX_COUNT, RecordingSettings.burstCount)
        assertEquals(RecordingLogic.MIN_INTERVAL_MS, RecordingSettings.burstIntervalMs)
        assertTrue(RecordingSettings.micAudio)

        RecordingSettings.update(context, 8, 3_000, false)
        RecordingSettings.load(context)
        assertEquals(8, RecordingSettings.burstCount)
        assertEquals(3_000L, RecordingSettings.burstIntervalMs)
        assertFalse(RecordingSettings.micAudio)
    }

    @Test
    fun serieStartetNichtOhneDienst() {
        // Ohne laufenden CaptureService gibt es nichts zum Aufnehmen.
        assertFalse(BurstScreenshot.start(context, 5, 1_000))
        assertFalse(BurstScreenshot.isRunning)
    }
}
