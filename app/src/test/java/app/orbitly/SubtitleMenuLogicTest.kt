package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleMenuLogicTest {
    private val oldLocale = java.util.Locale.getDefault()

    @org.junit.Before fun deutsch() { java.util.Locale.setDefault(java.util.Locale.GERMAN) }

    @org.junit.After fun zurueck() { java.util.Locale.setDefault(oldLocale) }

    @Test fun offsetFormat() {
        assertEquals("0 s", SubtitleSupport.formatOffset(0))
        assertEquals("+0,5 s", SubtitleSupport.formatOffset(500))
        assertEquals("−1,25 s", SubtitleSupport.formatOffset(-1250))
        assertEquals("+2 s", SubtitleSupport.formatOffset(2000))
    }
    @Test fun steps() {
        assertEquals(300L, SubtitleSupport.stepOffset(200, 1))
        assertEquals(-100L, SubtitleSupport.stepOffset(0, -1))
        assertEquals(0.15f, SubtitleSupport.stepSize(0.149f, 5), 0.0001f)
        assertEquals(0.02f, SubtitleSupport.stepSize(0.021f, -5), 0.0001f)
        assertEquals(0.0583f, SubtitleSupport.stepSize(0.0533f, 1), 0.0001f)
    }
    @Test fun codecs() {
        assertEquals("AC-3", SubtitleSupport.codecLabel("audio/ac3"))
        assertEquals("E-AC-3", SubtitleSupport.codecLabel("audio/eac3"))
        assertEquals("AAC", SubtitleSupport.codecLabel("audio/mp4a-latm"))
        assertEquals("SRT", SubtitleSupport.codecLabel("application/x-subrip"))
        assertEquals("PGS", SubtitleSupport.codecLabel("application/pgs"))
        assertNull(SubtitleSupport.codecLabel("foo/bar"))
        assertNull(SubtitleSupport.codecLabel(null))
    }
    @Test fun channels() {
        assertEquals("Stereo", SubtitleSupport.channelLabel(2))
        assertEquals("5.1", SubtitleSupport.channelLabel(6))
        assertNull(SubtitleSupport.channelLabel(-1))
    }
    @Test fun labels() {
        assertEquals("Deutsch · AC-3 · 5.1", SubtitleSupport.trackLabel(null, "de", "AC-3", 6, 1))
        assertEquals("Spur 3", SubtitleSupport.trackLabel(null, "und", null, -1, 3))
        assertEquals("Kommentar · AAC · Stereo", SubtitleSupport.trackLabel("Kommentar", null, "AAC", 2, 1))
        assertEquals("Deutsch (SDH) · SRT", SubtitleSupport.trackLabel("SDH", "de", "SRT", -1, 1))
        assertNull(SubtitleSupport.languageName(null))
    }
}
