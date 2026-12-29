package app.orbitly

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Quelle im Speicher mit einstellbaren Schäden. */
internal class RecMemorySource(val data: ByteArray, val badSectors: Set<Long> = emptySet()) : RecBlockSource {
    override val name = "Test"
    override val sizeBytes get() = data.size.toLong()
    override val sectorSize = 512

    @Volatile var unplugged = false
    var closed = false

    override fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
        if (unplugged) throw IOException("weg")
        if (offset >= data.size) return -1
        val n = minOf(length.toLong(), data.size - offset).toInt()
        for (s in offset / 512..(offset + n - 1) / 512) if (s in badSectors) throw IOException("Sektor $s")
        System.arraycopy(data, offset.toInt(), buffer, bufferOffset, n)
        return n
    }

    override fun close() { closed = true }
}

class RecSaverTest {
    @get:Rule val tmp = TemporaryFolder()

    private val data = ByteArray(600_000) { (it * 31 + it / 7).toByte() }

    private fun item(key: Long, name: String?, size: Long, vararg e: RecExtent) = RecEntry(
        key,
        RecFound("$key", name, "bin", RecKind.OTHER, size, RecOrigin.DELETED_ENTRY, RecQuality.GOOD, RecLocation.Extents(e.toList())),
    )

    private fun saver(src: RecBlockSource?, cancelled: () -> Boolean = { false }, lost: () -> Boolean = { false }) =
        RecSaver(src, { null }, isCancelled = cancelled, isSourceLost = lost)

    private fun names(dir: File) = dir.list().orEmpty().sorted()

    @Test fun zerstueckelteDateiBytegenau() {
        val dir = File(tmp.root, "neu/ziel")
        val r = saver(RecMemorySource(data)).save(
            listOf(item(1, "a.bin", 200_100, RecExtent(300_000, 200_000), RecExtent(1000, 4096))), dir,
        )
        assertEquals(1, r.saved)
        assertArrayEquals(data.copyOfRange(300_000, 500_000) + data.copyOfRange(1000, 1100), File(dir, "a.bin").readBytes())
        assertEquals(listOf("a.bin"), names(dir))
    }

    @Test fun vorhandenesWirdNieUeberschrieben() {
        val dir = tmp.root
        File(dir, "a.bin").writeText("alt")
        val r = saver(RecMemorySource(data)).save(List(2) { item(it + 1L, "a.bin", 512, RecExtent(0, 512)) }, dir)
        assertEquals(2, r.saved)
        assertEquals("alt", File(dir, "a.bin").readText())
        assertEquals(listOf("a (2).bin", "a (3).bin", "a.bin"), names(dir))
    }

    @Test fun boeserNameBleibtImZielordner() {
        val dir = tmp.newFolder("ziel")
        saver(RecMemorySource(data)).save(listOf(item(1, "../../boese.bin", 512, RecExtent(0, 512))), dir)
        assertEquals(1, names(dir).size)
        assertEquals(listOf("ziel"), names(tmp.root))
    }

    @Test fun unlesbarerSektorWirdZuNullenUndGemeldet() {
        val src = RecMemorySource(data, badSectors = setOf(3))
        val r = saver(src).save(listOf(item(1, "a.bin", 5000, RecExtent(0, 5000))), tmp.root)
        assertEquals(0, r.saved)
        assertEquals(1, r.incomplete.size)
        val expected = data.copyOf(5000).also { it.fill(0, 1536, 2048) }
        assertArrayEquals(expected, File(tmp.root, "a.bin").readBytes())
    }

    /** Wie die echten Quellen: Lesbares vor dem Schaden kommt als kürzeres Ergebnis, erst danach wirft das Lesen. */
    @Test fun lesefehlerBeiVermutlichVollstaendigemFundGiltAlsUnvollstaendig() {
        val good = RecMemorySource(data)
        for (bad in listOf(0L, 5L, 9L)) {
            val src = object : RecBlockSource by good {
                override fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                    val start = bad * 512
                    if (offset in start until start + 512) throw IOException("Sektor")
                    val n = if (offset < start) minOf(length.toLong(), start - offset).toInt() else length
                    return good.read(offset, buffer, bufferOffset, n)
                }
            }
            val found = item(1, "s$bad.bin", 5120, RecExtent(0, 5120))
            assertEquals(RecQuality.GOOD, found.found.quality)
            val r = saver(src).save(listOf(found), tmp.root)
            assertEquals(0, r.saved)
            assertEquals("s$bad.bin", r.incomplete.single().name)
            val expected = data.copyOf(5120).also { it.fill(0, (bad * 512).toInt(), (bad * 512 + 512).toInt()) }
            assertArrayEquals(expected, File(tmp.root, "s$bad.bin").readBytes())
        }
    }

    @Test fun ganzUnlesbarGiltAlsFehlgeschlagenOhneReste() {
        val src = RecMemorySource(data, badSectors = (0L..2000L).toSet())
        val r = saver(src).save(listOf(item(1, "a.bin", 300_000, RecExtent(0, 300_000))), tmp.root)
        assertEquals(1, r.failed.size)
        assertEquals(emptyList<String>(), names(tmp.root))
    }

    @Test fun unsinnigeAbschnitteFuehrenNichtZumAbsturz() {
        val bad = listOf(
            RecExtent(-5, 100), RecExtent(0, -1), RecExtent(Long.MAX_VALUE, 10), RecExtent(599_000, Long.MAX_VALUE),
        )
        val r = saver(RecMemorySource(data)).save(bad.mapIndexed { i, e -> item(i + 1L, "f$i.bin", 5000, e) }, tmp.root)
        assertEquals(3, r.failed.size)
        assertEquals("nur bis zum Ende der Quelle", 1, r.incomplete.size)
        assertEquals(1000L, File(tmp.root, "f3.bin").length())
    }

    @Test fun abgezogenerStickBrichtAbUndRaeumtAuf() {
        val src = RecMemorySource(data)
        val shared = RecSharedSource(src, pause = {})
        val items = List(3) { item(it + 1L, "f$it.bin", 300_000, RecExtent(0, 300_000)) }
        val r = saver(shared, lost = { shared.isLost }).save(items, tmp.root) { _, _, done -> if (done == 1) src.unplugged = true }
        assertEquals(1, r.saved)
        assertEquals(RecSaver.LOST, r.abortReason)
        assertEquals(2, r.notTried)
        assertEquals(listOf("f0.bin"), names(tmp.root))
    }

    @Test fun abbruchLoeschtDieTeildatei() {
        var stop = false
        val r = saver(RecMemorySource(data), cancelled = { stop })
            .save(listOf(item(1, "a.bin", 600_000, RecExtent(0, 600_000))), tmp.root) { _, _, _ -> stop = true }
        assertEquals(RecSaver.CANCELLED, r.abortReason)
        assertEquals(emptyList<String>(), names(tmp.root))
    }

    private fun shellItem(size: Long) = RecEntry(
        1, RecFound("s", "s.bin", "bin", RecKind.OTHER, size, RecOrigin.LEFTOVER, RecQuality.GOOD, RecLocation.ShellPath("/x")),
    )

    @Test fun dateiUeberShizukuGleicheRegeln() {
        val ok = RecSaver(null, { null }, copyShell = { _, out, _ -> out.write(data, 0, 5000); 5000 })
            .save(listOf(shellItem(5000)), tmp.newFolder("ok"))
        assertEquals(1, ok.saved)
        assertArrayEquals(data.copyOf(5000), File(tmp.root, "ok/s.bin").readBytes())

        val torn = RecSaver(null, { null }, copyShell = { _, out, _ -> out.write(data, 0, 100); throw IOException("Ende") })
            .save(listOf(shellItem(5000)), tmp.newFolder("halb"))
        assertEquals(1, torn.incomplete.size)

        val none = RecSaver(null, { null }, copyShell = { _, _, _ -> throw IOException("kein Zugriff") })
            .save(listOf(shellItem(5000)), tmp.newFolder("nichts"))
        assertEquals(1, none.failed.size)

        // RecShell.copyTo kehrt nach einem Abbruch ohne Ausnahme zurück.
        var stop = false
        val cancelled = RecSaver(null, { null }, copyShell = { _, out, _ -> out.write(data, 0, 100); stop = true; 100 }, isCancelled = { stop })
            .save(listOf(shellItem(5000)), tmp.newFolder("abbruch"))
        assertEquals(RecSaver.CANCELLED, cancelled.abortReason)
        assertEquals(emptyList<String>(), names(File(tmp.root, "abbruch")))
    }

    @Test fun vorschauStromLiestAbschnitteBegrenzt() {
        val s = RecExtentStream(RecMemorySource(data), listOf(RecExtent(0, 10), RecExtent(100, 10)), maxBytes = 15)
        assertArrayEquals(data.copyOf(10) + data.copyOfRange(100, 105), s.readBytes())
        assertTrue(RecExtentStream(RecMemorySource(data), listOf(RecExtent(-1, 10)), 15).readBytes().isEmpty())
    }
}
