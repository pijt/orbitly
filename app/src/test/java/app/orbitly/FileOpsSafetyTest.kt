package app.orbitly

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class FileOpsSafetyTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun dir(n: String) = File(tmp.root, n).also { it.mkdirs() }
    private fun file(d: File, n: String, t: String) = File(d, n).also { it.writeText(t) }

    @Test
    fun ersetzenKopiertUndLoeschtAltesErstDanach() = runBlocking {
        val a = dir("a"); val b = dir("b")
        file(a, "x.txt", "neu"); file(b, "x.txt", "alt")
        val r = FileOps.paste(listOf(File(a, "x.txt").path), b.path, false, { ConflictChoice.REPLACE })
        assertEquals(1, r.done)
        assertEquals("neu", File(b, "x.txt").readText())
        assertEquals(listOf("x.txt"), b.list()!!.toList())
    }

    @Test
    fun ersetzenBeiFehlerLaesstZielUnveraendert() = runBlocking {
        val b = dir("b"); file(b, "x.txt", "alt")
        // Quelle ist ein nicht lesbarer Ordner-Ersatz: kaputter Link -> Kopie scheitert nicht, daher Quelle fehlt
        val r = FileOps.paste(listOf(File(tmp.root, "weg.txt").path), b.path, false, { ConflictChoice.REPLACE })
        assertEquals(0, r.done)
        assertEquals("alt", File(b, "x.txt").readText())
    }

    @Test
    fun verzeichnisLinkWirdNichtDurchlaufen() = runBlocking {
        val a = dir("a"); val real = dir("real"); file(real, "f.txt", "123456")
        val link = File(a, "l")
        try { Files.createSymbolicLink(link.toPath(), real.toPath()) } catch (e: Exception) { return@runBlocking }
        assertEquals(0L, FileOps.totalSize(listOf(a.path)))
        val b = dir("b")
        FileOps.paste(listOf(a.path), b.path, false, { ConflictChoice.SKIP })
        assertTrue(isSymlink(File(b, "a/l")))
        assertTrue(deleteTree(File(b, "a")))
        assertTrue(File(real, "f.txt").exists()) // Ziel des Links blieb erhalten
    }

    @Test
    fun papierkorbSchreibtInfoListetUndStelltHer() = runBlocking {
        val a = dir("a"); val t = File(tmp.root, "trash")
        val f = file(a, "x.txt", "hallo")
        FileOps.trash(listOf(f.path), t.path)
        val list = FileOps.listTrash(t.path)
        assertEquals(1, list.size)
        assertEquals(f.absolutePath, list[0].originalPath)
        val r = FileOps.restore(list)
        assertEquals(1, r.done)
        assertEquals("hallo", f.readText())
        assertTrue(FileOps.listTrash(t.path).isEmpty())
        assertEquals(0, t.list()!!.size) // .trashinfo ebenfalls entfernt
    }

    @Test
    fun wiederherstellenUeberschreibtNie() = runBlocking {
        val a = dir("a"); val t = File(tmp.root, "trash")
        val f = file(a, "x.txt", "alt")
        FileOps.trash(listOf(f.path), t.path)
        file(a, "x.txt", "neu")
        FileOps.restore(FileOps.listTrash(t.path))
        assertEquals("neu", f.readText())
        assertEquals("alt", File(a, "x (2).txt").readText())
    }

    @Test
    fun papierkorbLeeren() = runBlocking {
        val a = dir("a"); val t = File(tmp.root, "trash")
        FileOps.trash(listOf(file(a, "x.txt", "1").path, dir("a/sub").path), t.path)
        val r = FileOps.emptyTrash(t.path)
        assertEquals(2, r.done)
        assertEquals(0, t.list()!!.size)
    }

    @Test
    fun trashInfoRoundtrip() {
        val txt = TrashInfo.format("/sdcard/Ä b\\c=d.txt", 42L)
        assertEquals("/sdcard/Ä b\\c=d.txt" to 42L, TrashInfo.parse(txt))
        assertNull(TrashInfo.parse(""))
        assertTrue(TrashInfo.isInfoName(TrashInfo.infoName("x.txt")))
        assertFalse(TrashInfo.isInfoName("x.txt"))
    }

    @Test
    fun shizukuCollectLiestStderrUndTimeout() {
        val ok = ShizukuBridge.collect(ProcessBuilder("sh", "-c", "echo out; echo err >&2").start(), 10_000)
        assertEquals(0, ok.first); assertEquals("out", ok.second.trim())
        val bad = ShizukuBridge.collect(ProcessBuilder("sh", "-c", "echo fehler >&2; exit 3").start(), 10_000)
        assertEquals(3, bad.first); assertTrue(bad.second.contains("fehler"))
        val big = ShizukuBridge.collect(ProcessBuilder("sh", "-c", "head -c 300000 /dev/zero >&2; echo x").start(), 10_000)
        assertEquals(0, big.first)
        val slow = ShizukuBridge.collect(ProcessBuilder("sh", "-c", "sleep 5").start(), 300)
        assertEquals(-2, slow.first)
        assertNotNull(slow.second)
    }
}
