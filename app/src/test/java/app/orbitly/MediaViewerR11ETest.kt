package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaViewerR11ETest {
    // --- Schnittmarken ---
    @Test
    fun startMarkeBleibtVorDemEnde() {
        val r = EditorLogic.withStart(0f..10_000f, 9_900L, 10_000L)
        assertEquals(9_500f, r.start, 0.01f)
        assertEquals(10_000f, r.endInclusive, 0.01f)
        assertEquals(2_000f, EditorLogic.withStart(0f..10_000f, 2_000L, 10_000L).start, 0.01f)
        assertEquals(0f, EditorLogic.withStart(0f..10_000f, -5L, 10_000L).start, 0.01f)
    }

    @Test
    fun endMarkeBleibtNachDemStartUndInDerDauer() {
        val r = EditorLogic.withEnd(2_000f..10_000f, 1_000L, 10_000L)
        assertEquals(2_500f, r.endInclusive, 0.01f)
        assertEquals(10_000f, EditorLogic.withEnd(2_000f..10_000f, 99_000L, 10_000L).endInclusive, 0.01f)
        assertEquals(2_000f, EditorLogic.withEnd(2_000f..10_000f, 5_000L, 10_000L).start, 0.01f)
    }

    // --- Zielgröße / Qualität ---
    @Test
    fun zielgroesseErgibtBitrate() {
        // 25 MB in 100 s, mit Ton: 25*1048576*8/1000/100 = 2097,152 kbit/s gesamt, minus 128 = ~1969 -> 1950
        assertEquals(1950, TargetSizeLogic.kbpsForTarget(TargetSizeLogic.mbToBytes(25), 100f, mute = false))
        // ohne Ton bleibt mehr: 2097 -> 2100
        assertEquals(2100, TargetSizeLogic.kbpsForTarget(TargetSizeLogic.mbToBytes(25), 100f, mute = true))
    }

    @Test
    fun zielgroesseWirdBegrenzt() {
        assertEquals(TargetSizeLogic.MIN_KBPS, TargetSizeLogic.kbpsForTarget(TargetSizeLogic.mbToBytes(8), 3_600f, false))
        assertFalse(TargetSizeLogic.reachable(TargetSizeLogic.mbToBytes(8), 3_600f, false))
        assertTrue(TargetSizeLogic.reachable(TargetSizeLogic.mbToBytes(100), 60f, false))
        assertEquals(TargetSizeLogic.MAX_KBPS, TargetSizeLogic.kbpsForTarget(TargetSizeLogic.mbToBytes(100), 5f, false))
        assertEquals(TargetSizeLogic.MIN_KBPS, TargetSizeLogic.kbpsForTarget(1L, 0f, false))
    }

    @Test
    fun qualitaetsstufen() {
        assertEquals(4000, TargetSizeLogic.qualityKbps(4000, TargetSizeLogic.Quality.HIGH))
        assertEquals(2400, TargetSizeLogic.qualityKbps(4000, TargetSizeLogic.Quality.MEDIUM))
        assertEquals(1400, TargetSizeLogic.qualityKbps(4000, TargetSizeLogic.Quality.LOW))
        assertEquals(TargetSizeLogic.MIN_KBPS, TargetSizeLogic.qualityKbps(300, TargetSizeLogic.Quality.LOW))
    }

    // --- Warteschlange (nur Zählung/Text) ---
    private fun state(current: Int, vararg st: JobState?) =
        MediaQueueState(st.mapIndexed { i, s -> QueueItem("f$i", s) }, current, 0L)

    @Test
    fun warteschlangeText() {
        assertEquals("Datei 2 von 3", MediaQueueLogic.summary(state(1, JobState.DONE, JobState.RUNNING, null)))
        assertEquals(
            "1 von 3 fertig, 1 fehlgeschlagen, 1 abgebrochen",
            MediaQueueLogic.summary(state(-1, JobState.DONE, JobState.FAILED, JobState.CANCELLED)),
        )
        assertEquals("3 von 3 fertig", MediaQueueLogic.summary(state(-1, JobState.DONE, JobState.DONE, JobState.DONE)))
    }

    @Test
    fun warteschlangeFortschritt() {
        assertEquals(0.5f, MediaQueueLogic.fraction(state(1, JobState.DONE, JobState.RUNNING), 0f), 0.001f)
        assertEquals(0.75f, MediaQueueLogic.fraction(state(1, JobState.DONE, JobState.RUNNING), 0.5f), 0.001f)
        assertEquals(1f, MediaQueueLogic.fraction(state(-1, JobState.DONE), 0f), 0.001f)
        assertEquals(0f, MediaQueueLogic.fraction(MediaQueueState(emptyList(), 0, 0L), 0.5f), 0.001f)
    }

    // --- Diashow-Intervall ---
    @Test
    fun diashowIntervallSchaltetDurchMitUmbruch() {
        assertEquals(5, SlideshowLogic.nextInterval(3))
        assertEquals(2, SlideshowLogic.nextInterval(30))
        assertEquals(3, SlideshowLogic.nextInterval(7))
    }

    // --- Bildinfo ---
    @Test
    fun exifDatumUndBelichtung() {
        assertEquals("17.05.2024 14:03:22", ImageInfoLogic.formatDate("2024:05:17 14:03:22"))
        assertEquals("kein Datum", ImageInfoLogic.formatDate("kein Datum"))
        assertNull(ImageInfoLogic.formatDate(" "))
        assertEquals("1/250 s", ImageInfoLogic.formatExposure(0.004))
        assertEquals("2 s", ImageInfoLogic.formatExposure(2.0))
        assertNull(ImageInfoLogic.formatExposure(0.0))
    }

    @Test
    fun bildinfoZeilenNurMitWerten() {
        val minimal = ImageInfoLogic.lines(ImageInfo("a.jpg", 0L, 0, 0))
        assertEquals(listOf("Name: a.jpg"), minimal)
        val full = ImageInfoLogic.lines(
            ImageInfo("b.jpg", 2_097_152L, 4000, 3000, "Google", "Google Pixel 8", "2024:05:17 14:03:22", "1/250 s", "1.7", "100", "6.9"),
        )
        assertTrue("Größe: 4000 × 3000 Pixel" in full)
        assertTrue(full.any { it.startsWith("Dateigröße: 2,0 MB") })
        assertTrue("Kamera: Google Pixel 8" in full)
        assertTrue("Blende: f/1.7" in full)
        assertTrue("ISO: 100" in full)
        assertTrue("Brennweite: 6.9 mm" in full)
    }
}
