package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveLimitsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(vararg e: Pair<String, String>): File {
        val f = tmp.newFile("t${System.nanoTime()}.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            for ((n, c) in e) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
        }
        return f
    }

    @Test fun eintragsLimit() {
        val z = zip("a" to "1", "b" to "2", "c" to "3")
        val dest = File(tmp.root, "o1")
        try {
            ArchiveTools.extractZip(z, dest, ExtractOptions(limits = ExtractLimits(maxEntries = 2)))
            fail()
        } catch (e: ArchiveException) { }
        assertFalse(File(dest, "a").exists())
    }

    @Test fun groessenLimitRaeumtAuf() {
        val z = zip("a" to "12345", "b" to "67890")
        val dest = File(tmp.root, "o2")
        try {
            ArchiveTools.extractZip(z, dest, ExtractOptions(limits = ExtractLimits(maxBytes = 7)))
            fail()
        } catch (e: ArchiveException) { }
        assertTrue(dest.listFiles().orEmpty().none { it.isFile })
    }

    @Test fun konfliktSkipReplaceRename() {
        val z = zip("a.txt" to "neu")
        val dest = tmp.newFolder("o3")
        File(dest, "a.txt").writeText("alt")
        ArchiveTools.extractZip(z, dest, ExtractOptions(onConflict = { ConflictAction.SKIP }))
        assertEquals("alt", File(dest, "a.txt").readText())
        ArchiveTools.extractZip(z, dest, ExtractOptions(onConflict = { ConflictAction.RENAME }))
        assertEquals("neu", File(dest, "a (1).txt").readText())
        ArchiveTools.extractZip(z, dest, ExtractOptions(onConflict = { ConflictAction.REPLACE }))
        assertEquals("neu", File(dest, "a.txt").readText())
    }

    @Test fun abbruchRaeumtAuf() {
        val z = zip("a" to "1", "b" to "2")
        val dest = File(tmp.root, "o4")
        var calls = 0
        try {
            ArchiveTools.extractZip(z, dest, ExtractOptions(isCancelled = { ++calls > 1 }))
            fail()
        } catch (e: ArchiveCancelledException) { }
        assertTrue(dest.walkTopDown().none { it.isFile })
    }

    @Test fun zipSlipBleibtBlockiert() {
        val z = zip("../evil.txt" to "x")
        try { ArchiveTools.extractZip(z, File(tmp.root, "o5")); fail() } catch (e: ArchiveException) { }
        assertFalse(File(tmp.root, "evil.txt").exists())
    }
}
