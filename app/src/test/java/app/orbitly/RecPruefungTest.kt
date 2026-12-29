package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Paths

/** Fehler, die die unabhängige Prüfung der Wiederherstellung gefunden hat. Jeder Test schlug vor der Behebung fehl. */
class RecPruefungTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun extents(item: RecFound) = (item.location as RecLocation.Extents).list

    private fun found(
        origin: RecOrigin, quality: RecQuality, ext: String = "mp4", note: String? = null, size: Long = 1000,
        location: RecLocation = RecLocation.Extents(listOf(RecExtent(4096, size))),
    ) = RecFound("$origin", "a.$ext", ext, RecKind.VIDEO, size, origin, quality, location, note = note)

    // ---- Ehrliche Einschätzung ----

    /** Zerstückelt gespeichert, später auch die Datei dazwischen gelöscht: „am Stück“ ist dann falsch geraten. */
    @Test fun ueberschneidungFaelltAufGrossemFat32InJederReihenfolgeAuf() {
        for (photoFirst in listOf(true, false)) {
            val fat = RecFatBuilder(RecFatDisk(80L shl 20), 32, 150_000)
            val photo = { fat.file("foto.jpg", recFatJpeg(2048, 1), at = listOf(100, 101, 104, 105)) }
            val other = { fat.file("dazwischen.fil", ByteArray(1024) { 7 }, at = listOf(102, 103)) }
            val entries = if (photoFirst) listOf(photo(), other()) else listOf(other(), photo())
            entries.forEach { fat.delete(it) }
            val item = recFatScan(fat.disk).single { it.name == "foto.jpg" }
            assertEquals("Foto zuerst: $photoFirst", RecQuality.UNKNOWN, item.quality)
            assertTrue(item.note!!.contains("andere gelöschte Datei"))
        }
    }

    @Test fun ueberschriebeneDateiWirdDurchHeilenAufbauNichtWiederVollstaendig() {
        val damaged = found(RecOrigin.DELETED_ENTRY, RecQuality.PARTIAL)
        assertEquals(RecQuality.PARTIAL, RecCollector.merged(damaged, found(RecOrigin.CARVED, RecQuality.GOOD)).quality)
        val unsure = found(RecOrigin.DELETED_ENTRY, RecQuality.UNKNOWN)
        val onlyLayout = found(RecOrigin.CARVED, RecQuality.GOOD, note = "Geprüft ist nur der Aufbau.")
        assertEquals(RecQuality.UNKNOWN, RecCollector.merged(unsure, onlyLayout).quality)
        assertEquals(RecQuality.GOOD, RecCollector.merged(unsure, found(RecOrigin.CARVED, RecQuality.GOOD)).quality)
    }

    /** Fremde Daten mitten im Film fallen am Aufbau nicht auf; das muss dabeistehen. */
    @Test fun nurAmAufbauGepruefteFundeTragenEinenVorbehalt() {
        val movie = RecCarverSamples.movie("isom")
        val picture = RecCarverSamples.png()
        for ((file, reserved) in listOf(movie to true, picture to false)) {
            val item = recCarve(RecCarverMemory(file + ByteArray(4096))).items.single()
            assertEquals(RecQuality.GOOD, item.quality)
            assertEquals(item.extension, reserved, item.note != null)
        }
    }

    // ---- Bösartige Abbilder ----

    /** Jeder Sektor beginnt eine Kette, die durch alle folgenden läuft. Früher wurde quadratisch oft gelesen. */
    @Test(timeout = 60_000) fun verschachtelteKettenWerdenNichtMillionenfachGelesen() {
        val size = 24 shl 20
        val zip = ByteArray(512).also {
            byteArrayOf(0x50, 0x4B, 3, 4, 20).copyInto(it)
            for (at in listOf(18, 22)) { it[at] = (481 and 0xFF).toByte(); it[at + 1] = (481 shr 8).toByte() }
            it[26] = 1
            it[30] = 'a'.code.toByte()
        }
        val box = ByteArray(512).also { it[2] = 2; "free".toByteArray().copyInto(it, 4) }
        for (sector in listOf(zip, box)) {
            var read = 0L
            val source = object : RecBlockSource {
                override val name = "Kette"
                override val sizeBytes = size + 4096L
                override val sectorSize = 512
                override fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                    val n = minOf(length.toLong(), sizeBytes - offset).toInt()
                    for (i in 0 until n) {
                        buffer[bufferOffset + i] = if (offset + i < size) sector[((offset + i) % 512).toInt()] else 1
                    }
                    read += n
                    return n
                }
                override fun close() = Unit
            }
            val sink = object : RecSink {
                override val isCancelled get() = read > 4L shl 30
                override fun found(item: RecFound) = Unit
                override fun progress(done: Long, total: Long) = Unit
                override fun unreadable(offset: Long, length: Long) = Unit
            }
            RecCarver().scan(source, sink)
            assertTrue("gelesen: ${read shr 20} MB", read < 2L shl 30)
        }
    }

    /** Viele Einträge, die alle auf dieselbe zerstückelte Kette zeigen, dürfen den Speicher nicht füllen. */
    @Test fun abschnitteAllerFundeZusammenSindBegrenzt() {
        val disk = RecFatDisk(8L shl 30)
        val b = RecExfatBuilder(disk, 100_000, perClusterShift = 7)
        val runs = 20_000
        val chain = List(runs) { 1000 + it * 2 }
        b.chain(chain)
        repeat(200) {
            val entry = b.file("$it.bin", ByteArray(1), at = listOf(chain[0]))
            b.link(chain[0], chain[1].toLong())
            val size = runs.toLong() * b.clusterBytes - it
            disk.number(entry + 32 + 8, 8, size)
            disk.number(entry + 32 + 24, 8, size)
            b.delete(entry)
            b.link(chain[0], chain[1].toLong())
        }
        val items = recFatScan(disk)
        assertEquals(200, items.size)
        assertEquals("ein normal zerstückelter Fund bleibt ganz", runs, extents(items.first()).size)
        val total = items.sumOf { extents(it).size }
        assertTrue("Abschnitte: $total", total <= 1_100_000)
        assertEquals("Gekürztes gilt nicht als vollständig", RecQuality.PARTIAL, items.last().quality)
    }

    /** Tausende tief verschachtelte Ordner mit überlangen Pfaden. */
    @Test fun ordnerpfadeZusammenSindBegrenzt() {
        val fat = RecFatBuilder(RecFatDisk(200L shl 20), 32, 40_000, perCluster = 8)
        var folder = fat.root
        repeat(9) { folder = fat.folder("x".repeat(200) + it, folder) }
        val count = 6000
        repeat(count) { i ->
            val inner = fat.folder("Ordner $i", folder)
            fat.delete(fat.file("a$i.txt", ByteArray(10) { 65 }, inner))
        }
        val items = recFatScan(fat.disk)
        assertEquals("trotzdem alle gefunden", count, items.size)
        assertTrue(items.first().folder!!.length > 1800)
        val chars = items.sumOf { it.folder!!.length.toLong() }
        assertTrue("Zeichen: $chars", chars < 9_000_000)
    }

    // ---- Speichern ----

    private fun entry(key: Long, name: String, size: Long, location: RecLocation = RecLocation.FilePath("/x")) =
        RecEntry(key, RecFound("$key", name, "txt", RecKind.OTHER, size, RecOrigin.LEFTOVER, RecQuality.GOOD, location))

    @Test fun tausendeGleichnamigeFundeZaehlenNichtJedesMalVonVorn() {
        val dir = tmp.newFolder("viele")
        val count = 6000
        val start = System.nanoTime()
        // Obergrenze über den Abbruch, damit ein Rückfall nicht minutenlang läuft.
        val r = RecSaver(null, { ByteArrayInputStream(byteArrayOf(1)) }, isCancelled = { System.nanoTime() - start > 40_000_000_000L })
            .save(List(count) { entry(it + 1L, "folder.txt", 1) }, dir)
        assertEquals(count, r.saved)
        assertEquals(count, dir.list()!!.size)
        assertTrue(File(dir, "folder ($count).txt").isFile)
        val seconds = (System.nanoTime() - start) / 1_000_000_000.0
        assertTrue("Dauer $seconds s", seconds < 40)
    }

    @Test(timeout = 20_000) fun verknuepfungInsLeereFuehrtNichtInEineEndlosschleife() {
        val dir = tmp.newFolder("ziel")
        Files.createSymbolicLink(File(dir, "a.txt").toPath(), Paths.get(File(tmp.root, "gibt es nicht").path))
        Files.createSymbolicLink(File(dir, "b.txt" + RecSaver.PART).toPath(), Paths.get(File(tmp.root, "auch nicht").path))
        val r = RecSaver(null, { ByteArrayInputStream(byteArrayOf(1)) }).save(listOf(entry(1, "a.txt", 1), entry(2, "b.txt", 1)), dir)
        assertEquals(2, r.saved)
        assertTrue(File(dir, "a (2).txt").isFile)
        assertFalse(File(tmp.root, "gibt es nicht").exists())
    }

    /** Die Medienliste kann 0 Bytes nennen; dann sagt die Platzprüfung vorher nichts aus. */
    @Test fun unbekannteGroesseFuelltDenSpeicherNicht() {
        val dir = tmp.newFolder("voll")
        var written = 0L
        val endless = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (written > 200L shl 20) return -1
                written += len
                return len
            }
        }
        val room = RecSpace.RESERVE + (20L shl 20)
        val r = RecSaver(null, { endless }, freeBytes = { room - written }).save(listOf(entry(1, "a.txt", 0)), dir)
        assertEquals(RecSaver.FULL, r.abortReason)
        assertTrue("geschrieben: $written", written <= 32L shl 20)
        assertEquals("Teildatei weg", 0, dir.list()!!.size)
    }

    // ---- Freigabe und Privates ----

    @Test fun abgezogenerDatentraegerWirdSofortFreigegeben() {
        val inner = object : RecBlockSource {
            var closed = 0
            override val name = "Stick"
            override val sizeBytes = 1L shl 20
            override val sectorSize = 512
            override fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int = throw RecSourceGoneException("weg")
            override fun close() { closed++ }
        }
        val shared = RecSharedSource(inner, pause = {})
        try {
            shared.read(0, ByteArray(512), 0, 512)
        } catch (e: IOException) {
            assertNotNull(e.message)
        }
        assertTrue(shared.isLost)
        assertEquals(1, inner.closed)
        shared.close()
        assertEquals("nur einmal", 1, inner.closed)
    }

    @Test fun verborgenerZielordnerWirdNachNeustartNichtGenannt() {
        val secret = "/storage/emulated/0/Geheim"
        assertNull(RecPrivacy.folderToName(secret) { it == secret })
        assertEquals(secret, RecPrivacy.folderToName(secret) { false })
        assertFalse("„" in RecTexts.saveInterrupted(null))
        assertTrue("„Downloads/x“" in RecTexts.saveInterrupted("Downloads/x"))
    }

    @Test fun gruendlicheSucheVerschweigtVorhandeneDateienNicht() {
        assertTrue("nicht gelöscht" in RecTexts.THOROUGH_HELP)
    }
}
