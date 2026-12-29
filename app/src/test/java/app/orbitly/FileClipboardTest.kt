package app.orbitly

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FileClipboardTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun aufraeumen() = FileClipboard.clear()

    private fun dir(n: String) = File(tmp.root, n).also { it.mkdirs() }

    /** Simuliert die Shell auf lokalen Dateien: test/mv/cp/rm/mkdir. */
    private fun fake(log: MutableList<List<String>> = mutableListOf()): (Array<String>) -> Pair<Int, String> = { a ->
        log += a.toList()
        when (a[0]) {
            "test" -> {
                val neg = a[1] == "!"
                val args = if (neg) a.drop(2) else a.drop(1)
                val f = File(args[1])
                val r = if (args[0] == "-d") f.isDirectory else f.exists()
                Pair(if (r != neg) 0 else 1, "")
            }
            "mkdir" -> Pair(if (File(a[2]).mkdirs() || File(a[2]).isDirectory) 0 else 1, "")
            "rm" -> Pair(if (File(a[2]).deleteRecursively()) 0 else 1, "")
            "mv" -> Pair(if (File(a[2]).renameTo(File(a[3]))) 0 else 1, "")
            "cp" -> Pair(if (runCatching { File(a[3]).copyRecursively(File(a[4]), true) }.getOrDefault(false)) 0 else 1, "")
            "cat" -> Pair(0, "1 0 0:1 / / rw - ext4 /dev/a rw\n") // /proc/self/mountinfo: alles ein Speicher
            else -> Pair(127, "unbekannt")
        }
    }

    @Test
    fun zwischenablage() {
        FileClipboard.set(listOf("/a", "/b", "/a"), cut = true)
        assertEquals(listOf("/a", "/b"), FileClipboard.items)
        assertTrue(FileClipboard.cut)
        assertEquals("2 Elemente (ausgeschnitten)", FileClipboard.barLabel())
        FileClipboard.set(listOf("/a"), cut = false)
        assertEquals("1 Element (kopiert)", FileClipboard.barLabel())
        FileClipboard.clear()
        assertTrue(FileClipboard.isEmpty())
        assertFalse(FileClipboard.cut)
    }

    @Test
    fun fuerAlleMerktAuswahl() = runBlocking {
        var fragen = 0
        val r = ConflictResolver { fragen++; Pair(ConflictChoice.REPLACE, true) }
        val c = FileConflict("/a", "/b", false)
        assertEquals(ConflictChoice.REPLACE, r.resolve(c))
        assertEquals(ConflictChoice.REPLACE, r.resolve(c))
        assertEquals(1, fragen)
    }

    @Test(expected = CancellationException::class)
    fun abbruchImDialog() {
        runBlocking { ConflictResolver { null }.resolve(FileConflict("/a", "/b", false)) }
    }

    @Test
    fun ausschneidenEinfuegenLeertUndLiefertRueckgaengig() = runBlocking {
        val a = dir("a"); val b = dir("b")
        File(a, "x.txt").writeText("1")
        FileClipboard.set(listOf(File(a, "x.txt").path), cut = true)
        val r = FileOps.pasteClipboard(b.path, shell = false, resolve = { ConflictChoice.SKIP })
        assertEquals(1, r.done)
        assertTrue(File(b, "x.txt").exists())
        assertTrue(FileClipboard.isEmpty())
        FileOps.undo(r.undo)
        assertTrue(File(a, "x.txt").exists())
    }

    @Test
    fun kopierenBehaeltZwischenablage() = runBlocking {
        val a = dir("a"); val b = dir("b")
        File(a, "x.txt").writeText("1")
        FileClipboard.set(listOf(File(a, "x.txt").path), cut = false)
        FileOps.pasteClipboard(b.path, shell = false, resolve = { ConflictChoice.SKIP })
        assertEquals(1, FileClipboard.items.size)
        assertTrue(File(a, "x.txt").exists() && File(b, "x.txt").exists())
    }

    @Test
    fun shellKopierenMitLeerzeichenUndKonflikt() = runBlocking {
        val a = dir("a b"); val b = dir("b")
        File(a, "x y.txt").writeText("1")
        File(b, "x y.txt").writeText("alt")
        val log = mutableListOf<List<String>>()
        val r = FileOps.pasteShell(listOf(File(a, "x y.txt").path), b.path, false, { ConflictChoice.RENAME }, exec = fake(log))
        assertEquals(1, r.done)
        assertTrue(File(b, "x y (2).txt").exists())
        assertTrue(log.any { it[0] == "cp" && it.contains(File(a, "x y.txt").path) })
    }

    @Test
    fun shellVerschiebenUndRueckgaengig() = runBlocking {
        val a = dir("a"); val b = dir("b")
        File(a, "x.txt").writeText("1")
        val ex = fake()
        val r = FileOps.pasteShell(listOf(File(a, "x.txt").path), b.path, true, { ConflictChoice.SKIP }, exec = ex)
        assertEquals(1, r.undo.size)
        assertTrue(File(b, "x.txt").exists() && !File(a, "x.txt").exists())
        val u = FileOps.undoShell(r.undo, ex)
        assertEquals(1, u.done)
        assertTrue(File(a, "x.txt").exists())
    }

    @Test
    fun shellPapierkorbUndOrdnerInSichSelbst() = runBlocking {
        val a = dir("a"); val trash = File(tmp.root, "trash")
        File(a, "x.txt").writeText("1")
        val ex = fake()
        val t = FileOps.trashShell(listOf(File(a, "x.txt").path), trash.path, exec = ex)
        assertEquals(1, t.done)
        assertTrue(File(trash, "x.txt").exists())
        val inner = dir("a/sub")
        val r = FileOps.pasteShell(listOf(a.path), inner.path, false, { ConflictChoice.SKIP }, exec = ex)
        assertEquals(0, r.done)
        assertEquals(1, r.errors.size)
    }
}
