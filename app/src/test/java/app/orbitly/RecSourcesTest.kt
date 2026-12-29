package app.orbitly

import app.orbitly.RecSourceLogic.Place
import app.orbitly.RecSourceLogic.VolumeKind
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecSourcesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun image(bytes: ByteArray): RecBufferedSource {
        val file = RandomAccessFile(folder.newFile().apply { writeBytes(bytes) }, "r")
        return RecBufferedSource("Abbild", RecImageChannelReader(file.channel, file), bufferSize = 1024)
    }

    // ---- Puffer und Abbild ----

    @Test fun abbildMitKrummerLaenge() {
        val bytes = ByteArray(5000) { (it * 13).toByte() }
        val source = image(bytes)
        val out = ByteArray(6000)
        assertEquals(5000, source.read(0, out, 0, 6000))
        assertArrayEquals(bytes, out.copyOf(5000))
        assertEquals(3, source.read(4997, out, 5, 100))
        assertEquals(-1, source.read(5000, out, 0, 1))
        assertEquals(0, source.read(0, out, 0, 0))
        assertTrue(runCatching { source.read(-1, out, 0, 1) }.isFailure)
        assertTrue(runCatching { source.read(0, out, 5999, 2) }.isFailure)
        source.close()
    }

    @Test fun leereDateiIstNichtWahlfreiLesbar() {
        RandomAccessFile(folder.newFile(), "r").use { assertFalse(RecImageChannelReader.isRandomAccess(it.channel)) }
        val full = folder.newFile().apply { writeBytes(byteArrayOf(1)) }
        RandomAccessFile(full, "r").use { assertTrue(RecImageChannelReader.isRandomAccess(it.channel)) }
    }

    @Test fun defekterBereichKostetNurWenigeVersuche() {
        var calls = 0
        val source = RecBufferedSource("Test", object : RecRawReader {
            override val sizeBytes = 512L * 10_000
            override val sectorSize = 512
            override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int) {
                calls++
                assertEquals(0L, offset % 512)
                if (offset + length > 512 * 100 && offset < 512 * 2100) throw IOException("defekt")
            }
            override fun close() = Unit
        })
        val b = ByteArray(512)
        var bad = 0
        for (s in 0 until 10_000L) if (runCatching { source.read(s * 512, b, 0, 512) }.isFailure) bad++
        assertEquals(2000, bad)
        assertTrue("$calls Versuche", calls < 2200)
    }

    // ---- Kennungen ----

    private fun fat32(serial: Long) = ByteArray(512).also { b ->
        "FAT32".toByteArray().copyInto(b, 82)
        b[66] = 0x29
        for (i in 0 until 4) b[67 + i] = (serial ushr (8 * i)).toByte()
        b[510] = 0x55
        b[511] = 0xAA.toByte()
    }

    @Test fun kennungOhneUndMitPartitionstabelle() {
        assertEquals(RecImageVolumeIds(setOf("1A2B-3C4D"), true), RecImageVolumeIds.of(image(fat32(0x1A2B3C4D))))
        val disk = ByteArray(512 * 20)
        disk[510] = 0x55
        disk[511] = 0xAA.toByte()
        disk[446 + 4] = 0x0C
        disk[446 + 8] = 8
        fat32(0x00010002).copyInto(disk, 512 * 8)
        assertEquals(RecImageVolumeIds(setOf("0001-0002"), true), RecImageVolumeIds.of(image(disk)))
        disk[462 + 4] = 0x83.toByte()
        disk[462 + 8] = 0xFF.toByte() // zeigt hinter das Ende
        assertEquals(RecImageVolumeIds(setOf("0001-0002"), false), RecImageVolumeIds.of(image(disk)))
    }

    @Test fun unbekannterInhaltIstUnvollstaendig() {
        assertFalse(RecImageVolumeIds.of(image(ByteArray(4096))).complete)
        assertFalse(RecImageVolumeIds.of(image(ByteArray(100))).complete)
    }

    // ---- Zuordnung ----

    @Test fun pfadeWerdenEingeordnet() {
        assertEquals(Place.Internal, RecSourceLogic.place("/storage/emulated/0/Download/x"))
        assertEquals(Place.Internal, RecSourceLogic.place("/data/user/0/app.orbitly/files"))
        assertEquals(Place.Removable("1A2B-3C4D"), RecSourceLogic.place("/storage/1A2B-3C4D/Bilder"))
        assertEquals(Place.Removable("1A2B-3C4D"), RecSourceLogic.place("/mnt/media_rw/1A2B-3C4D"))
        for (p in listOf("/", "/storage", "/storage/self", "/database/x", "/storage/1A2B-3C4D/../emulated/0", "/tmp/x")) {
            assertEquals(p, Place.Unknown, RecSourceLogic.place(p))
        }
    }

    @Test fun artDesWechselspeichers() {
        assertEquals(VolumeKind.SD, RecSourceLogic.volumeKind(179, "USB-Stick", true))
        assertEquals(VolumeKind.USB, RecSourceLogic.volumeKind(8, "FOTOS", true))
        assertEquals(VolumeKind.USB, RecSourceLogic.volumeKind(null, "USB-Speichergerät", true))
        assertEquals(VolumeKind.UNKNOWN, RecSourceLogic.volumeKind(null, "FOTOS", true))
        assertEquals(VolumeKind.SD, RecSourceLogic.volumeKind(null, "FOTOS", false))
    }

    @Test fun karteWirdNachUmsteckenWiedererkannt() {
        val memory = RecSourceMemory()
        memory.remember("usb:0001:0002", RecImageVolumeIds(setOf("1A2B-3C4D"), true))
        assertEquals("usb:0001:0002", memory.idFor("1a2b-3c4d", VolumeKind.SD, 1, emptyList()))
        assertEquals("sdcard:FFFF-0000", memory.idFor("FFFF-0000", VolumeKind.SD, 1, emptyList()))
        memory.remember("sdcard:1A2B-3C4D", RecImageVolumeIds(setOf("1A2B-3C4D"), true))
        assertNull("zwei Quellen, nicht eindeutig", memory.idFor("1A2B-3C4D", VolumeKind.SD, 1, emptyList()))
    }

    @Test fun unsicheresWirdNull() {
        val key = RecSourceLogic.usbKey(1, 2)
        val memory = RecSourceMemory()
        assertEquals(key, memory.idFor("A", VolumeKind.USB, 0, listOf(key)))
        assertNull(memory.idFor("A", VolumeKind.USB, 0, listOf(key, "usb:0003:0004")))
        assertNull(memory.idFor("A", VolumeKind.SD, 2, emptyList()))
        assertNull(memory.idFor("A", VolumeKind.UNKNOWN, 1, listOf(key)))
        assertNull(memory.idFor("A", null, 1, listOf(key)))
        memory.markAmbiguous(key)
        assertNull(memory.idFor("A", VolumeKind.USB, 0, listOf(key)))
        memory.remember("x", RecImageVolumeIds(emptySet(), false))
        assertNull("eine Quelle ohne Kennung", memory.idFor("A", VolumeKind.SD, 1, emptyList()))
    }

    @Test fun fachInDerKennung() {
        assertEquals("usb:0001:0002" to null, RecSourceLogic.splitSlot("usb:0001:0002"))
        assertEquals("usb:0001:0002" to 3, RecSourceLogic.splitSlot(RecSourceLogic.slotId("usb:0001:0002", 3)))
    }

    // ---- Kopieren über die Shell ----

    private fun cat(file: File) = ProcessBuilder("cat", "--", file.path).start()

    @Test fun kopiertBinaerBytegenau() {
        val bytes = ByteArray(300_000) { (it * 31 + it / 256).toByte() }
        val file = File(folder.root, "a b;\$(id) ü.bin").apply { writeBytes(bytes) }
        val out = ByteArrayOutputStream()
        assertEquals(300_000L, RecShellCopy.copy(cat(file), out, { false }))
        assertArrayEquals(bytes, out.toByteArray())
    }

    @Test fun fehlerDesBefehlsIstEinFehler() {
        val e = runCatching { RecShellCopy.copy(cat(File(folder.root, "fehlt")), ByteArrayOutputStream(), { false }) }
        assertTrue(e.exceptionOrNull() is IOException)
        val partial = ProcessBuilder("sh", "-c", "printf abc; exit 1").start()
        assertTrue(runCatching { RecShellCopy.copy(partial, ByteArrayOutputStream(), { false }) }.exceptionOrNull() is IOException)
    }

    @Test(timeout = 10_000) fun abbruchUndStillstandBeendenDenProzess() {
        val start = System.nanoTime()
        val cancelled = ProcessBuilder("sleep", "60").start()
        assertEquals(0L, RecShellCopy.copy(cancelled, ByteArrayOutputStream(), { System.nanoTime() - start > 300_000_000 }))
        cancelled.waitFor()
        val stalled = ProcessBuilder("sleep", "60").start()
        val e = runCatching { RecShellCopy.copy(stalled, ByteArrayOutputStream(), { false }, stallMs = 200) }
        assertTrue(e.exceptionOrNull() is IOException)
        stalled.waitFor()
    }

    @Test fun shellPfadeWerdenGeprueft() {
        assertTrue(RecShellCopy.isAllowedPath("/storage/emulated/0/Android/data/x/a.jpg"))
        for (p in listOf("", "a", "-n", "/", "/dev/zero", "//dev/zero", "/./proc/kmsg", "/sys/x", "/storage/../dev/zero", "/a\u0000b")) {
            assertFalse(p, RecShellCopy.isAllowedPath(p))
        }
    }
}
