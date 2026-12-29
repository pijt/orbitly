package app.orbitly

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class RecordingLogicTest {

    @Test
    fun anzahlUndAbstandWerdenBegrenzt() {
        assertEquals(RecordingLogic.MIN_COUNT, RecordingLogic.clampCount(0))
        assertEquals(RecordingLogic.MAX_COUNT, RecordingLogic.clampCount(999))
        assertEquals(7, RecordingLogic.clampCount(7))
        assertEquals(RecordingLogic.MIN_INTERVAL_MS, RecordingLogic.clampIntervalMs(10))
        assertEquals(RecordingLogic.MAX_INTERVAL_MS, RecordingLogic.clampIntervalMs(10_000_000))
        assertEquals(2_500L, RecordingLogic.clampIntervalMs(2_500))
    }

    @Test
    fun bereichWirdGeradeUndBegrenzt() {
        assertEquals(
            RecordingLogic.Region(10, 20, 110, 220),
            RecordingLogic.alignRegion(10, 20, 111, 221, 1080, 2400),
        )
        // Aufgezogen von rechts unten nach links oben: gleiches Ergebnis.
        assertEquals(
            RecordingLogic.Region(10, 20, 110, 220),
            RecordingLogic.alignRegion(111, 221, 10, 20, 1080, 2400),
        )
        assertEquals(
            RecordingLogic.Region(0, 0, 1080, 2400),
            RecordingLogic.alignRegion(-50, -50, 2000, 3000, 1080, 2400),
        )
    }

    @Test
    fun zuKleinerBereichGibtNull() {
        assertNull(RecordingLogic.alignRegion(0, 0, 63, 500, 1080, 2400))
        assertNull(RecordingLogic.alignRegion(0, 0, 500, 63, 1080, 2400))
        assertNotNull(RecordingLogic.alignRegion(0, 0, 64, 64, 1080, 2400))
        assertNull(RecordingLogic.alignRegion(0, 0, 500, 500, 0, 0))
    }

    @Test
    fun vollbildWirdErkannt() {
        assertTrue(RecordingLogic.isFullScreen(RecordingLogic.Region(0, 0, 1080, 2400), 1080, 2400))
        assertFalse(RecordingLogic.isFullScreen(RecordingLogic.Region(10, 10, 500, 500), 1080, 2400))
    }

    @Test
    fun zuschnittInNormierteKoordinaten() {
        // Reihenfolge: links, rechts, unten, oben; y zeigt nach oben.
        assertArrayEquals(
            floatArrayOf(-1f, 0f, 0f, 1f),
            RecordingLogic.cropNdc(RecordingLogic.Region(0, 0, 540, 1200), 1080, 2400),
            0.0001f,
        )
        assertArrayEquals(
            floatArrayOf(-0.5f, 0.5f, -0.5f, 0.5f),
            RecordingLogic.cropNdc(RecordingLogic.Region(270, 600, 810, 1800), 1080, 2400),
            0.0001f,
        )
    }

    @Test
    fun dateinameDerSerie() {
        val a = RecordingLogic.burstName(Date(0), 3, 10)
        assertTrue(a, Regex("Orbitly_\\d{8}_\\d{6}_03von10\\.png").matches(a))
        val b = RecordingLogic.burstName(Date(0), 3, 100)
        assertTrue(b, Regex("Orbitly_\\d{8}_\\d{6}_003von100\\.png").matches(b))
    }

    @Test
    fun starthinweisNenntDenWegDerWirklichGeht() {
        assertTrue(RecordingLogic.startHint(true).contains("„Aufnahme stoppen“"))
        val ohne = RecordingLogic.startHint(false)
        assertTrue(ohne.contains("Einstellungen"))
        assertFalse(ohne.contains("Statusleiste"))
        assertFalse(RecordingLogic.savedText("Aufnahme", false).contains("Benachrichtigung"))
    }

    @Test
    fun tonPlan() {
        assertEquals(RecordingLogic.AudioPlan.NONE, RecordingLogic.audioPlan(false, true))
        assertEquals(RecordingLogic.AudioPlan.NONE, RecordingLogic.audioPlan(false, false))
        assertEquals(RecordingLogic.AudioPlan.MIC, RecordingLogic.audioPlan(true, true))
        assertEquals(RecordingLogic.AudioPlan.MIC_DENIED, RecordingLogic.audioPlan(true, false))
    }
}
