package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test

class OpenTypeTest {
    @Test fun mimeHatVorrang() {
        assertEquals(OpenType.Kind.VIDEO, OpenType.classify("video/mp4", "x.bin"))
        assertEquals(OpenType.Kind.PDF, OpenType.classify("application/pdf", "x"))
    }
    @Test fun endungWennMimeUnbestimmt() {
        assertEquals(OpenType.Kind.AUDIO, OpenType.classify("*/*", "Lied.FLAC"))
        assertEquals(OpenType.Kind.TEXT, OpenType.classify(null, "a.kt"))
        assertEquals(OpenType.Kind.IMAGE, OpenType.classify("", "a.webp"))
        assertEquals(OpenType.Kind.OTHER, OpenType.classify(null, "a.apk"))
    }
    @Test fun internNurBekannte() {
        assertEquals(false, OpenType.opensInternally(OpenType.Kind.OTHER))
        assertEquals(true, OpenType.opensInternally(OpenType.Kind.PDF))
    }
    @Test fun standardSchluessel() {
        assertEquals("ext_mkv", OpenType.defaultKey("video/x-matroska", "a.MKV"))
        assertEquals("mime_video", OpenType.defaultKey("video/mp4", "a"))
        assertEquals("mime_other", OpenType.defaultKey("*/*", ""))
    }
}
