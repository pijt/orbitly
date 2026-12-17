package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files

class HlsDownloadTest {
    private val base = "https://example.org/v/index.m3u8?token=1"

    private fun media(extra: String = "", end: Boolean = true) = buildString {
        append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n")
        append(extra)
        append("#EXTINF:4,\nseg0.ts\n#EXTINF:4,\n/abs/seg1.ts\n#EXTINF:4,\nhttps://cdn.example.net/seg2.ts?x=1\n")
        if (end) append("#EXT-X-ENDLIST\n")
    }

    private fun ctx() = JobContext(1, { }, { false }, { System.currentTimeMillis() })

    private fun tmpDir(): File = Files.createTempDirectory("hls").toFile().also { it.deleteOnExit() }

    private fun spec(dir: File, name: String = "index.m3u8") = DownloadSpec("https://example.org/v/index.m3u8", dir, name)

    @Test
    fun erkenntHlsAdressen() {
        assertTrue(HlsPlaylist.isHlsUrl("https://a/b/c.M3U8?x=1"))
        assertTrue(HlsPlaylist.isHlsUrl("https://a/b/c.m3u8#t"))
        assertFalse(HlsPlaylist.isHlsUrl("https://a/b/c.mp4?u=x.m3u8"))
    }

    @Test
    fun loestRelativeAdressenAuf() {
        assertEquals("https://example.org/v/seg0.ts", HlsPlaylist.resolve(base, "seg0.ts"))
        assertEquals("https://example.org/abs/seg1.ts", HlsPlaylist.resolve(base, "/abs/seg1.ts"))
        assertEquals("https://cdn.example.net/s.ts", HlsPlaylist.resolve(base, "https://cdn.example.net/s.ts"))
        assertNull(HlsPlaylist.resolve(base, "  "))
    }

    @Test
    fun parstMedienPlaylist() {
        val p = HlsPlaylist.parse(media(), base) as HlsParsed.Media
        assertEquals(3, p.segments.size)
        assertEquals("https://example.org/v/seg0.ts", p.segments[0].url)
        assertNull(p.encryptedMethod)
        assertTrue(p.ended)
        assertNull(p.initUrl)
    }

    @Test
    fun parstMasterUndWaehltHoechsteBandbreite() {
        val text = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360\nlow.m3u8\n" +
            "#EXT-X-STREAM-INF:PROGRAM-ID=1,BANDWIDTH=2400000\nhigh/index.m3u8\n"
        val m = HlsPlaylist.parse(text, base) as HlsParsed.Master
        assertEquals(2, m.variants.size)
        assertEquals("https://example.org/v/high/index.m3u8", HlsPlaylist.best(m.variants)?.url)
    }

    @Test
    fun erkenntVerschluesselungKeyUndMap() {
        val enc = HlsPlaylist.parse(media("#EXT-X-KEY:METHOD=AES-128,URI=\"k.key\"\n"), base) as HlsParsed.Media
        assertEquals("AES-128", enc.encryptedMethod)
        val none = HlsPlaylist.parse(media("#EXT-X-KEY:METHOD=NONE\n"), base) as HlsParsed.Media
        assertNull(none.encryptedMethod)
        val map = HlsPlaylist.parse(media("#EXT-X-MAP:URI=\"init.mp4\"\n"), base) as HlsParsed.Media
        assertEquals("https://example.org/v/init.mp4", map.initUrl)
    }

    @Test
    fun ungueltigeListe() {
        assertTrue(HlsPlaylist.parse("<html>", base) is HlsParsed.Invalid)
        assertTrue(HlsPlaylist.parse("#EXTM3U\n", base) is HlsParsed.Invalid)
    }

    @Test
    fun ausgabeName() {
        assertEquals("film.ts", HlsPlaylist.outputName("film.m3u8", false))
        assertEquals("film.mp4", HlsPlaylist.outputName("film.m3u8.bin", true))
        assertEquals("stream.ts", HlsPlaylist.outputName(".m3u8", false))
        assertEquals("clip.ts", HlsPlaylist.outputName("clip", false))
    }

    private fun source(map: Map<String, String>, failFirst: Set<String> = emptySet()): HlsSource {
        val tried = HashSet<String>()
        return HlsSource { url ->
            if (url in failFirst && tried.add(url)) throw IOException("kurz weg")
            val body = map[url] ?: throw IOException("404 $url")
            ByteArrayInputStream(body.toByteArray())
        }
    }

    private val segs = mapOf(
        "https://example.org/v/index.m3u8" to media(),
        "https://example.org/v/seg0.ts" to "AAA",
        "https://example.org/abs/seg1.ts" to "BB",
        "https://cdn.example.net/seg2.ts?x=1" to "C",
    )

    @Test
    fun fuegtSegmenteZusammen() {
        val dir = tmpDir()
        val out = HlsJobs.execute(spec(dir), ctx(), source(segs))
        assertFalse(out.failed)
        val f = File(out.payload as String)
        assertEquals("index.ts", f.name)
        assertEquals("AAABBC", f.readText())
        assertFalse(File(dir, "index.ts.part").exists())
    }

    @Test
    fun wiederholtKurzenSegmentFehler() {
        val dir = tmpDir()
        val out = HlsJobs.execute(spec(dir), ctx(), source(segs, failFirst = setOf("https://example.org/abs/seg1.ts")))
        assertFalse(out.failed)
        assertEquals("AAABBC", File(out.payload as String).readText())
    }

    @Test
    fun fehlendesSegmentBrichtAbUndRaeumtAuf() {
        val dir = tmpDir()
        val out = HlsJobs.execute(spec(dir), ctx(), source(segs - "https://cdn.example.net/seg2.ts?x=1"))
        assertTrue(out.failed)
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test
    fun masterWirdAufBesteStufeAufgeloest() {
        val dir = tmpDir()
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nlow.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=9\nhigh/p.m3u8\n"
        val map = mapOf(
            "https://example.org/v/index.m3u8" to master,
            "https://example.org/v/high/p.m3u8" to "#EXTM3U\n#EXTINF:1,\ns.ts\n#EXT-X-ENDLIST\n",
            "https://example.org/v/high/s.ts" to "XYZ",
        )
        val out = HlsJobs.execute(spec(dir), ctx(), source(map))
        assertFalse(out.failed)
        assertEquals("XYZ", File(out.payload as String).readText())
    }

    @Test
    fun fmp4MitInitSegmentWirdMp4() {
        val dir = tmpDir()
        val map = mapOf(
            "https://example.org/v/index.m3u8" to "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:1,\ns.m4s\n#EXT-X-ENDLIST\n",
            "https://example.org/v/init.mp4" to "I",
            "https://example.org/v/s.m4s" to "S",
        )
        val out = HlsJobs.execute(spec(dir), ctx(), source(map))
        val f = File(out.payload as String)
        assertEquals("index.mp4", f.name)
        assertEquals("IS", f.readText())
    }

    @Test
    fun verschluesselterStreamGibtKlareMeldung() {
        val dir = tmpDir()
        val map = segs + ("https://example.org/v/index.m3u8" to media("#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n"))
        val out = HlsJobs.execute(spec(dir), ctx(), source(map))
        assertTrue(out.failed)
        assertEquals("Dieser Stream ist verschlüsselt (AES-128) und kann nicht heruntergeladen werden.", out.message)
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test
    fun liveStreamUndByteRangeWerdenAbgelehnt() {
        val live = HlsJobs.execute(spec(tmpDir()), ctx(), source(segs + ("https://example.org/v/index.m3u8" to media(end = false))))
        assertEquals(HlsPlaylist.MSG_LIVE, live.message)
        val br = HlsJobs.execute(spec(tmpDir()), ctx(), source(segs + ("https://example.org/v/index.m3u8" to media("#EXT-X-BYTERANGE:10@0\n"))))
        assertEquals(HlsPlaylist.MSG_BYTERANGE, br.message)
    }

    @Test
    fun abbruchLoeschtTeildatei() {
        val dir = tmpDir()
        var calls = 0
        val c = JobContext(1, { }, { ++calls > 3 }, { 0L })
        try {
            HlsJobs.execute(spec(dir), c, source(segs))
            assertTrue("sollte abbrechen", false)
        } catch (e: kotlinx.coroutines.CancellationException) {
            assertNotNull(e)
        }
        assertEquals(0, dir.listFiles()!!.size)
    }
}
