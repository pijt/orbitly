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
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipOutputStream

/** Runde 9 (Agent L): Entpacker/ZIP – Namen, Zip-Slip, Grenzen, Zeichensatz, Fehlertexte. */
class ArchiveR9Test {
    @get:Rule val tmp = TemporaryFolder()

    private fun zipWith(cs: Charset, vararg e: Pair<String, String>): File {
        val f = tmp.newFile("t${System.nanoTime()}.zip")
        ZipOutputStream(f.outputStream(), cs).use { z ->
            for ((n, c) in e) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
        }
        return f
    }

    // ---- Namen
    @Test fun ordnerNameAusArchivname() {
        assertEquals("a", FileManagerStateLogic.extractFolderName("a.tar.gz"))
        assertEquals("a", FileManagerStateLogic.extractFolderName("a.TAR.GZ"))
        assertEquals("b", FileManagerStateLogic.extractFolderName("b.zip"))
        assertEquals("Mein Archiv äöü", FileManagerStateLogic.extractFolderName("Mein Archiv äöü.zip"))
        assertEquals("c", FileManagerStateLogic.extractFolderName("c.tgz"))
        assertEquals("x.y", FileManagerStateLogic.extractFolderName("x.y.zip"))
    }

    @Test fun eindeutigerName() {
        val d = tmp.newFolder("u")
        File(d, "a b.txt").writeText("1")
        assertEquals("a b (1).txt", ArchiveTools.uniqueName(File(d, "a b.txt")).name)
        assertEquals("a b (3).txt", FileNaming.unique("a b.txt") { it == "a b.txt" || it == "a b (2).txt" })
    }

    // ---- Zip-Slip
    @Test fun zipSlipVarianten() {
        val dest = tmp.newFolder("d")
        for (bad in listOf("../x", "a/../../x", "..\\x", "a\\..\\..\\x")) {
            try { ArchiveTools.safeResolve(dest, bad); fail(bad) } catch (e: ArchiveException) {
                assertTrue(e.message!!.contains("Unsicherer Pfad"))
            }
        }
    }

    @Test fun absolutePfadeLandenImZielordner() {
        val dest = tmp.newFolder("d2")
        val f = ArchiveTools.safeResolve(dest, "/etc/passwd")
        assertTrue(f.path.startsWith(dest.canonicalPath + File.separator))
        assertEquals(File(dest.canonicalFile, "ä ö/ü ß.txt"), ArchiveTools.safeResolve(dest, "ä ö/./ü ß.txt"))
    }

    @Test fun zipSlipImArchivRaeumtAuf() {
        val z = zipWith(Charsets.UTF_8, "ok.txt" to "1", "../boese.txt" to "2")
        val dest = File(tmp.root, "o")
        try { ArchiveTools.extract(z, dest); fail() } catch (e: ArchiveException) { }
        assertFalse(File(dest, "ok.txt").exists())
        assertFalse(File(tmp.root, "boese.txt").exists())
    }

    // ---- Grenzen
    @Test fun standardGrenzenSindGrosszuegig() {
        val l = ExtractLimits()
        assertTrue(l.maxBytes > 4L * 1024 * 1024 * 1024)
        assertTrue(l.maxEntries > 100_000)
    }

    @Test fun grenzenMeldenGrundAufDeutsch() {
        val z = zipWith(Charsets.UTF_8, "a" to "12345", "b" to "67890")
        try {
            ArchiveTools.extract(z, File(tmp.root, "g1"), ExtractOptions(limits = ExtractLimits(maxBytes = 7)))
            fail()
        } catch (e: ArchiveException) { assertTrue(e.message!!, e.message!!.contains("zu groß")) }
        try {
            ArchiveTools.extract(z, File(tmp.root, "g2"), ExtractOptions(limits = ExtractLimits(maxEntries = 1)))
            fail()
        } catch (e: ArchiveException) { assertTrue(e.message!!, e.message!!.contains("zu viele Einträge")) }
        // Fehlschlag legt keinen leeren Zielordner zurück
        assertFalse(File(tmp.root, "g1").exists())
        assertFalse(File(tmp.root, "g2").exists())
    }

    @Test fun groessenText() {
        assertEquals("512 Bytes", ArchiveErrors.formatBytes(512))
        assertTrue(ArchiveErrors.formatBytes(64L * 1024 * 1024 * 1024).endsWith("GB"))
    }

    // ---- Zeichensatz
    @Test fun legacyWahl() {
        // Bytes 0x80..0x9F (als ISO-Zeichen) -> DOS-Zeichensatz, sonst Latin-1
        assertEquals(Charsets.ISO_8859_1, ArchiveCharset.legacy(listOf("Größe.txt")))
        val dos = ArchiveCharset.legacy(listOf("M\u0081ller.txt"))
        if (Charset.isSupported("IBM850")) assertTrue(dos.name(), dos.name().contains("850"))
        assertTrue(ArchiveCharset.hasBrokenNames(listOf("a", "b�c")))
        assertFalse(ArchiveCharset.hasBrokenNames(listOf("ä", "b c")))
    }

    @Test fun dosNamenWerdenRichtigEntpackt() {
        assumeTrue(Charset.isSupported("IBM850"))
        val z = zipWith(Charset.forName("IBM850"), "Müller äöü/Größe.txt" to "inhalt")
        val names = ArchiveTools.list(z).map { it.name }
        assertEquals(listOf("Müller äöü/Größe.txt"), names)
        val dest = tmp.newFolder("dos")
        ArchiveTools.extract(z, dest)
        assertEquals("inhalt", File(dest, "Müller äöü/Größe.txt").readText())
    }

    @Test fun latin1NamenWerdenRichtigEntpackt() {
        val z = zipWith(Charsets.ISO_8859_1, "Größe Übersicht.txt" to "x")
        val dest = tmp.newFolder("l1")
        ArchiveTools.extract(z, dest)
        assertEquals("x", File(dest, "Größe Übersicht.txt").readText())
    }

    @Test fun utf8NamenBleibenUnveraendert() {
        val z = zipWith(Charsets.UTF_8, "Ä Ö/ü ß.txt" to "x")
        assertEquals(listOf("Ä Ö/ü ß.txt"), ArchiveTools.list(z).map { it.name })
    }

    // ---- ZIP erstellen
    @Test fun zipMitUmlautenUndLeerzeichen() {
        val src = tmp.newFolder("Mein Ordner")
        File(src, "Unter Ordner").mkdirs()
        File(src, "Unter Ordner/Größe äöü.txt").writeText("eins")
        File(src, "Übersicht.txt").writeText("zwei")
        val zip = File(tmp.root, "Ergebnis Archiv.zip")
        ArchiveTools.createZip(listOf(src), zip)
        assertFalse(File(tmp.root, "Ergebnis Archiv.zip.part").exists())
        val dest = tmp.newFolder("out")
        ArchiveTools.extract(zip, dest)
        assertEquals("eins", File(dest, "Mein Ordner/Unter Ordner/Größe äöü.txt").readText())
        assertEquals("zwei", File(dest, "Mein Ordner/Übersicht.txt").readText())
    }

    @Test fun abbruchBeimZippenHinterlaesstNichts() {
        val src = tmp.newFolder("s")
        File(src, "a.txt").writeText("x".repeat(1000))
        val zip = File(tmp.root, "abbruch.zip")
        try {
            ArchiveTools.createZip(listOf(src), zip, progress = { _, _, _ -> throw java.util.concurrent.CancellationException("Abgebrochen") })
            fail()
        } catch (e: java.util.concurrent.CancellationException) { }
        assertFalse(zip.exists())
        assertFalse(File(tmp.root, "abbruch.zip.part").exists())
    }

    // ---- Fehlertexte
    @Test fun kaputteDateiGibtDeutschenGrund() {
        val f = tmp.newFile("kaputt.zip")
        f.writeText("das ist kein zip")
        try { ArchiveTools.extract(f, File(tmp.root, "k")); fail() } catch (e: ArchiveException) {
            assertTrue(e.message!!, e.message!!.startsWith("kaputt.zip: "))
            assertTrue(e.message!!, e.message!!.contains("kein gültiges ZIP"))
        }
        assertFalse(File(tmp.root, "k").exists())
    }

    @Test fun fehlertexteSindDeutsch() {
        fun d(t: Throwable) = ArchiveErrors.describe(t, "x.zip")
        assertTrue(d(ZipException("Invalid General Purpose Bit Flag: 1")).contains("passwortgeschützt"))
        assertTrue(d(ZipException("encrypted ZIP entry not supported")).contains("passwortgeschützt"))
        assertTrue(d(java.io.IOException("write failed: ENOSPC (No space left on device)")).contains("Speicherplatz"))
        assertTrue(d(java.io.IOException("open failed: ENAMETOOLONG (File name too long)")).contains("zu lang"))
        assertTrue(d(java.io.FileNotFoundException("/a/b (Permission denied)")).contains("Berechtigung"))
        assertTrue(d(ZipException("invalid entry CRC")).contains("beschädigt"))
        assertTrue(d(java.io.EOFException("Unexpected end of ZLIB input stream")).contains("abgeschnitten"))
        assertTrue(d(java.io.IOException("Not in GZIP format")).contains("GZIP"))
    }

    @Test fun abbruchWirdNichtUebersetzt() {
        val c = ArchiveCancelledException()
        assertTrue(ArchiveErrors.wrap(c, "x") === c)
        val k = java.util.concurrent.CancellationException("Abgebrochen")
        assertTrue(ArchiveErrors.wrap(k, "x") === k)
    }

    // ---- Auswahl
    @Test fun teilAuswahlMitLeerzeichen() {
        assertTrue(ArchiveTools.entrySelected("Mein Ordner/a b.txt", setOf("Mein Ordner/")))
        assertTrue(ArchiveTools.entrySelected("./a b.txt", setOf("a b.txt")))
        assertFalse(ArchiveTools.entrySelected("Mein Ordner2/a.txt", setOf("Mein Ordner")))
    }
}
