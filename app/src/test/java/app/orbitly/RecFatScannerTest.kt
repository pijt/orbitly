package app.orbitly

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Random

class RecFatScannerTest {
    private fun fat(bits: Int): RecFatBuilder = when (bits) {
        12 -> RecFatBuilder(RecFatDisk(4L shl 20), 12, 2000)
        16 -> RecFatBuilder(RecFatDisk(8L shl 20), 16, 5000)
        else -> RecFatBuilder(RecFatDisk(80L shl 20), 32, 150_000)
    }

    @Test
    fun geloeschteDateienKommenBytegenauZurueck() {
        for (bits in listOf(12, 16, 32)) {
            val fat = fat(bits)
            val camera = fat.folder("Camera", fat.folder("DCIM"))
            val photo = recFatJpeg(7777, 1)
            val long = "Grüße aus Köln – ein ziemlich langer Name 😀.jpg"
            fat.file("bleibt.jpg", recFatJpeg(5000, 2))
            val a = fat.file(long, photo, camera)
            val b = fat.file("", "nur ein Satz".toByteArray(), short = "NOTIZ   TXT")
            fat.file("bleibt auch.jpg", recFatJpeg(5000, 3), camera)
            fat.delete(a)
            fat.delete(b)
            val items = recFatScan(fat.disk).associateBy { it.name }
            assertEquals("FAT$bits", setOf(long, "_OTIZ.TXT"), items.keys)
            val item = items.getValue(long)
            assertArrayEquals(photo, fat.disk.content(item))
            assertEquals("DCIM/Camera", item.folder)
            assertEquals("jpg", item.extension)
            assertEquals(RecKind.IMAGE, item.kind)
            assertEquals(RecQuality.GOOD, item.quality)
            assertEquals(RecOrigin.DELETED_ENTRY, item.origin)
            assertEquals(
                LocalDateTime.of(2024, 5, 17, 13, 37, 10).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                item.modifiedAt,
            )
            assertTrue(item.note!!.contains("Angenommen"))
            assertEquals("nur ein Satz", String(fat.disk.content(items.getValue("_OTIZ.TXT"))))
            assertTrue(items.getValue("_OTIZ.TXT").note!!.contains("Buchstabe"))
        }
    }

    @Test
    fun geloeschteOrdnerWerdenDurchsuchtAuchUeberMehrereCluster() {
        for (bits in listOf(16, 32)) {
            val fat = fat(bits)
            val outer = fat.folder("Urlaub 2024")
            val outerEntry = fat.lastFolder
            val inner = fat.folder("Strand", outer)
            val innerEntry = fat.lastFolder
            // Der Ordner wächst zwischen den Dateien weiter, seine Cluster liegen also verstreut.
            val entries = (1..30).map { fat.file("Bild Nummer $it.jpg", recFatJpeg(100, it.toLong()), inner) }
            entries.forEach { fat.delete(it) }
            fat.delete(innerEntry)
            fat.delete(outerEntry)
            val items = recFatScan(fat.disk)
            assertTrue(items.isNotEmpty())
            assertTrue(items.all { it.folder == "Urlaub 2024/Strand" })
            for (item in items) {
                val number = item.name!!.removePrefix("Bild Nummer ").removeSuffix(".jpg").toLong()
                assertArrayEquals(recFatJpeg(100, number), fat.disk.content(item))
            }
            assertEquals((1..30).map { "Bild Nummer $it.jpg" }.toSet(), items.map { it.name }.toSet())
        }
    }

    @Test
    fun belegteClusterDazwischenWerdenAusgelassen() {
        val fat = fat(16)
        val data = recFatJpeg(2048, 5)
        fat.nextFree = 200
        val entry = fat.file("lücke.jpg", data, at = listOf(100, 101, 104, 105))
        fat.file("dazwischen.jpg", recFatJpeg(1024, 6), at = listOf(102, 103))
        fat.delete(entry)
        val item = recFatScan(fat.disk).single()
        assertEquals(RecQuality.PARTIAL, item.quality)
        assertTrue(item.note!!.contains("andere Dateien"))
        assertArrayEquals(data, fat.disk.content(item))
    }

    @Test
    fun ueberschriebenerAnfangIstNurTeilweise() {
        val fat = fat(16)
        val data = recFatJpeg(2048, 5)
        fat.nextFree = 200
        fat.delete(fat.file("alt.jpg", data, at = listOf(100, 101, 102, 103)))
        fat.file("neu.txt", "neu".toByteArray(), at = listOf(100))
        val item = recFatScan(fat.disk).single()
        assertEquals(RecQuality.PARTIAL, item.quality)
        assertTrue(item.note!!.contains("Anfang"))
        // Der Rest liegt weiterhin an der richtigen Stelle.
        assertArrayEquals(data.copyOfRange(512, 2048), fat.disk.content(item).copyOfRange(512, 2048))
    }

    @Test
    fun ueberschriebenUndWiederGeloescht() {
        val fat = fat(16)
        fat.nextFree = 200
        fat.delete(fat.file("alt.jpg", recFatJpeg(2048, 5), at = listOf(100, 101, 102, 103)))
        fat.delete(fat.file("neu.jpg", recFatJpeg(1024, 6), at = listOf(100, 101)))
        fat.delete(fat.file("fremd.pdf", ByteArray(600) { 7 }, at = listOf(150, 151)))
        val items = recFatScan(fat.disk).associateBy { it.name }
        assertEquals(RecQuality.UNKNOWN, items.getValue("alt.jpg").quality)
        assertTrue(items.getValue("alt.jpg").note!!.contains("andere gelöschte Datei"))
        assertEquals(RecQuality.PARTIAL, items.getValue("fremd.pdf").quality)
    }

    @Test
    fun umbenannteVerschobeneUndLeereDateienZaehlenNicht() {
        val fat = fat(16)
        val folder = fat.folder("Neu")
        val data = recFatJpeg(1500, 7)
        fat.nextFree = 200
        val old = fat.file("vorher.jpg", data, at = listOf(100, 101, 102))
        fat.delete(old)
        fat.file("nachher.jpg", data, folder, at = listOf(100, 101, 102))
        fat.delete(fat.file("leer.txt", ByteArray(0)))
        assertEquals(emptyList<RecFound>(), recFatScan(fat.disk))
        // Umbenannt und dann gelöscht: nur ein Fund, mit dem richtigen Namen.
        fat.delete(fat.file("IMG_1.jpg", data, at = listOf(120, 121, 122)))
        fat.delete(fat.file(".trashed-1-IMG_1.jpg", data, at = listOf(120, 121, 122)))
        assertEquals(listOf("IMG_1.jpg"), recFatScan(fat.disk).map { it.name })
    }

    @Test
    fun genulltesHohesWortWirdAmInhaltErkannt() {
        val fat = fat(32)
        val data = recFatJpeg(3000, 8)
        fat.nextFree = 0x10000 + 500
        val folder = fat.folder("Ordner")
        val folderEntry = fat.lastFolder
        val inside = fat.file("innen.jpg", data, folder)
        val text = fat.file("text.txt", ByteArray(700) { 'a'.code.toByte() })
        val single = fat.file("aussen.jpg", recFatJpeg(900, 9))
        listOf(inside, text, single, folderEntry).forEach { fat.delete(it, dropHigh = true) }
        val items = recFatScan(fat.disk).associateBy { it.name }
        assertEquals(setOf("innen.jpg", "text.txt", "aussen.jpg"), items.keys)
        assertArrayEquals(data, fat.disk.content(items.getValue("innen.jpg")))
        assertArrayEquals(recFatJpeg(900, 9), fat.disk.content(items.getValue("aussen.jpg")))
        assertEquals("Ordner", items.getValue("innen.jpg").folder)
        assertEquals(RecQuality.UNKNOWN, items.getValue("innen.jpg").quality)
        assertTrue(items.getValue("innen.jpg").note!!.contains("Startposition"))
        assertEquals(RecQuality.UNKNOWN, items.getValue("text.txt").quality)
        assertTrue(items.getValue("text.txt").note!!.contains("nicht sicher"))
    }

    @Test
    fun stehenGebliebeneKetteWirdGenutzt() {
        val fat = fat(16)
        fat.nextFree = 200
        val data = recFatJpeg(1500, 10)
        fat.delete(fat.file("kette.jpg", data, at = listOf(100, 50, 70)), keepChain = true)
        val item = recFatScan(fat.disk).single()
        assertArrayEquals(data, fat.disk.content(item))
        assertEquals(RecQuality.GOOD, item.quality)
        assertNull(item.note)
    }

    @Test
    fun boeseNamenWerdenEntschaerft() {
        assertEquals("_", RecFatNames.clean(".."))
        assertEquals("a_b_c", RecFatNames.clean("a/b\\c"))
        assertEquals("a_gpj.exe", RecFatNames.clean("a\u202Egpj.exe"))
        assertEquals("_", RecFatNames.clean("\uD800"))
        assertEquals("", RecFatNames.extension("ohne"))
        assertNull(RecFatNames.time(0xFFFFFFFFL))
    }

    @Test(timeout = 60_000)
    fun unlesbareSektorenAbgezogenUndAbbruch() {
        val fat = fat(16)
        val data = recFatJpeg(1500, 11)
        fat.delete(fat.file("a.jpg", data))
        // Erste Kopie der Belegungstabelle defekt: Die zweite reicht.
        fat.disk.broken += fat.tableAt / 512
        val volume = RecVolumes.list(fat.disk).first()
        val sink = RecFatSinkFake()
        RecFatScanner(volume).scan(fat.disk, sink)
        assertArrayEquals(data, fat.disk.content(sink.items.single()))
        assertEquals(RecQuality.GOOD, sink.items.single().quality)
        assertTrue(sink.bad.isNotEmpty())
        assertEquals(sink.steps.sorted(), sink.steps)
        assertEquals(1000L, sink.steps.last())

        fat.disk.broken.clear()
        for (n in 0..12) RecFatScanner(volume).scan(fat.disk, RecFatSinkFake(cancelAfter = n))
        fat.disk.dead = true
        fat.disk.reads = 0
        assertTrue(recFatScan(fat.disk, volume).isEmpty())
        assertTrue(fat.disk.reads < 1000)
    }

    @Test(timeout = 60_000)
    fun ordnerImKreisEnden() {
        val fat = fat(32)
        val a = fat.folder("a")
        fat.link(a, a)
        fat.disk.put(fat.offsetOf(a) + 64, ByteArray(512 - 64) { 0x41 })
        fat.link(fat.root, fat.root)
        recFatScan(fat.disk)
    }

    /** Zufällige Fehler mit festem Startwert: kein Absturz, kein Hängen, keine Fundstelle außerhalb. */
    @Test(timeout = 240_000)
    fun zufaelligeFehlerSindHarmlos() {
        for (bits in listOf(12, 16, 32)) {
            for (seed in 0L until 250L) {
                val random = Random(seed * 100 + bits)
                val fat = if (bits == 32) RecFatBuilder(RecFatDisk(3L shl 20), 32, 5000) else fat(bits)
                val folder = fat.folder("Ordner")
                val folderEntry = fat.lastFolder
                val list = (1..6).map { fat.file("Datei $it.jpg", recFatJpeg(900, it.toLong()), if (it % 2 == 0) folder else fat.root) }
                list.forEach { fat.delete(it) }
                if (seed % 2 == 0L) fat.delete(folderEntry)
                recFatDamage(fat.disk, random)
                recFatCheckHarmless(fat.disk)
            }
        }
    }
}

internal fun recFatDamage(disk: RecFatDisk, random: Random) {
    val sectors = disk.touched()
    repeat(1 + random.nextInt(60)) {
        // Die Hälfte der Fehler trifft den Startsektor, wo sie am meisten anrichten.
        val sector = if (random.nextInt(8) == 0) 0L else sectors[random.nextInt(sectors.size)]
        val value = if (random.nextBoolean()) random.nextInt(256) else listOf(0, 1, 0x7F, 0xFF, 0xE5, 0x10)[random.nextInt(6)]
        disk.number(sector * 512 + random.nextInt(if (sector == 0L) 112 else 512), 1, value.toLong())
    }
    if (random.nextInt(4) == 0) disk.broken += sectors[random.nextInt(sectors.size)]
}

internal fun recFatCheckHarmless(disk: RecFatDisk) {
    val volumes = RecVolumes.list(disk)
    assertTrue(volumes.isNotEmpty())
    // Auch mit falschen Angaben von außen darf nichts passieren.
    val forced = RecVolume(9, "x", "FAT", 0, Long.MAX_VALUE, true)
    for (volume in volumes + forced) {
        val items = recFatScan(disk, volume)
        assertEquals(items.size, items.map { it.id }.toSet().size)
        for (item in items) {
            val extents = (item.location as RecLocation.Extents).list
            assertTrue(extents.isNotEmpty())
            assertTrue(extents.all { it.length > 0 && it.offset >= 0 && it.offset + it.length <= disk.sizeBytes })
            assertEquals(item.sizeBytes, extents.sumOf { it.length })
            assertTrue('/' !in item.name!!)
        }
    }
}
