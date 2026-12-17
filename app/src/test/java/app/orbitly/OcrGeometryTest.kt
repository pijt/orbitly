package app.orbitly

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OcrGeometryTest {
    @Test
    fun kleineAusschnitteWerdenVerdoppelt() {
        assertEquals(2, OcrGeometry.upscaleFactor(100, 400))
        assertEquals(2, OcrGeometry.upscaleFactor(400, 159))
        assertEquals(1, OcrGeometry.upscaleFactor(160, 160))
        assertEquals(1, OcrGeometry.upscaleFactor(0, 0))
    }

    @Test
    fun skalierungAusEchterBildUndFenstergroesse() {
        assertEquals(2f, OcrGeometry.scale(2160, 1080), 0.0001f)
        assertEquals(1f, OcrGeometry.scale(1080, 0), 0.0001f)
    }

    @Test
    fun ausschnittWirdAufBildBegrenztUndSkaliert() {
        // Bild 2000x4000, Fenster 1000x2000 -> Faktor 2
        assertArrayEquals(intArrayOf(200, 400, 600, 800), OcrGeometry.cropBounds(100, 200, 300, 400, 2000, 4000, 1000, 2000))
        assertArrayEquals(intArrayOf(1999, 3999, 2000, 4000), OcrGeometry.cropBounds(5000, 9000, 6000, 9500, 2000, 4000, 1000, 2000))
    }

    @Test
    fun leeresBildGibtNull() {
        assertNull(OcrGeometry.cropBounds(0, 0, 10, 10, 0, 0, 100, 100))
    }
}
