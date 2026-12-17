package app.orbitly

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** ZIP erstellen und wieder entpacken mit den App-Funktionen, auf einem echten (Emulator-)Android. */
@RunWith(AndroidJUnit4::class)
class ArchiveZipTest {
    private lateinit var work: File

    @Before
    fun setUp() {
        work = File(TestUtil.context.cacheDir, "orb-zip-${System.nanoTime()}").also { it.mkdirs() }
    }

    @After
    fun tearDown() {
        work.deleteRecursively()
    }

    @Test
    fun zipErstellenUndEntpacken() {
        val src = File(work, "Mein Ordner").also { it.mkdirs() }
        File(src, "Unter Ordner").mkdirs()
        File(src, "Unter Ordner/Größe äöü.txt").writeText("eins")
        File(src, "Übersicht Bericht.txt").writeText("zwei")
        File(src, "Leerer Ordner").mkdirs()

        val zip = File(work, "Ergebnis Archiv.zip")
        ArchiveTools.createZip(listOf(src), zip)
        assertTrue(zip.isFile && zip.length() > 0)
        assertTrue(!File(work, "Ergebnis Archiv.zip.part").exists())

        val names = ArchiveTools.list(zip).map { it.name }
        assertTrue(names.toString(), "Mein Ordner/Unter Ordner/Größe äöü.txt" in names)
        assertTrue(names.toString(), "Mein Ordner/Übersicht Bericht.txt" in names)

        val dest = File(work, "Ziel").also { it.mkdirs() }
        ArchiveTools.extract(zip, dest)
        assertEquals("eins", File(dest, "Mein Ordner/Unter Ordner/Größe äöü.txt").readText())
        assertEquals("zwei", File(dest, "Mein Ordner/Übersicht Bericht.txt").readText())
        assertTrue(File(dest, "Mein Ordner/Leerer Ordner").isDirectory)

        // Teil-Entpacken: nur der Unterordner
        val teil = File(work, "Teil").also { it.mkdirs() }
        ArchiveTools.extractSelected(zip, teil, setOf("Mein Ordner/Unter Ordner/"))
        assertEquals("eins", File(teil, "Mein Ordner/Unter Ordner/Größe äöü.txt").readText())
        assertTrue(!File(teil, "Mein Ordner/Übersicht Bericht.txt").exists())
    }

    @Test
    fun altesArchivMitDosNamenWirdLesbar() {
        assumeTrue(Charset.isSupported("IBM850"))
        val zip = File(work, "alt.zip")
        ZipOutputStream(zip.outputStream(), Charset.forName("IBM850")).use { z ->
            z.putNextEntry(ZipEntry("Müller äöü/Größe Datei.txt")); z.write("inhalt".toByteArray()); z.closeEntry()
        }
        val dest = File(work, "AltZiel").also { it.mkdirs() }
        ArchiveTools.extract(zip, dest)
        assertEquals("inhalt", File(dest, "Müller äöü/Größe Datei.txt").readText())
    }
}
