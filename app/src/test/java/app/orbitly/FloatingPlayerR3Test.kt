package app.orbitly

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FloatingPlayerR3Test {
    @Test fun playlistTargetNoWrap() {
        assertEquals(1, FloatingPlayerLogic.playlistTarget(0, 3, 1))
        assertNull(FloatingPlayerLogic.playlistTarget(0, 3, -1))
        assertNull(FloatingPlayerLogic.playlistTarget(2, 3, 1))
        assertNull(FloatingPlayerLogic.playlistTarget(0, 0, 1))
    }

    @Test fun skip() {
        assertEquals(15_000L, FloatingPlayerLogic.seekTarget(5_000, FloatingPlayerLogic.SKIP_MS, 100_000))
        assertEquals(0L, FloatingPlayerLogic.seekTarget(5_000, -FloatingPlayerLogic.SKIP_MS, 100_000))
    }

    @Test fun errors() {
        assertEquals("Datei nicht gefunden", FloatingPlayerLogic.errorText(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        assertEquals("Wiedergabefehler", FloatingPlayerLogic.errorText(-1))
    }

    @Test fun alphaAndLabels() {
        assertEquals(0.2f, FloatingPlayerLogic.windowAlpha(0f), 0f)
        assertEquals(1f, FloatingPlayerLogic.windowAlpha(5f), 0f)
        assertEquals(1f, FloatingPlayerLogic.windowAlpha(Float.NaN), 0f)
        assertEquals("Untertitel aus", FloatingPlayerLogic.subtitleLabel(false))
    }
}
