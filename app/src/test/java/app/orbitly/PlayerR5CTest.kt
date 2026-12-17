package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerR5CTest {
    @Test fun festeFormateHabenVerhaeltnis() {
        assertEquals(16f / 9f, AspectMode.R16_9.ratio!!, 0.0001f)
        assertEquals(4f / 3f, AspectMode.R4_3.ratio!!, 0.0001f)
        assertEquals(21f / 9f, AspectMode.R21_9.ratio!!, 0.0001f)
        assertNull(AspectMode.FIT.ratio)
        assertNull(AspectMode.ORIGINAL.ratio)
    }

    @Test fun durchlaufEndetBeiOriginalUndKehrtZurueck() {
        assertEquals(AspectMode.R16_9, AspectMode.STRETCH.next())
        assertEquals(AspectMode.ORIGINAL, AspectMode.R21_9.next())
        assertEquals(AspectMode.FIT, AspectMode.ORIGINAL.next())
    }

    @Test fun randzoneBlockiertGesten() {
        val g = PlayerGestureMath
        assertTrue(g.inEdgeGuard(5f, 500f, 1000f, 800f, 24f))
        assertTrue(g.inEdgeGuard(500f, 790f, 1000f, 800f, 24f))
        assertTrue(g.inEdgeGuard(990f, 400f, 1000f, 800f, 24f))
        assertFalse(g.inEdgeGuard(500f, 400f, 1000f, 800f, 24f))
        assertFalse(g.inEdgeGuard(0f, 0f, 1000f, 800f, 0f))
    }

    @Test fun infoZeilen() {
        val l = PlayerHudLogic.infoLines(
            "video/avc", 1920, 1080, 29.97f, 4_500_000,
            "audio/mp4a-latm", 2, 48000, 128_000, 65_000,
        )
        val m = l.toMap()
        assertEquals("01:05", m["Dauer"])
        assertEquals("AVC", m["Video-Codec"])
        assertEquals("1920 × 1080", m["Auflösung"])
        assertEquals("4500 kbit/s", m["Video-Bitrate"])
        assertEquals("MP4A-LATM", m["Audio-Codec"])
        assertEquals("2", m["Kanäle"])
        assertEquals("48000 Hz", m["Abtastrate"])
        assertEquals("128 kbit/s", m["Audio-Bitrate"])
        assertTrue(m["Bildrate"]!!.endsWith(" fps"))
    }

    @Test fun infoLeerLiefertKeineZeilen() {
        assertTrue(PlayerHudLogic.infoLines(null, -1, -1, -1f, -1, null, -1, -1, -1, 0).isEmpty())
    }
}
