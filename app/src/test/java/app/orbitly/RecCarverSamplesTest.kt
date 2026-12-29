package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Random
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Erzeugt kleine, aber gültig aufgebaute Dateien; alles mit festem Startwert. */
internal object RecCarverSamples {
    fun noise(size: Int, seed: Long): ByteArray = ByteArray(size).also { Random(seed).nextBytes(it) }

    class Out {
        val bytes = ByteArrayOutputStream()
        val size get() = bytes.size()
        fun text(s: String) = apply { bytes.write(s.toByteArray(Charsets.ISO_8859_1)) }
        fun raw(b: ByteArray) = apply { bytes.write(b, 0, b.size) }
        fun u8(vararg v: Int) = apply { v.forEach { bytes.write(it) } }
        fun be16(v: Int) = u8(v ushr 8, v)
        fun be32(v: Int) = be16(v ushr 16).be16(v)
        fun le16(v: Int) = u8(v, v ushr 8)
        fun le32(v: Int) = le16(v).le16(v ushr 16)
        fun le64(v: Long) = le32(v.toInt()).le32((v ushr 32).toInt())
        fun zeros(n: Int) = raw(ByteArray(n))
        fun done(): ByteArray = bytes.toByteArray()
    }

    private fun crc(b: ByteArray, from: Int = 0, to: Int = b.size): Int =
        CRC32().also { it.update(b, from, to - from) }.value.toInt()

    private fun jpegBody(out: Out, size: Int, seed: Long) {
        out.u8(0xFF, 0xDB).be16(67).u8(0).raw(ByteArray(64) { 1 })
        out.u8(0xFF, 0xC0).be16(17).u8(8).be16(480).be16(640).u8(3, 1, 0x22, 0, 2, 0x11, 0, 3, 0x11, 0)
        out.u8(0xFF, 0xC4).be16(19 + 2).u8(0, 0, 2).zeros(14).u8(4, 5)
        out.u8(0xFF, 0xDD).be16(4).be16(8)
        out.u8(0xFF, 0xDA).be16(12).u8(3, 1, 0, 2, 0, 3, 0, 0, 63, 0)
        val data = noise(size, seed)
        for (i in data.indices) {
            val b = data[i].toInt() and 0xFF
            out.u8(b)
            if (b == 0xFF) out.u8(0)
            if (i % 3000 == 2999) out.u8(0xFF, 0xD0 + (i / 3000) % 8)
        }
        out.u8(0x55, 0xFF, 0xD9)
    }

    /** Mit eingebettetem Vorschaubild, das selbst ein vollständiges JPEG ist. */
    fun jpeg(size: Int = 40_000, seed: Long = 1): ByteArray {
        val small = Out().u8(0xFF, 0xD8).also { jpegBody(it, 3500, seed + 100) }.done()
        val out = Out().u8(0xFF, 0xD8, 0xFF, 0xE1).be16(small.size + 8).text("Exif\u0000\u0000").raw(small)
        jpegBody(out, size, seed)
        return out.done()
    }

    fun png(size: Int = 30_000, broken: Boolean = false): ByteArray {
        val out = Out().u8(0x89).text("PNG\r\n").u8(0x1A, 0x0A)
        fun chunk(type: String, data: ByteArray, wrong: Int = 0) {
            val body = Out().text(type).raw(data).done()
            out.be32(data.size).raw(body).be32(crc(body) xor wrong)
        }
        chunk("IHDR", Out().be32(100).be32(80).u8(8, 6, 0, 0, 0).done())
        chunk("IDAT", noise(size, 2), if (broken) 1 else 0)
        chunk("IDAT", noise(size / 3, 3))
        chunk("IEND", ByteArray(0))
        return out.done()
    }

    fun gif(): ByteArray {
        val out = Out().text("GIF89a").le16(64).le16(48).u8(0x91, 0, 0).raw(noise(12, 4))
        out.u8(0x21, 0xFF, 11).text("NETSCAPE2.0").u8(3, 1, 0, 0, 0)
        for (frame in 0..2) {
            out.u8(0x21, 0xF9, 4, 0, 10, 0, 0, 0)
            out.u8(0x2C).le16(0).le16(0).le16(64).le16(48).u8(0, 2)
            repeat(20) { out.u8(255).raw(noise(255, 5L + it + frame)) }
            out.u8(3, 1, 2, 3, 0)
        }
        return out.u8(0x3B).done()
    }

    fun bmp(): ByteArray {
        val pixels = 100 * 304
        return Out().text("BM").le32(54 + pixels).le32(0).le32(54).le32(40).le32(101).le32(100).le16(1).le16(24)
            .le32(0).le32(pixels).le32(2835).le32(2835).le32(0).le32(0).raw(noise(pixels, 6)).done()
    }

    fun riff(form: String, vararg chunks: Pair<String, ByteArray>): ByteArray {
        val body = Out().text(form)
        for ((id, data) in chunks) {
            body.text(id).le32(data.size).raw(data)
            if (data.size % 2 == 1) body.u8(0)
        }
        return Out().text("RIFF").le32(body.size).raw(body.done()).done()
    }

    fun webp() = riff("WEBP", "VP8 " to Out().u8(0x10, 0, 0, 0x9D, 0x01, 0x2A).le16(64).le16(64).raw(noise(9001, 7)).done())

    private val waveFormat = Out().le16(1).le16(2).le32(44100).le32(176400).le16(4).le16(16).done()
    fun wav() = riff("WAVE", "fmt " to waveFormat, "data" to noise(50_000, 8), "LIST" to Out().text("INFO").done())

    fun avi(): ByteArray {
        val head = Out().text("hdrlavih").le32(56).zeros(56).done()
        return riff("AVI ", "LIST" to head, "LIST" to Out().text("movi").raw(noise(60_000, 9)).done(), "idx1" to noise(320, 10)) +
            riff("AVIX", "LIST" to Out().text("movi").raw(noise(7000, 11)).done())
    }

    private fun box(type: String, vararg data: ByteArray): ByteArray =
        Out().be32(8 + data.sumOf { it.size }).text(type).also { o -> data.forEach { o.raw(it) } }.done()

    fun movie(brand: String, indexFirst: Boolean = false, size: Int = 70_000): ByteArray {
        val head = box("ftyp", Out().text(brand).be32(512).text("isommp42").done())
        val index = box("moov", box("mvhd", ByteArray(100)), box("trak", noise(900, 12)), box("udta", ByteArray(4)))
        val data = Out().be32(1).text("mdat").be32(0).be32(16 + size).raw(noise(size, 13)).done()
        return if (indexFirst) head + index + box("free", ByteArray(33)) + data else head + data + index
    }

    fun heic(): ByteArray = box("ftyp", Out().text("mif1").be32(0).text("mif1heic").done()) +
        box("meta", ByteArray(4), box("hdlr", Out().zeros(8).text("pict").zeros(13).done()), box("iloc", ByteArray(20))) +
        box("mdat", noise(25_000, 14))

    private fun element(id: Long, data: ByteArray, open: Boolean = false): ByteArray {
        val out = Out()
        for (shift in 24 downTo 0 step 8) if (id ushr shift != 0L) out.u8((id ushr shift).toInt() and 0xFF)
        if (open) out.u8(1).raw(ByteArray(7) { -1 }) else out.u8(0x10 or (data.size ushr 24)).u8(data.size ushr 16).be16(data.size)
        return out.raw(data).done()
    }

    fun matroska(type: String, open: Boolean = false): ByteArray {
        val clusters = (0..3).map {
            element(0x1F43B675, element(0xE7, byteArrayOf(it.toByte())) + element(0xA3, noise(9000, 15L + it)), open)
        }.reduce { a, b -> a + b }
        val body = element(0x1549A966, ByteArray(30)) + element(0x1654AE6B, ByteArray(60)) + clusters
        return element(0x1A45DFA3, element(0x4286, byteArrayOf(1)) + element(0x4282, type.toByteArray())) +
            element(0x18538067, body, open)
    }

    /** 128 kBit/s, 44,1 kHz: Rahmen zu 417 oder 418 Bytes. */
    fun mp3Frames(count: Int, seed: Long = 20): ByteArray {
        val out = Out()
        for (i in 0 until count) {
            val pad = i % 2
            out.u8(0xFF, 0xFB, 0x90 or (pad shl 1), 0x64)
            out.raw(noise(413 + pad, seed + i).also { if (i == 0) it.fill(0, 0, 2) })
        }
        return out.done()
    }

    fun mp3(title: Boolean = true, trailer: Boolean = true): ByteArray {
        val out = Out()
        if (title) out.text("ID3").u8(3, 0, 0, 0, 0, 10, 40).text("TIT2").be32(20).zeros(1312)
        out.raw(mp3Frames(60))
        if (trailer) out.text("TAG").zeros(125)
        return out.done()
    }

    private class Bits {
        val out = ByteArrayOutputStream()
        private var current = 0
        private var count = 0
        fun put(value: Int, n: Int) {
            for (i in n - 1 downTo 0) {
                current = current shl 1 or (value ushr i and 1)
                if (++count == 8) {
                    out.write(current)
                    current = 0
                    count = 0
                }
            }
        }

        fun align() {
            while (count != 0) put(0, 1)
        }
    }

    private fun sum(b: ByteArray, polynomial: Int, width: Int): Int {
        var c = 0
        for (v in b) {
            c = c xor ((v.toInt() and 0xFF) shl (width - 8))
            repeat(8) { c = if (c ushr (width - 1) and 1 != 0) (c shl 1) xor polynomial else c shl 1 }
            c = c and ((1 shl width) - 1)
        }
        return c
    }

    /** Zwei Kanäle: der eine ungepackt, der andere mit Rice-Kodierung und Vorhersage. */
    fun flac(frames: Int = 12, totalKnown: Boolean = true): ByteArray {
        val block = 1152
        val total = if (totalKnown) frames * block - 500 else 0
        val info = Out().text("fLaC").u8(0, 0, 0, 34).be16(block).be16(block).zeros(6)
            .be32((44100 shl 12) or (1 shl 9) or (15 shl 4)).be32(total).zeros(16)
        info.u8(0x84, 0, 0, 40).zeros(40)
        val random = Random(21)
        for (f in 0 until frames) {
            val size = if (f == frames - 1 && totalKnown) block - 500 else block
            val head = Out().u8(0xFF, 0xF8, 0x79, 0x18, f).be16(size - 1).done()
            val bits = Bits()
            (head + sum(head, 0x07, 8).toByte()).forEach { bits.put(it.toInt(), 8) }
            bits.put(1 shl 1, 8)
            repeat(size) { bits.put(random.nextInt(65536), 16) }
            bits.put(10 shl 1, 8)
            bits.put(random.nextInt(65536), 16)
            bits.put(random.nextInt(65536), 16)
            bits.put(0, 2)
            bits.put(0, 4)
            bits.put(6, 4)
            repeat(size - 2) {
                repeat(random.nextInt(4)) { bits.put(0, 1) }
                bits.put(1, 1)
                bits.put(random.nextInt(64), 6)
            }
            bits.align()
            val body = bits.out.toByteArray()
            info.raw(body).be16(sum(body, 0x8005, 16))
        }
        return info.done()
    }

    fun ogg(first: String = "\u0001vorbis", ending: Boolean = true): ByteArray {
        val out = Out()
        for (i in 0..5) {
            val data = if (i == 0) Out().text(first).zeros(20).done() else noise(4000 + i, 30L + i)
            val lacing = IntArray(data.size / 255 + 1) { if (it < data.size / 255) 255 else data.size % 255 }
            fun page(sum: Int) = Out().text("OggS").u8(0, if (i == 0) 2 else if (i == 5 && ending) 4 else 0)
                .le64(i * 1000L).le32(77).le32(i).le32(sum).u8(lacing.size).u8(*lacing).raw(data).done()
            var c = 0
            for (v in page(0)) {
                c = c xor (v.toInt() shl 24)
                repeat(8) { c = if (c < 0) (c shl 1) xor 0x04C11DB7 else c shl 1 }
            }
            out.raw(page(c))
        }
        return out.done()
    }

    fun pdf(versions: Int = 1, tail: String = "\n"): ByteArray {
        val out = Out().text("%PDF-1.7\n%").u8(0xE2, 0xE3, 0xCF, 0xD3).text("\n")
        for (v in 1..versions) {
            val at = out.size
            out.text("$v 0 obj\n<< /Length 9000 >>\nstream\n").raw(noise(9000, 40L + v)).text("\nendstream\nendobj\n")
            val index = out.size
            out.text("xref\n$v 1\n%010d 00000 n \n".format(at)).text("trailer\n<< /Size 2 >>\nstartxref\n$index\n%%EOF")
            out.text(if (v < versions) "\n" else tail)
        }
        return out.done()
    }

    /** [ZipOutputStream] schreibt gepackte Einträge ohne Länge im Kopf, ungepackte mit. */
    fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            for ((name, data) in entries) {
                val entry = ZipEntry(name).apply { time = 0 }
                if (name == "mimetype" || name.endsWith(".jpg")) {
                    entry.method = ZipEntry.STORED
                    entry.size = data.size.toLong()
                    entry.crc = CRC32().also { it.update(data) }.value
                }
                z.putNextEntry(entry)
                z.write(data)
                z.closeEntry()
            }
            z.setComment("Kommentar")
        }
        return bytes.toByteArray()
    }

    private val text = "Beispieltext ".repeat(900).toByteArray()
    fun office(folder: String) = zip("[Content_Types].xml" to text, "$folder/a.xml" to text, "$folder/b.jpg" to jpeg(9000))
    fun typed(mime: String) = zip("mimetype" to mime.toByteArray(), "content.xml" to text)
    fun apk(): ByteArray = zip("AndroidManifest.xml" to text, "classes.dex" to noise(20_000, 50))

    fun sevenZip(): ByteArray {
        val directory = noise(200, 51)
        val start = Out().le64(15_000).le64(200).le32(crc(directory)).done()
        return Out().text("7z").u8(0xBC, 0xAF, 0x27, 0x1C, 0, 4).le32(crc(start)).raw(start).raw(noise(15_000, 52)).raw(directory).done()
    }

    fun rar4(): ByteArray {
        val out = Out().text("Rar!").u8(0x1A, 7, 0)
        fun block(body: ByteArray) = out.le16(crc(body)).raw(body)
        block(Out().u8(0x73).le16(0).le16(13).zeros(6).done())
        val data = noise(12_345, 53)
        block(Out().u8(0x74).le16(0x8000).le16(37).le32(data.size).zeros(15).le16(5).zeros(4).text("a.bin").done())
        out.raw(data)
        block(Out().u8(0x7B).le16(0x4000).le16(7).done())
        return out.done()
    }

    fun rar5(): ByteArray {
        val out = Out().text("Rar!").u8(0x1A, 7, 1, 0)
        fun block(vararg body: Int) {
            val b = Out().u8(body.size).u8(*body).done()
            out.le32(crc(b)).raw(b)
        }
        block(1, 0, 0)
        // Datenlänge 12345 als Zahl mit sieben Bits je Byte.
        block(2, 2, 12_345 and 0x7F or 0x80, 12_345 shr 7, 0, 0, 0, 0)
        out.raw(noise(12_345, 54))
        block(5, 0, 0)
        return out.done()
    }

    fun gzip(): ByteArray {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(text + noise(20_000, 55)) }
        return bytes.toByteArray()
    }

    fun tar(files: Int = 3, padded: Boolean = true): ByteArray {
        val out = Out()
        for (i in 0 until files) {
            val data = noise(5000 + i, 60L + i)
            val head = Out().text("datei$i.bin").also { it.zeros(100 - it.size) }.text("0000644\u00000000000\u00000000000\u0000")
                .text("%011o\u0000".format(data.size)).text("00000000000\u0000").text("        0").zeros(100)
                .text("ustar\u000000").also { it.zeros(512 - it.size) }.done()
            val sum = head.sumOf { it.toInt() and 0xFF }
            "%06o\u0000 ".format(sum).toByteArray().copyInto(head, 148)
            out.raw(head).raw(data).zeros((512 - data.size % 512) % 512)
        }
        out.zeros(1024)
        if (padded) out.zeros((10240 - out.size % 10240) % 10240)
        return out.done()
    }

    fun sqlite(pages: Int = 9): ByteArray {
        val b = noise(pages * 4096, 70)
        Out().text("SQLite format 3\u0000").be16(4096).u8(1, 1, 0, 64, 32, 32).be32(7).be32(pages).done().copyInto(b)
        Out().be32(7).be32(3040001).u8(13).done().copyInto(b, 92)
        return b
    }
}

/** Quelle im Speicher; einzelne Bereiche können unlesbar sein. */
internal class RecCarverMemory(
    private val data: ByteArray,
    override val sectorSize: Int = 512,
    override val sizeBytes: Long = data.size.toLong(),
    private val shortReads: Boolean = false,
    private val bad: (Long) -> Boolean = { false },
) : RecBlockSource {
    override val name = "Test"
    var reads = 0

    override fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
        reads++
        if (offset >= data.size) return -1
        var n = minOf(length.toLong(), data.size - offset).toInt()
        if (shortReads) n = minOf(n, 1 + (offset % 7000).toInt())
        for (s in offset / sectorSize..(offset + n - 1) / sectorSize) if (bad(s)) throw IOException("Sektor $s")
        System.arraycopy(data, offset.toInt(), buffer, bufferOffset, n)
        return n
    }

    override fun close() = Unit
}

internal class RecCarverSink(private val cancelAfter: (RecCarverSink) -> Boolean = { false }) : RecSink {
    val items = ArrayList<RecFound>()
    val bad = ArrayList<RecExtent>()
    val steps = ArrayList<Long>()
    override val isCancelled get() = cancelAfter(this)
    override fun found(item: RecFound) {
        items += item
    }

    override fun progress(done: Long, total: Long) {
        steps += done
    }

    override fun unreadable(offset: Long, length: Long) {
        bad += RecExtent(offset, length)
    }
}

internal fun RecFound.extent(): RecExtent = (location as RecLocation.Extents).list.single()

internal fun recCarve(source: RecBlockSource, carver: RecCarver = RecCarver()): RecCarverSink =
    RecCarverSink().also { carver.scan(source, it) }

/** Gegenprobe der Hilfsdaten, soweit die Laufzeit selbst prüfen kann. */
class RecCarverSamplesTest {
    @Test
    fun hilfsdatenSindBeiGleichemStartwertGleich() {
        assertTrue(RecCarverSamples.jpeg().contentEquals(RecCarverSamples.jpeg()))
        assertEquals(0, RecCarverSamples.tar().size % 10240)
        assertTrue(Deflater.DEFLATED == 8)
    }
}
