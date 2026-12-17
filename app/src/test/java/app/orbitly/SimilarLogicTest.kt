package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarLogicTest {
    /** Fester Zufallsstrom (keine Abhängigkeit von java.util.Random-Details). */
    private class Lcg(var x: Long) {
        fun next(): Int {
            x = (x * 1103515245L + 12345L) and 0x7fffffffL
            return (x shr 8).toInt()
        }
        fun bits64(): Long {
            var v = 0L
            for (i in 0 until 4) v = (v shl 16) or (next() and 0xFFFF).toLong()
            return v
        }
    }

    /** Bild aus 10x10-Blöcken mit Zufallsgrau: [bw] x [bh] Blöcke, jeder Block [cell] x [cell] Pixel. */
    private fun blockImage(seed: Long, bw: Int, bh: Int, cell: Int): Triple<IntArray, Int, Int> {
        val r = Lcg(seed)
        val vals = IntArray(bw * bh) { r.next() % 256 }
        val w = bw * cell
        val h = bh * cell
        val px = IntArray(w * h) { vals[(it / w / cell) * bw + (it % w) / cell] }
        return Triple(px, w, h)
    }

    private fun hashOf(t: Triple<IntArray, Int, Int>) = ImageHash.hash(t.first, t.second, t.third)

    @Test fun maxDistanceUndProzent() {
        assertEquals(0, ImageHash.maxDistance(100))
        assertEquals(6, ImageHash.maxDistance(90))
        assertEquals(9, ImageHash.maxDistance(85))
        assertEquals(19, ImageHash.maxDistance(70))
        assertEquals(100, ImageHash.percentOf(0))
        assertEquals(90, ImageHash.percentOf(6))
        for (p in 50..100) for (d in 0..64) {
            assertEquals("p=$p d=$d", d <= ImageHash.maxDistance(p), ImageHash.percentOf(d) >= p)
        }
    }

    @Test fun gleichesBildSkaliertIstAehnlich() {
        val small = blockImage(7, 30, 24, 2)
        val big = blockImage(7, 30, 24, 6)
        val a = hashOf(small)
        val b = hashOf(big)
        assertTrue("Abstand ${ImageHash.hamming(a, b)}", ImageHash.hamming(a, b) <= ImageHash.maxDistance(90))
    }

    @Test fun leichtVeraendertesBildIstAehnlich() {
        val (px, w, h) = blockImage(11, 30, 24, 3)
        val changed = IntArray(px.size) { (px[it] + (it % 5) - 2).coerceIn(0, 255) }
        val d = ImageHash.hamming(ImageHash.hash(px, w, h), ImageHash.hash(changed, w, h))
        assertTrue("Abstand $d", d <= ImageHash.maxDistance(90))
    }

    @Test fun unterschiedlicheBilderSindNichtAehnlich() {
        val d = ImageHash.hamming(hashOf(blockImage(1, 30, 24, 3)), hashOf(blockImage(2, 30, 24, 3)))
        assertTrue("Abstand $d", d > ImageHash.maxDistance(70))
    }

    @Test fun einfarbigesBildHatKeineVideoKennung() {
        assertNull(VideoHash.frameHash(IntArray(72) { 40 }))
        assertNotNull(VideoHash.frameHash(IntArray(72) { (it * 3) % 200 }))
    }

    @Test fun mehrfachIndexFindetGenauWieBlindsuche() {
        val r = Lcg(99)
        val list = ArrayList<Long>()
        repeat(150) { list += r.bits64() }
        // nahe Kopien mit 0..12 gekippten Bits
        for (i in 0 until 60) {
            var h = list[i]
            repeat(i % 13) { h = h xor (1L shl (r.next() % 64)) }
            list += h
        }
        val hashes = list.toLongArray()
        for (p in intArrayOf(100, 95, 90, 85, 80, 75, 70)) {
            val maxD = ImageHash.maxDistance(p)
            val fast = ImageHash.similarPairs(hashes, maxD).map { it.a to it.b }
            val brute = ArrayList<Pair<Int, Int>>()
            for (i in hashes.indices) for (j in i + 1 until hashes.size) {
                if (ImageHash.hamming(hashes[i], hashes[j]) <= maxD) brute += i to j
            }
            assertEquals("Doppelte bei $p", fast.size, fast.toSet().size)
            assertEquals("p=$p", brute.toSet(), fast.toSet())
        }
    }

    @Test fun abbruchLiefertTeilliste() {
        val hashes = LongArray(500) { it.toLong() * 7919L }
        val r = ImageHash.similarPairs(hashes, 6) { true }
        assertTrue(r.size <= 500 * 499 / 2)
    }

    @Test fun unionFindKetteUndGruppenwert() {
        // 0-1 (95), 1-2 (92); Paar 0-2 liegt bei 88
        val edges = listOf(SimilarGrouping.Edge(0, 1, 95), SimilarGrouping.Edge(1, 2, 92))
        val pp: (Int, Int) -> Int? = { a, b -> if (a == 0 && b == 2) 88 else if (a == 0) 95 else 92 }
        val c = SimilarGrouping.components(5, edges, pp)
        assertEquals(1, c.size)
        assertEquals(listOf(0, 1, 2), c[0].members.sorted())
        assertEquals(88, c[0].percent)
        assertEquals(92, SimilarGrouping.components(5, edges)[0].percent)
    }

    @Test fun festePositionen() {
        val p = VideoHash.fixedPositionsMs(100_000)
        assertEquals(listOf(1000L, 25_000L, 50_000L, 75_000L, 99_000L), p.toList())
        assertEquals(5, VideoHash.fixedPositionsMs(500).size)
        assertEquals(0, VideoHash.fixedPositionsMs(0).size)
    }

    @Test fun minutenPositionen() {
        assertEquals(listOf(0L), VideoHash.minutePositionsMs(60_000).toList())
        assertEquals(listOf(0L, 60_000L), VideoHash.minutePositionsMs(60_001).toList())
        assertEquals(60, VideoHash.minutePositionsMs(5 * 3600_000L).size)
    }

    private fun frames(seed: Long, n: Int): List<Long?> {
        val r = Lcg(seed)
        return List(n) { r.bits64() }
    }

    @Test fun gleicheStellenVergleich() {
        val a = frames(5, 5)
        assertEquals(100, VideoHash.aligned(a, a))
        val b = a.toMutableList().also { it[0] = it[0]!!.inv(); it[1] = it[1]!!.inv() }
        assertEquals(60, VideoHash.aligned(a, b))
        assertTrue((VideoHash.aligned(a, frames(6, 5)) ?: 0) <= 20)
        assertNull(VideoHash.aligned(listOf(null, null, 1L), listOf(null, null, 1L)))
    }

    @Test fun teilfolgeMitVersatz() {
        val long = frames(21, 12)
        val clip = long.subList(4, 8)
        val s = VideoHash.slide(clip, long)
        assertNotNull(s)
        assertEquals(100, s!!.percent)
        assertEquals(4, s.offsetIndex)
        // Reihenfolge der Argumente egal
        assertEquals(4, VideoHash.slide(long, clip)!!.offsetIndex)
        // fremdes Video: kein guter Treffer
        assertTrue((VideoHash.slide(frames(22, 4), long)?.percent ?: 0) <= 25)
        // leicht gestörter Ausschnitt: 3 von 4 Bildern passen
        val noisy = clip.toMutableList().also { it[2] = it[2]!!.inv() }
        assertEquals(75, VideoHash.slide(noisy, long)!!.percent)
    }

    @Test fun namensaehnlichkeit() {
        assertEquals(100, DuplicateFinderLogic.nameSimilarity("Song (1).mp3", "song.MP3"))
        assertEquals("a b", DuplicateFinderLogic.looseText("A_b - "))
        assertTrue(DuplicateFinderLogic.nameSimilarity("Hello World.mp3", "Hello Wordl.mp3") >= 80)
        assertTrue(DuplicateFinderLogic.nameSimilarity("alpha.mp3", "zzzzzz.mp3") < 30)
        assertEquals(0, DuplicateFinderLogic.nameSimilarity("", "x.mp3"))
    }

    @Test fun musikRegeln() {
        val a = AudioMeta("/m/a.mp3", "Wonderwall", "Oasis", 258_000)
        val b = AudioMeta("/m/zzz.mp3", "wonderwall!", "OASIS", 300_000)
        assertEquals(100, AudioMatch.pairPercent(a, b, 2))
        val c = AudioMeta("/m/Track 01.mp3", null, null, 200_000)
        val d = AudioMeta("/m/Track 01 (1).mp3", null, null, 201_500)
        assertEquals(100, AudioMatch.pairPercent(c, d, 2))
        assertEquals(0, AudioMatch.pairPercent(c, d, 1))
        val e = AudioMeta("/m/other.mp3", null, null, 200_500)
        assertEquals(0, AudioMatch.pairPercent(c, e, 2))
        val edges = AudioMatch.edges(listOf(a, b, c, d, e), 2)
        assertEquals(setOf(0 to 1, 2 to 3), edges.map { it.a to it.b }.toSet())
        val g = SimilarGrouping.components(5, edges)
        assertEquals(2, g.size)
    }

    @Test fun artNachEndung() {
        assertEquals(SimilarKind.IMAGE, SimilarKind.of("/a/B.JPG"))
        assertEquals(SimilarKind.VIDEO, SimilarKind.of("/a/b.mkv"))
        assertEquals(SimilarKind.AUDIO, SimilarKind.of("/a/b.flac"))
        assertNull(SimilarKind.of("/a/b.txt"))
        assertNull(SimilarKind.of("/a/noext"))
    }

    @Test fun musikReferenzWert() {
        val ref = AudioMeta("/m/Track 01.mp3", "Song", "Band", 200_000)
        assertEquals(100, AudioMatch.referenceScore(ref, AudioMeta("/x/q.mp3", "song", "BAND", 1)))
        assertEquals(80, AudioMatch.referenceScore(ref, AudioMeta("/x/q.mp3", "Song", "Andere", 1)))
        assertEquals(60, AudioMatch.referenceScore(ref, AudioMeta("/x/Track 01 (1).mp3", null, null, 201_000)))
        assertEquals(0, AudioMatch.referenceScore(ref, AudioMeta("/x/Track 01 (1).mp3", null, null, 203_000)))
        assertEquals(0, AudioMatch.referenceScore(ref, AudioMeta("/x/zzz.mp3", "Anderes", "Band", 200_000)))
        assertEquals(0, AudioMatch.referenceScore(AudioMeta("/m/a.mp3", null, null, null), AudioMeta("/m/a.mp3", null, null, null)))
    }
}
