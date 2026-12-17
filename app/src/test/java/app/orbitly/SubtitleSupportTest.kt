package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleSupportTest {
    @Test fun srt() {
        val c = SubtitleSupport.parse("1\r\n00:00:01,500 --> 00:00:03,000\r\n<i>Hallo</i>\r\nWelt\r\n\r\n2\r\n00:01:00,000 --> 00:01:02,250\r\nZwei\r\n", "srt")
        assertEquals(2, c.size)
        assertEquals(SubtitleCue(1500, 3000, "Hallo\nWelt"), c[0])
        assertEquals(60_000L, c[1].startMs)
    }
    @Test fun vtt() {
        val c = SubtitleSupport.parse("WEBVTT\n\n00:01.000 --> 00:02.500 align:start\nText\n", "vtt")
        assertEquals(listOf(SubtitleCue(1000, 2500, "Text")), c)
    }
    @Test fun ass() {
        val s = "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n" +
            "Dialogue: 0,0:00:01.50,0:00:03.00,Default,,0,0,0,,{\\an8}Hallo\\NWelt, ok\n"
        assertEquals(listOf(SubtitleCue(1500, 3000, "Hallo\nWelt, ok")), SubtitleSupport.parse(s, "ass"))
    }
    @Test fun time() {
        assertEquals(3_723_004L, SubtitleSupport.parseTime("1:02:03,004"))
        assertNull(SubtitleSupport.parseTime("xx"))
    }
    @Test fun shiftAndSrt() {
        val c = listOf(SubtitleCue(500, 1000, "a"), SubtitleCue(2000, 3000, "b"))
        val s = SubtitleSupport.shift(c, -1500)
        assertEquals(listOf(SubtitleCue(500, 1500, "b")), s)
        assertEquals(listOf(SubtitleCue(2000, 2500, "a"), SubtitleCue(3500, 4500, "b")), SubtitleSupport.shift(c, 1500))
        assertEquals("1\n00:00:00,500 --> 00:00:01,500\nb\n", SubtitleSupport.toSrt(s))
        assertEquals(c, SubtitleSupport.parseSrt(SubtitleSupport.toSrt(c)))
    }
    @Test fun matching() {
        val r = SubtitleSupport.matchFor("Film.mkv", listOf("film.de.srt", "Film.srt", "Film2.srt", "Film.txt", "x.ass"))
        assertEquals(listOf("Film.srt", "film.de.srt"), r.map { it.name })
        assertEquals("de", r[1].language)
    }
}
