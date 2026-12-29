package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Runde 18: Entpacken und Packen verlieren keine vorhandenen Dateien. */
class ArchiveR18Test {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun zip(vararg e: Pair<String, String>, stored: Boolean = false): File {
        val f = tmp.newFile("t${System.nanoTime()}.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            for ((n, c) in e) {
                val entry = ZipEntry(n)
                if (stored) {
                    entry.method = ZipEntry.STORED
                    entry.size = c.length.toLong()
                    entry.crc = CRC32().also { it.update(c.toByteArray()) }.value
                }
                z.putNextEntry(entry); z.write(c.toByteArray()); z.closeEntry()
            }
        }
        return f
    }

    private fun tar(vararg e: Pair<String, String>): File {
        val f = tmp.newFile("t${System.nanoTime()}.tar")
        f.outputStream().use { o ->
            for ((n, c) in e) {
                val h = ByteArray(512)
                n.toByteArray().copyInto(h)
                "%011o".format(c.length).toByteArray().copyInto(h, 124)
                h[156] = '0'.code.toByte()
                "ustar".toByteArray().copyInto(h, 257)
                o.write(h); o.write(c.toByteArray().copyOf(512))
            }
            o.write(ByteArray(1024))
        }
        return f
    }

    private fun replaceAll(cancelled: () -> Boolean = { false }) =
        ExtractOptions(onConflict = { ConflictAction.REPLACE }, isCancelled = cancelled)

    @Test
    fun fehlerNachDemErsetzenStelltDieAlteDateiWiederHer() {
        for (archive in listOf(zip("a.txt" to "neu", "n.txt" to "neu", "../boese" to "x"), tar("a.txt" to "neu", "n.txt" to "neu", "../boese" to "x"))) {
            val d = tmp.newFolder()
            File(d, "a.txt").writeText("alt")
            try { ArchiveTools.extract(archive, d, replaceAll()); fail() } catch (e: ArchiveException) { }
            assertEquals("alt", File(d, "a.txt").readText())
            assertEquals(listOf("a.txt"), d.list()!!.toList())
        }
    }

    @Test
    fun abbruchNachDemErsetzenStelltDieAlteDateiWiederHer() {
        val d = tmp.newFolder()
        File(d, "a.txt").writeText("alt")
        val replaced = { File(d, "a.txt").readText() == "neu" }
        try { ArchiveTools.extract(zip("a.txt" to "neu", "b.txt" to "neu"), d, replaceAll(replaced)); fail() } catch (e: ArchiveCancelledException) { }
        assertEquals("alt", File(d, "a.txt").readText())
        assertEquals(listOf("a.txt"), d.list()!!.toList())
    }

    @Test
    fun ersetzenGelingtOhneReste() {
        val d = tmp.newFolder()
        File(d, "a.txt").writeText("alt")
        ArchiveTools.extract(zip("a.txt" to "neu", "b.txt" to "neu"), d, replaceAll())
        assertEquals("neu", File(d, "a.txt").readText())
        assertEquals(setOf("a.txt", "b.txt"), d.list()!!.toSet())
    }

    @Test
    fun partDateienBleibenErhalten() {
        val d = tmp.newFolder()
        File(d, "a.part").writeText("eigene Datei")
        ArchiveTools.extract(zip("a" to "1", "b.part" to "2", "b" to "3"), d, ExtractOptions(onConflict = { ConflictAction.RENAME }))
        assertEquals("eigene Datei", File(d, "a.part").readText())
        assertEquals("2", File(d, "b.part").readText())
        assertEquals("3", File(d, "b").readText())
    }

    @Test
    fun beschaedigterInhaltErsetztNichts() {
        val z = zip("a.txt" to "UNVERSEHRT", stored = true)
        val bytes = z.readBytes()
        val at = String(bytes, Charsets.ISO_8859_1).indexOf("UNVERSEHRT")
        bytes[at] = 'X'.code.toByte()
        z.writeBytes(bytes)
        val d = tmp.newFolder()
        File(d, "a.txt").writeText("alt")
        try { ArchiveTools.extract(z, d, replaceAll()); fail() } catch (e: ArchiveException) {
            assertTrue(e.message!!, "beschädigt" in e.message!!)
        }
        assertEquals("alt", File(d, "a.txt").readText())
    }

    @Test
    fun linkImZielFuehrtNichtHinaus() {
        val d = tmp.newFolder(); val outside = tmp.newFolder()
        java.nio.file.Files.createSymbolicLink(File(d, "l").toPath(), outside.toPath())
        for (a in listOf(zip("l/x" to "1"), tar("l/x" to "1"))) {
            try { ArchiveTools.extract(a, d, replaceAll()); fail() } catch (e: ArchiveException) { }
            assertEquals(0, outside.list()!!.size)
        }
    }

    @Test
    fun punktPunktInAllenArtenAbgelehnt() {
        for (n in listOf("../x", "a/../../x", "..\\x", "a/b/../../../x")) {
            val d = File(tmp.newFolder(), "ziel")
            for (a in listOf(zip(n to "1"), tar(n to "1"))) {
                try { ArchiveTools.extract(a, d, replaceAll()); fail(n) } catch (e: ArchiveException) { }
                assertFalse(File(d.parentFile, "x").exists())
            }
        }
    }

    @Test
    fun unsinnigeGroesseImTarGibtKlareMeldung() {
        val t = tar("a" to "1")
        val b = t.readBytes()
        b[156] = 'L'.code.toByte()
        b[124] = 0x80.toByte()
        for (i in 125 until 136) b[i] = 0xff.toByte()
        t.writeBytes(b)
        try { ArchiveTools.extract(t, tmp.newFolder()); fail() } catch (e: ArchiveException) {
            assertTrue(e.message!!, "beschädigt" in e.message!!)
        }
    }

    @Test
    fun zipErsetztErstWennFertigUndLaesstPartDateienInRuhe() {
        val s = tmp.newFolder("s"); File(s, "f").writeText("1")
        val z = File(tmp.root, "z.zip").also { it.writeText("altes Archiv") }
        val part = File(tmp.root, "z.zip.part").also { it.writeText("eigene Datei") }
        try { ArchiveTools.createZip(listOf(s), z, isCancelled = { true }); fail() } catch (e: ArchiveCancelledException) { }
        assertEquals("altes Archiv", z.readText())
        assertEquals("eigene Datei", part.readText())
        ArchiveTools.createZip(listOf(s), z)
        assertEquals(listOf("s/", "s/f"), ArchiveTools.list(z).map { it.name })
        assertEquals("eigene Datei", part.readText())
    }

    @Test
    fun fehlendeQuelleGibtKeinScheinbarVollstaendigesArchiv() {
        val s = tmp.newFolder("s"); File(s, "f").writeText("1")
        val z = File(tmp.root, "z.zip")
        try { ArchiveTools.createZip(listOf(s, File(tmp.root, "weg")), z); fail() } catch (e: ArchiveException) { }
        assertFalse(z.exists())
    }

    @Test
    fun unlesbarerOrdnerGibtKeinScheinbarVollstaendigesArchiv() {
        val s = tmp.newFolder("s"); val locked = File(s, "zu").also { it.mkdirs() }
        locked.setReadable(false)
        try {
            assumeTrue(locked.listFiles() == null) // als root ist alles lesbar
            try { ArchiveTools.createZip(listOf(s), File(tmp.root, "z.zip")); fail() } catch (e: ArchiveException) { }
            assertFalse(File(tmp.root, "z.zip").exists())
        } finally {
            locked.setReadable(true)
        }
    }
}
