package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FilePropsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun ordnerGroesseRekursiv() {
        val root = tmp.newFolder("a")
        java.io.File(root, "x.txt").writeText("12345")
        val sub = java.io.File(root, "sub").also { it.mkdir() }
        java.io.File(sub, "y.bin").writeBytes(ByteArray(100))
        val d = FileProps.details(root)
        assertTrue(d.isDir)
        assertEquals(105L, d.size)
        assertEquals(2, d.fileCount)
        assertEquals(1, d.dirCount)
        assertEquals("Ordner", d.type)
    }

    @Test
    fun dateiDetails() {
        val f = tmp.newFile("Bild.JPG").also { it.writeBytes(ByteArray(10)) }
        val d = FileProps.details(f)
        assertEquals(10L, d.size)
        assertEquals("Bild (JPEG)", d.type)
        assertTrue(d.canRead)
        assertFalse(d.hidden)
        assertEquals(1, d.fileCount)
    }

    @Test
    fun typen() {
        assertEquals("Datei", FileProps.typeOf("README", false))
        assertEquals("XYZ-Datei", FileProps.typeOf("a.xyz", false))
        assertEquals("PDF-Dokument", FileProps.typeOf("a.pdf", false))
    }

    @Test
    fun groessenFormat() {
        assertEquals("500 B", FileProps.formatSize(500))
        assertEquals("1,0 KB", FileProps.formatSize(1024))
        assertEquals("1,5 MB", FileProps.formatSize(1536 * 1024L))
    }

    @Test
    fun berechtigungstext() {
        val f = tmp.newFile("p.txt")
        assertTrue(FileProps.permissionText(FileProps.details(f)).startsWith("r"))
        assertEquals("Lesen und ändern", FileProps.accessText(FileProps.details(f)))
    }

    @Test
    fun pruefsummenBekannteWerte() {
        val f = tmp.newFile("abc.txt").also { it.writeText("abc") }
        val r = FileProps.checksums(f)!!
        assertEquals("900150983cd24fb0d6963f7d28e17f72", r[HashAlgo.MD5])
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", r[HashAlgo.SHA1])
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", r[HashAlgo.SHA256])
    }

    @Test
    fun pruefsummeLeereDatei() {
        val f = tmp.newFile("leer")
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", FileProps.checksums(f, listOf(HashAlgo.MD5))!![HashAlgo.MD5])
    }

    @Test
    fun fortschrittUndAbbruch() {
        val f = tmp.newFile("gross").also { it.writeBytes(ByteArray(200_000)) }
        val calls = mutableListOf<Long>()
        FileProps.checksums(f, listOf(HashAlgo.MD5), onProgress = { d, t -> calls.add(d); assertEquals(200_000L, t) })
        assertEquals(0L, calls.first())
        assertEquals(200_000L, calls.last())
        assertNull(FileProps.checksums(f, isCancelled = { true }))
    }
}
