package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleCharsetTest {
    @Test fun utf8Bom() {
        val b = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Grüße".toByteArray(Charsets.UTF_8)
        assertEquals("Grüße", SubtitleSupport.decode(b))
    }
    @Test fun utf16Bom() {
        val le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "Äb".toByteArray(Charsets.UTF_16LE)
        val be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "Äb".toByteArray(Charsets.UTF_16BE)
        assertEquals("Äb", SubtitleSupport.decode(le))
        assertEquals("Äb", SubtitleSupport.decode(be))
    }
    @Test fun fallback1252() {
        val b = "Müller – ok".toByteArray(java.nio.charset.Charset.forName("windows-1252"))
        assertEquals("Müller – ok", SubtitleSupport.decode(b))
        assertEquals("Mller", SubtitleSupport.decode("Mller".toByteArray()))
    }
    @Test fun explicitChoice() {
        val b = "é".toByteArray(Charsets.ISO_8859_1)
        assertEquals("é", SubtitleSupport.decode(b, "ISO-8859-1"))
    }
    @Test fun assMarkup() {
        assertEquals("<i>a</i> b", SubtitleSupport.assToMarkup("{\\i1}a{\\i0} b"))
        assertEquals("<b>x</b>", SubtitleSupport.assToMarkup("{\\b1}x"))
        assertEquals("<font color=\"#FF0000\">r</font>", SubtitleSupport.assToMarkup("{\\c&H0000FF&}r"))
        assertEquals("a\nb", SubtitleSupport.assToMarkup("a\\Nb"))
        assertEquals("vor", SubtitleSupport.assToMarkup("{\\p1}m 0 0 l 10 10{\\p0}vor"))
        assertEquals("", SubtitleSupport.assToMarkup("{\\pos(1,2)\\blur3}"))
    }
    @Test fun assCommentAndDrawing() {
        val s = "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n" +
            "Comment: 0,0:00:01.00,0:00:02.00,D,,0,0,0,,weg\n" +
            "Dialogue: 0,0:00:03.00,0:00:04.00,D,,0,0,0,,{\\p1}m 0 0 l 1 1\n" +
            "Dialogue: 0,0:00:05.00,0:00:06.00,D,,0,0,0,,{\\i1}ja"
        assertEquals(listOf(SubtitleCue(5000, 6000, "<i>ja</i>")), SubtitleSupport.parseAss(s))
    }
    @Test fun samiAndMicroDvd() {
        val smi = "<SAMI><BODY><SYNC Start=1000><P Class=X>Hallo<br>Welt<SYNC Start=2000><P>&nbsp;</BODY></SAMI>"
        assertEquals(listOf(SubtitleCue(1000, 2000, "Hallo\nWelt")), SubtitleSupport.parse(smi, "smi"))
        val sub = "{1}{1}25\n{25}{50}Eins|Zwei"
        assertEquals(listOf(SubtitleCue(1000, 2000, "Eins\nZwei")), SubtitleSupport.parse(sub, "sub"))
        assertTrue("sub" in SubtitleSupport.EXTENSIONS && "smi" in SubtitleSupport.EXTENSIONS)
    }
    @Test fun offsetStep() {
        assertEquals(-500L, SubtitleSupport.stepOffset(0, -1, 500))
        assertEquals(50L, SubtitleSupport.stepOffset(0, 1, 50))
    }
}
