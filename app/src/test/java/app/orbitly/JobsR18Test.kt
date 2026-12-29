package app.orbitly

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runde 18: Umbenennen in Ketten und gleichzeitige Downloads. */
class JobsR18Test {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun previews(vararg p: Pair<String, String>) = p.map { RenamePreview(it.first, it.second, null) }
    private fun content(d: File) = d.listFiles()!!.associate { it.name to it.readText() }

    @Test
    fun ketteInJederReihenfolgeUndTausch() {
        val cases = listOf(
            previews("a" to "b", "b" to "c", "c" to "d"),
            previews("c" to "d", "b" to "c", "a" to "b"),
            previews("a" to "b", "b" to "c", "c" to "a"),
            previews("c" to "a", "a" to "b", "b" to "c"),
            previews("a" to "b", "b" to "a", "c" to "d"),
        )
        for (c in cases) {
            val d = tmp.newFolder()
            for (n in listOf("a", "b", "c")) File(d, n).writeText(n)
            val undo = BatchRename.applyWithUndo(d, c)
            assertEquals(c.associate { it.newName to it.oldName }, content(d))
            assertEquals(3, FileOps.undo(undo).let { r -> assertTrue(r.errors.isEmpty()); d.list()!!.size })
            assertEquals(mapOf("a" to "a", "b" to "b", "c" to "c"), content(d))
        }
    }

    @Test
    fun ketteLaeuftOhneZwischennamen() {
        val d = tmp.newFolder()
        for (n in listOf("a", "b", "c")) File(d, n).writeText(n)
        // Bricht die App mittendrin ab, darf keine Datei unter einem fremden Namen zurückbleiben.
        val undo = BatchRename.applyWithUndo(d, previews("a" to "b", "b" to "c", "c" to "d"))
        assertEquals(listOf("d", "c", "b"), undo.map { File(it.to).name })
    }

    @Test
    fun fehlerInDerKetteSetztAllesZurueck() {
        val d = tmp.newFolder()
        for (n in listOf("a", "b", "c", "belegt")) File(d, n).writeText(n)
        try { BatchRename.apply(d, previews("a" to "b", "b" to "a", "c" to "belegt")); fail() } catch (e: IOException) { }
        assertEquals(listOf("a", "b", "belegt", "c").associateWith { it }, content(d))
    }

    @Test
    fun langeKetteBleibtSchnell() {
        val d = tmp.newFolder()
        val n = 2000
        for (i in 0 until n) File(d, "$i").writeText("$i")
        BatchRename.apply(d, (0 until n).map { RenamePreview("$it", "${it + 1}", null) })
        assertEquals("0", File(d, "1").readText())
        assertEquals("${n - 1}", File(d, "$n").readText())
        assertFalse(File(d, "0").exists())
    }

    @Test
    fun schreibfehlerWirdNichtWiederholt() {
        // Speicher voll mitten im Stück: Ein zweiter Versuch hinge es noch einmal an, die Datei wäre unbemerkt kaputt.
        var writes = 0
        val full = object : java.io.OutputStream() {
            override fun write(b: Int) = throw IOException("ENOSPC")
            override fun write(b: ByteArray, off: Int, len: Int) { if (++writes == 1) throw IOException("ENOSPC") }
        }
        val c = JobContext(1, { }, { false }, { 0L })
        try { HlsJobs.copyWithRetry({ "abc".byteInputStream() }, "u", full, c); fail() } catch (e: IOException) { }
        assertEquals(1, writes)
    }

    @Test
    fun zweiDownloadsMitGleichemNamenStoerenSichNicht() = runBlocking {
        val d = tmp.newFolder()
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val both = CountDownLatch(2)
        thread(isDaemon = true) {
            repeat(2) { i ->
                val s = server.accept()
                thread(isDaemon = true) {
                    s.getInputStream().read(ByteArray(4096))
                    both.countDown()
                    both.await(10, TimeUnit.SECONDS) // beide warten gleichzeitig auf ihre Daten
                    val body = "$i".repeat(300_000)
                    s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                    s.close()
                }
            }
        }
        val spec = DownloadSpec("http://127.0.0.1:${server.localPort}/x", d, "x.pdf")
        val outs = List(2) { k -> async(Dispatchers.IO) { DownloadJobs.download(spec)(JobContext(k.toLong(), { }, { false }, { 0L })) } }.map { it.await() }
        server.close()
        assertTrue(outs.joinToString { it.message }, outs.none { it.failed })
        assertEquals(setOf("x.pdf", "x (2).pdf"), d.list()!!.toSet())
        assertEquals(setOf("0".repeat(300_000), "1".repeat(300_000)), d.listFiles()!!.map { it.readText() }.toSet())
    }
}
