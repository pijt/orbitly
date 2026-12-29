package app.orbitly

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import app.orbitly.RecCarverSamples as S

/** Jedes Format wird bytegenau aus Zufallsdaten herausgelöst, und kein zweiter Fund taucht auf. */
class RecCarverFormatTest {

    private fun exact(ext: String, kind: RecKind, file: ByteArray, quality: RecQuality = RecQuality.GOOD) {
        // Vorne und hinten Rauschen: direkt anschließend, ohne Auffüllen mit Nullen.
        for (sectors in intArrayOf(0, 7)) {
            val before = S.noise(sectors * 512, 90)
            val disk = before + file + S.noise(100_000, 91)
            val found = recCarve(RecCarverMemory(disk)).items
            assertEquals(ext, 1, found.size)
            val item = found[0]
            assertEquals(ext, item.extension)
            assertEquals(kind, item.kind)
            assertEquals("$ext: ${item.note}", quality, item.quality)
            assertEquals(RecExtent(before.size.toLong(), file.size.toLong()), item.extent())
            assertEquals(file.size.toLong(), item.sizeBytes)
            assertEquals(RecOrigin.CARVED, item.origin)
            val at = item.extent().offset.toInt()
            assertArrayEquals(file, disk.copyOfRange(at, at + item.sizeBytes.toInt()))
        }
        // Bis zum letzten Byte der Quelle.
        val last = recCarve(RecCarverMemory(ByteArray(1024) + file)).items.single()
        assertEquals(RecExtent(1024, file.size.toLong()), last.extent())
    }

    @Test fun jpegMitVorschaubild() = exact("jpg", RecKind.IMAGE, S.jpeg())
    @Test fun png() = exact("png", RecKind.IMAGE, S.png())
    @Test fun gif() = exact("gif", RecKind.IMAGE, S.gif())
    @Test fun bmp() = exact("bmp", RecKind.IMAGE, S.bmp())
    @Test fun webp() = exact("webp", RecKind.IMAGE, S.webp())
    @Test fun wav() = exact("wav", RecKind.AUDIO, S.wav())
    @Test fun aviAusMehrerenTeilen() = exact("avi", RecKind.VIDEO, S.avi())
    @Test fun heic() = exact("heic", RecKind.IMAGE, S.heic())
    @Test fun mp4() = exact("mp4", RecKind.VIDEO, S.movie("isom"))
    @Test fun mp4MitVerzeichnisVorn() = exact("mp4", RecKind.VIDEO, S.movie("mp42", indexFirst = true))
    @Test fun mov() = exact("mov", RecKind.VIDEO, S.movie("qt  "))
    @Test fun m4a() = exact("m4a", RecKind.AUDIO, S.movie("M4A "))
    @Test fun dreiGp() = exact("3gp", RecKind.VIDEO, S.movie("3gp5"))
    @Test fun mkv() = exact("mkv", RecKind.VIDEO, S.matroska("matroska"))
    @Test fun webm() = exact("webm", RecKind.VIDEO, S.matroska("webm"))
    @Test fun webmOhneLaenge() = exact("webm", RecKind.VIDEO, S.matroska("webm", open = true), RecQuality.UNKNOWN)
    @Test fun mp3() = exact("mp3", RecKind.AUDIO, S.mp3())
    @Test fun mp3OhneTitelangaben() = exact("mp3", RecKind.AUDIO, S.mp3(title = false))
    @Test fun mp3OhneSchlusszeichen() = exactOpenMp3()
    @Test fun flac() = exact("flac", RecKind.AUDIO, S.flac())
    @Test fun flacOhneGesamtlaenge() = exact("flac", RecKind.AUDIO, S.flac(totalKnown = false))
    @Test fun ogg() = exact("ogg", RecKind.AUDIO, S.ogg())
    @Test fun opus() = exact("opus", RecKind.AUDIO, S.ogg("OpusHead"))
    @Test fun pdf() = exact("pdf", RecKind.DOCUMENT, S.pdf())
    @Test fun pdfOhneZeilenendeAmSchluss() = exact("pdf", RecKind.DOCUMENT, S.pdf(tail = ""))
    @Test fun pdfInDreiFassungen() = exact("pdf", RecKind.DOCUMENT, S.pdf(versions = 3, tail = "\r\n"))
    @Test fun zip() = exact("zip", RecKind.ARCHIVE, S.zip("a.txt" to ByteArray(9000), "b.jpg" to S.jpeg(8000)))
    @Test fun docx() = exact("docx", RecKind.DOCUMENT, S.office("word"))
    @Test fun xlsx() = exact("xlsx", RecKind.DOCUMENT, S.office("xl"))
    @Test fun pptx() = exact("pptx", RecKind.DOCUMENT, S.office("ppt"))
    @Test fun odt() = exact("odt", RecKind.DOCUMENT, S.typed("application/vnd.oasis.opendocument.text"))
    @Test fun epub() = exact("epub", RecKind.DOCUMENT, S.typed("application/epub+zip"))
    @Test fun apk() = exact("apk", RecKind.ARCHIVE, S.apk())
    @Test fun siebenZip() = exact("7z", RecKind.ARCHIVE, S.sevenZip())
    @Test fun rarAlt() = exact("rar", RecKind.ARCHIVE, S.rar4())
    @Test fun rarNeu() = exact("rar", RecKind.ARCHIVE, S.rar5())
    @Test fun gz() = exact("gz", RecKind.ARCHIVE, S.gzip())
    @Test fun gzAusZweiTeilen() = exact("gz", RecKind.ARCHIVE, S.gzip() + S.gzip())
    @Test fun tar() = exact("tar", RecKind.ARCHIVE, S.tar())
    @Test fun tarOhneAuffuellen() = exact("tar", RecKind.ARCHIVE, S.tar(padded = false))
    @Test fun sqlite() = exact("sqlite", RecKind.OTHER, S.sqlite())

    private fun exactOpenMp3() {
        val file = S.mp3(trailer = false)
        exact2(file, S.noise(5000, 92), RecQuality.UNKNOWN)
        // Nullen bis zur Sektorgrenze belegen das Ende.
        exact2(file, ByteArray(512 - file.size % 512) + S.noise(5000, 92), RecQuality.GOOD)
    }

    private fun exact2(file: ByteArray, after: ByteArray, quality: RecQuality) {
        val item = recCarve(RecCarverMemory(file + after)).items.single()
        assertEquals(RecExtent(0, file.size.toLong()), item.extent())
        assertEquals(quality, item.quality)
    }
}
