package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveToolsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun sampleTree(): File {
        val root = tmp.newFolder("src")
        File(root, "a.txt").writeText("Hallo")
        File(root, "sub").mkdirs()
        File(root, "sub/b.txt").writeText("Welt äöü")
        File(root, "leer").mkdirs()
        return root
    }

    private fun tarHeader(name: String, size: Int, type: Char = '0'): ByteArray {
        val h = ByteArray(512)
        name.toByteArray().copyInto(h)
        "0000644".toByteArray().copyInto(h, 100)
        String.format("%011o", size).toByteArray().copyInto(h, 124)
        String.format("%011o", 0).toByteArray().copyInto(h, 136)
        h[156] = type.code.toByte()
        "ustar".toByteArray().copyInto(h, 257)
        return h
    }

    private fun tarBytes(files: List<Pair<String, ByteArray>>): ByteArray {
        val o = ByteArrayOutputStream()
        for ((n, d) in files) {
            o.write(tarHeader(n, d.size))
            o.write(d)
            o.write(ByteArray((512 - d.size % 512) % 512))
        }
        o.write(ByteArray(1024))
        return o.toByteArray()
    }

    @Test fun zipRoundTrip() {
        val src = sampleTree()
        val zip = File(tmp.root, "out.zip")
        val steps = ArrayList<Long>()
        ArchiveTools.createZip(listOf(src), zip, progress = { d, _, _ -> steps.add(d) })
        assertTrue(steps.isNotEmpty())
        val names = ArchiveTools.list(zip).map { it.name }
        assertTrue("src/a.txt" in names)
        assertTrue("src/sub/b.txt" in names)
        assertTrue("src/leer/" in names)
        val dest = tmp.newFolder("dest")
        ArchiveTools.extract(zip, dest)
        assertEquals("Hallo", File(dest, "src/a.txt").readText())
        assertEquals("Welt äöü", File(dest, "src/sub/b.txt").readText())
        assertTrue(File(dest, "src/leer").isDirectory)
    }

    @Test fun zipTargetInsideSourceIsNotPacked() {
        val src = sampleTree()
        val zip = File(src, "self.zip")
        ArchiveTools.createZip(listOf(src), zip)
        assertFalse(ArchiveTools.list(zip).any { it.name.endsWith("self.zip") })
    }

    @Test fun zipSlipIsRejected() {
        val zip = File(tmp.root, "evil.zip")
        ZipOutputStream(zip.outputStream()).use {
            it.putNextEntry(ZipEntry("../evil.txt"))
            it.write("x".toByteArray())
            it.closeEntry()
        }
        val dest = tmp.newFolder("d")
        try {
            ArchiveTools.extractZip(zip, File(dest, "inner"))
            fail("ArchiveException erwartet")
        } catch (e: ArchiveException) {
            assertFalse(File(dest, "evil.txt").exists())
        }
    }

    @Test fun tarSlipIsRejected() {
        val tar = File(tmp.root, "evil.tar")
        tar.writeBytes(tarBytes(listOf("../../evil.txt" to "x".toByteArray())))
        try {
            ArchiveTools.extractTar(tar, tmp.newFolder("t"))
            fail("ArchiveException erwartet")
        } catch (e: ArchiveException) { }
    }

    @Test fun tarListAndExtract() {
        val big = ByteArray(1300) { (it % 251).toByte() }
        val tar = File(tmp.root, "x.tar")
        tar.writeBytes(tarBytes(listOf("dir/a.txt" to "Hallo".toByteArray(), "dir/big.bin" to big)))
        val list = ArchiveTools.list(tar)
        assertEquals(listOf("dir/a.txt", "dir/big.bin"), list.map { it.name })
        assertEquals(1300L, list[1].size)
        val dest = tmp.newFolder("o")
        ArchiveTools.extract(tar, dest)
        assertEquals("Hallo", File(dest, "dir/a.txt").readText())
        assertTrue(big.contentEquals(File(dest, "dir/big.bin").readBytes()))
    }

    @Test fun tarGzExtract() {
        val tar = tarBytes(listOf("n.txt" to "gz-inhalt".toByteArray()))
        val f = File(tmp.root, "x.tar.gz")
        GZIPOutputStream(f.outputStream()).use { it.write(tar) }
        assertEquals(ArchiveTools.Kind.TAR_GZ, ArchiveTools.detect(f))
        assertEquals(listOf("n.txt"), ArchiveTools.list(f).map { it.name })
        val dest = tmp.newFolder("g")
        ArchiveTools.extract(f, dest)
        assertEquals("gz-inhalt", File(dest, "n.txt").readText())
    }

    @Test fun gzSingleFile() {
        val f = File(tmp.root, "notiz.txt.gz")
        GZIPOutputStream(f.outputStream()).use { it.write("einzeln".toByteArray()) }
        assertEquals(ArchiveTools.Kind.GZ, ArchiveTools.detect(f))
        val dest = tmp.newFolder("s")
        val out = ArchiveTools.extractGz(f, dest)
        assertEquals("notiz.txt", out.name)
        assertEquals("einzeln", out.readText())
    }

    @Test fun tarLongNameGnu() {
        val longName = "a/" + "x".repeat(150) + ".txt"
        val data = "L".toByteArray()
        val nameBytes = (longName + "\u0000").toByteArray()
        val o = ByteArrayOutputStream()
        o.write(tarHeader("././@LongLink", nameBytes.size, 'L'))
        o.write(nameBytes); o.write(ByteArray((512 - nameBytes.size % 512) % 512))
        o.write(tarHeader("kurz", data.size))
        o.write(data); o.write(ByteArray(512 - data.size))
        o.write(ByteArray(1024))
        val tar = File(tmp.root, "l.tar")
        tar.writeBytes(o.toByteArray())
        assertEquals(longName, ArchiveTools.list(tar).single().name)
    }
}
