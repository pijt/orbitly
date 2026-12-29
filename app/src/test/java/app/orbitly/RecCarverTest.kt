package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import app.orbitly.RecCarverSamples as S

class RecCarverTest {
    private val block = RecCarver.BLOCK

    /** Alle Formate, die ihr Ende selbst belegen. */
    private val samples: List<Pair<String, ByteArray>> = listOf(
        "jpg" to S.jpeg(), "png" to S.png(), "gif" to S.gif(), "bmp" to S.bmp(), "webp" to S.webp(), "wav" to S.wav(),
        "avi" to S.avi(), "heic" to S.heic(), "mp4" to S.movie("isom"), "mkv" to S.matroska("matroska"),
        "mp3" to S.mp3(), "flac" to S.flac(), "ogg" to S.ogg(), "pdf" to S.pdf(2), "zip" to S.zip("a.txt" to ByteArray(99_999)),
        "docx" to S.office("word"), "7z" to S.sevenZip(), "rar" to S.rar4(), "gz" to S.gzip(), "tar" to S.tar(), "sqlite" to S.sqlite(),
    )

    private fun disk(size: Int, vararg files: Pair<Int, ByteArray>): ByteArray =
        S.noise(size, 80).also { d -> files.forEach { (at, f) -> f.copyInto(d, at) } }

    @Test
    fun alleFormateHintereinander() {
        val parts = ArrayList<Pair<Int, ByteArray>>()
        var at = 0
        for ((_, file) in samples) {
            parts += at to file
            at = (at + file.size + 511) / 512 * 512
        }
        for (short in listOf(false, true)) {
            val sink = recCarve(RecCarverMemory(disk(at, *parts.toTypedArray()), shortReads = short))
            assertEquals(samples.map { it.first }, sink.items.map { it.extension })
            assertEquals(parts.map { RecExtent(it.first.toLong(), it.second.size.toLong()) }, sink.items.map { it.extent() })
            assertTrue(sink.items.all { it.quality == RecQuality.GOOD })
            assertEquals(sink.items.size, sink.items.map { it.id }.toSet().size)
            assertTrue(sink.bad.isEmpty())
        }
    }

    @Test
    fun jedesFormatUeberDieBlockgrenze() {
        for ((ext, file) in samples) {
            // Einmal liegt nur der erste Sektor vor der Grenze, einmal etwa die Hälfte.
            for (before in intArrayOf(512, file.size / 2 / 512 * 512)) {
                val at = block - before
                val sink = recCarve(RecCarverMemory(disk(block + file.size + 4096, at to file)))
                val item = sink.items.single()
                assertEquals(ext, item.extension)
                assertEquals(RecExtent(at.toLong(), file.size.toLong()), item.extent())
                assertEquals(RecQuality.GOOD, item.quality)
            }
        }
    }

    @Test
    fun abgeschnittenAmQuellenende() {
        for ((ext, file) in samples) {
            val cut = file.size * 2 / 3
            val item = recCarve(RecCarverMemory(ByteArray(1024) + file.copyOf(cut))).items.first()
            assertEquals(ext, 1024L, item.extent().offset)
            assertFalse("$ext darf nicht als vollständig gelten", item.quality == RecQuality.GOOD)
            assertTrue(ext, item.extent().offset + item.sizeBytes <= 1024 + cut)
            assertTrue(ext, item.note != null)
        }
    }

    @Test
    fun jederSchnittIstOhneAbsturz() {
        for ((ext, file) in samples) {
            for (cut in (1..700 step 13) + (700..file.size step 997)) {
                for (item in recCarve(RecCarverMemory(file.copyOf(cut))).items) {
                    assertTrue(ext, item.sizeBytes > 0 && item.extent().offset + item.sizeBytes <= cut)
                }
            }
        }
    }

    @Test
    fun beschaedigteDateienSindOhneAbsturz() {
        val random = java.util.Random(81)
        for ((_, file) in samples) {
            repeat(60) {
                val broken = file.copyOf()
                repeat(1 + random.nextInt(6)) {
                    val near = if (random.nextBoolean()) minOf(600, broken.size) else broken.size
                    broken[random.nextInt(near)] = if (random.nextInt(3) == 0) -1 else random.nextInt().toByte()
                }
                for (item in recCarve(RecCarverMemory(broken)).items) {
                    assertTrue(item.sizeBytes > 0 && item.extent().offset + item.sizeBytes <= broken.size)
                }
            }
        }
    }

    @Test
    fun ueberschriebeneDateiVerdecktDieNaechsteNicht() {
        val first = S.jpeg(60_000)
        val second = S.jpeg(20_000, 5)
        val items = recCarve(RecCarverMemory(disk(200_000, 0 to first, 20_480 to second))).items
        assertEquals(listOf(0L, 20_480L), items.map { it.extent().offset })
        assertEquals(RecQuality.PARTIAL, items[0].quality)
        assertEquals(20_480L, items[0].sizeBytes)
        assertEquals(RecQuality.GOOD, items[1].quality)
        assertEquals(second.size.toLong(), items[1].sizeBytes)
    }

    @Test
    fun falschePruefsummeGiltAlsBeschaedigt() {
        val file = S.png(broken = true)
        val item = recCarve(RecCarverMemory(file + S.noise(3000, 82))).items.single()
        assertEquals(RecQuality.PARTIAL, item.quality)
        assertEquals(file.size.toLong(), item.sizeBytes)
    }

    @Test
    fun abgeschnitteneKettenWerdenNurEinmalGemeldet() {
        val tar = S.tar(files = 8)
        assertEquals(1, recCarve(RecCarverMemory(tar.copyOf(30_000))).items.size)
        // Viele Rahmenanfänge fallen zufällig auf Sektorgrenzen.
        val mp3 = S.mp3Frames(2000)
        assertEquals(1, recCarve(RecCarverMemory(mp3 + S.noise(5000, 83))).items.size)
    }

    @Test
    fun mp3AusDerMitteGiltAlsUnvollstaendig() {
        val frames = S.mp3Frames(50)
        val item = recCarve(RecCarverMemory(frames.copyOfRange(417, frames.size) + ByteArray(5000))).items.single()
        assertEquals(RecQuality.PARTIAL, item.quality)
    }

    @Test
    fun uebersprungeneBereicheWerdenWederGelesenNochGemeldet() {
        val file = S.png()
        val far = 3 * block
        val data = disk(4 * block, 0 to file, block to file, far to file)
        val sink = recCarve(
            RecCarverMemory(data, bad = { it in 2048L..4095L }),
            // Durcheinander, überlappend, leer und unsinnig groß angegeben.
            RecCarver(skip = listOf(RecExtent(block + 700L, 2L * block - 800), RecExtent(block.toLong(), 1000), RecExtent(5, 0))),
        )
        assertEquals(listOf(0L, far.toLong()), sink.items.map { it.extent().offset })
        assertTrue(sink.bad.isEmpty())
        assertTrue(recCarve(RecCarverMemory(data), RecCarver(skip = listOf(RecExtent(0, Long.MAX_VALUE)))).items.isEmpty())
    }

    @Test
    fun nurGewuenschteArtenOhneBruchstueckeAusAnderen() {
        val data = disk(200_000, 0 to S.tar(), 51_200 to S.png())
        val items = recCarve(RecCarverMemory(data), RecCarver(kinds = setOf(RecKind.IMAGE))).items
        assertEquals(listOf("png"), items.map { it.extension })
    }

    @Test
    fun unlesbareSektorenWerdenGemeldetUndDahinterGehtEsWeiter() {
        for (sector in intArrayOf(512, 4096)) {
            val file = S.jpeg()
            val data = disk(3 * block, 8192 to file, 2 * block to file)
            val broken = setOf(0L, 100L, 101L, block * 2L / sector - 1)
            val sink = recCarve(RecCarverMemory(data, sectorSize = sector, bad = { it in broken }))
            assertEquals(
                listOf(RecExtent(0, sector.toLong()), RecExtent(100L * sector, 2L * sector), RecExtent(2L * block - sector, sector.toLong())),
                sink.bad,
            )
            assertEquals(RecExtent(2L * block, file.size.toLong()), sink.items.last().extent())
            assertEquals(RecQuality.GOOD, sink.items.last().quality)
        }
    }

    @Test
    fun leseFehlerMittenInDerDateiErgibtBruchstueck() {
        val file = S.jpeg()
        val sink = recCarve(RecCarverMemory(disk(400_000, 0 to file), bad = { it == 40L }))
        val item = sink.items.single()
        assertEquals(RecQuality.PARTIAL, item.quality)
        assertEquals(RecExtent(0, 40L * 512), item.extent())
        assertEquals(listOf(RecExtent(40L * 512, 512)), sink.bad)
    }

    /** Täuscht eine riesige Quelle vor, ohne Speicher zu belegen. */
    private class Huge(override val sizeBytes: Long, val live: Long) : RecBlockSource {
        override val name = "Stick"
        override val sectorSize = 512
        var failed = 0
        override fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
            if (offset + length > live) {
                failed++
                throw IOException("abgezogen")
            }
            buffer.fill(0, bufferOffset, bufferOffset + length)
            return length
        }

        override fun close() = Unit
    }

    @Test(timeout = 20_000)
    fun abgezogenerStickEndetNachWenigenVersuchen() {
        val stick = Huge(128L shl 30, 5L * block)
        val sink = recCarve(stick)
        assertTrue("${stick.failed} Fehlversuche", stick.failed < 400)
        assertEquals(listOf(RecExtent(5L * block, (128L shl 30) - 5L * block)), sink.bad)
    }

    @Test(timeout = 20_000)
    fun abbruchWirktSofort() {
        val source = RecCarverMemory(disk(8 * block, 0 to S.png()))
        val none = RecCarverSink { true }
        RecCarver().scan(source, none)
        assertTrue(none.items.isEmpty() && none.steps.isEmpty())

        val afterFirst = RecCarverSink { it.items.isNotEmpty() }
        val before = source.reads
        RecCarver().scan(source, afterFirst)
        assertEquals(1, afterFirst.items.size)
        assertTrue(source.reads - before < 10)
        assertFalse(afterFirst.steps.contains(8L * block))
    }

    @Test
    fun abbruchMittenInEinerLangenStruktur() {
        val movie = S.jpeg(3 * block)
        var asked = 0
        val sink = RecCarverSink { ++asked > 4 }
        val source = RecCarverMemory(movie)
        RecCarver().scan(source, sink)
        assertTrue(sink.items.isEmpty())
        assertTrue(source.reads < 12)
    }

    @Test
    fun fortschrittSteigtBisZumEnde() {
        val steps = recCarve(RecCarverMemory(ByteArray(13 * block + 100))).steps
        assertEquals(steps.sorted(), steps)
        assertEquals(13L * block + 100, steps.last())
        assertTrue(steps.size in 3..6)
    }

    @Test
    fun unbekannteOderZuGrosseGroessenangabe() {
        val file = S.png()
        val data = disk(100_100, 1024 to file)
        for (stated in longArrayOf(0, -1, 1L shl 36)) {
            val sink = recCarve(RecCarverMemory(data, sizeBytes = stated))
            assertEquals(RecExtent(1024, file.size.toLong()), sink.items.single().extent())
            assertTrue(sink.bad.isEmpty())
        }
        assertTrue(recCarve(RecCarverMemory(ByteArray(0))).items.isEmpty())
    }

    @Test
    fun keineFehlalarmeInZufallsdaten() {
        for (seed in 100L..103L) {
            assertEquals(emptyList<RecFound>(), recCarve(RecCarverMemory(S.noise(8 * block, seed))).items)
        }
        for (value in intArrayOf(0x00, 0xFF, 0x20, 0x55)) {
            assertTrue(recCarve(RecCarverMemory(ByteArray(3 * block) { value.toByte() })).items.isEmpty())
        }
    }

    @Test
    fun nurDerKopfReichtNicht() {
        // In jedem Sektor eine echte Kennung, dahinter Rauschen.
        val heads = samples.map { it.second.copyOf(8) } + listOf(byteArrayOf(-1, -5, -112, 100), "PK\u0003\u0004".toByteArray())
        val data = S.noise(4 * block, 84)
        for (i in 0 until data.size / 512) heads[i % heads.size].copyInto(data, i * 512)
        assertEquals(emptyList<RecFound>(), recCarve(RecCarverMemory(data)).items)
    }
}
