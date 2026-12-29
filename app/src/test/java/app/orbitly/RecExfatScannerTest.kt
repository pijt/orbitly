package app.orbitly

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Random

class RecExfatScannerTest {
    private fun exfat() = RecExfatBuilder(RecFatDisk(8L shl 20), 5000)

    @Test
    fun geloeschteDateienKommenBytegenauZurueck() {
        val fs = exfat()
        val data = recFatJpeg(9999, 1)
        val long = "Äpfel, Öl und Übermut – Ferien 😀.jpg"
        val folder = fs.folder("DCIM").first
        fs.file("bleibt.jpg", recFatJpeg(100, 2), folder)
        fs.delete(fs.file(long, data, folder))
        fs.file("bleibt auch.jpg", recFatJpeg(100, 3), folder)
        val item = recFatScan(fs.disk).single()
        assertEquals(long, item.name)
        assertEquals("DCIM", item.folder)
        assertArrayEquals(data, fs.disk.content(item))
        assertEquals(RecQuality.GOOD, item.quality)
        assertNull(item.note)
        // 13:37:10 plus 1,5 s bei zwei Stunden vor Weltzeit.
        assertEquals(
            LocalDateTime.of(2024, 5, 17, 11, 37, 11).toInstant(ZoneOffset.UTC).toEpochMilli() + 500, item.modifiedAt,
        )
    }

    @Test
    fun verstreuteDateiFolgtDerKette() {
        val fs = exfat()
        fs.nextFree = 300
        val data = recFatJpeg(4000, 4)
        val entry = fs.file("kette.jpg", data, at = listOf(200, 150, 151, 100))
        fs.delete(entry)
        val item = recFatScan(fs.disk).single()
        assertArrayEquals(data, fs.disk.content(item))
        assertEquals(RecQuality.GOOD, item.quality)
        assertEquals(3, (item.location as RecLocation.Extents).list.size)
        // Schleife in der Kette: endet und wird als unvollständig ausgewiesen.
        fs.link(151, 200)
        assertEquals(RecQuality.PARTIAL, recFatScan(fs.disk).single().quality)
    }

    @Test
    fun genullteKetteWirdAngenommen() {
        val fs = exfat()
        fs.nextFree = 300
        val data = recFatJpeg(3000, 5)
        fs.delete(fs.file("genullt.jpg", data, at = listOf(200, 201, 202)), clearChain = true)
        val item = recFatScan(fs.disk).single()
        assertArrayEquals(data, fs.disk.content(item))
        assertTrue(item.note!!.contains("Angenommen"))
    }

    @Test
    fun teilweiseUeberschriebenUndUmbenannt() {
        val fs = exfat()
        fs.nextFree = 300
        fs.delete(fs.file("alt.jpg", recFatJpeg(4096, 6), at = listOf(200, 201, 202, 203)))
        fs.file("neu.jpg", recFatJpeg(1000, 7), at = listOf(202))
        val item = recFatScan(fs.disk).single()
        assertEquals("alt.jpg", item.name)
        assertEquals(RecQuality.PARTIAL, item.quality)
        assertTrue(item.note!!.contains("belegt"))

        val other = exfat()
        other.nextFree = 300
        val data = recFatJpeg(900, 8)
        other.delete(other.file("vorher.jpg", data, at = listOf(200)))
        other.file("nachher.jpg", data, at = listOf(200))
        assertTrue(recFatScan(other.disk).isEmpty())
    }

    @Test
    fun geloeschterOrdner() {
        val fs = exfat()
        val (outer, outerEntry) = fs.folder("Projekt")
        val (inner, innerEntry) = fs.folder("Pläne", outer)
        val data = "Zeile\n".repeat(400).toByteArray()
        fs.delete(fs.file("Notizen.txt", data, inner))
        fs.delete(innerEntry)
        fs.delete(outerEntry)
        val item = recFatScan(fs.disk).single()
        assertEquals("Projekt/Pläne", item.folder)
        assertArrayEquals(data, fs.disk.content(item))
    }

    @Test
    fun beschaedigterEintragIstUngewiss() {
        val fs = exfat()
        val entry = fs.file("bild.jpg", recFatJpeg(900, 9))
        fs.delete(entry)
        fs.disk.number(entry + 16, 1, 0x55)
        val item = recFatScan(fs.disk).single()
        assertEquals(RecQuality.UNKNOWN, item.quality)
        assertTrue(item.note!!.contains("beschädigt"))
    }

    /** Zufällige Fehler mit festem Startwert: kein Absturz, kein Hängen, keine Fundstelle außerhalb. */
    @Test(timeout = 240_000)
    fun zufaelligeFehlerSindHarmlos() {
        for (seed in 0L until 500L) {
            val fs = exfat()
            val (folder, folderEntry) = fs.folder("Ordner")
            fs.nextFree = 300
            fs.delete(fs.file("Kette.jpg", recFatJpeg(3000, 1), at = listOf(200, 210, 220)))
            for (i in 1..3) fs.delete(fs.file("Datei $i.jpg", recFatJpeg(2500, i.toLong()), folder))
            if (seed % 2 == 0L) fs.delete(folderEntry)
            recFatDamage(fs.disk, Random(seed))
            recFatCheckHarmless(fs.disk)
        }
    }
}
