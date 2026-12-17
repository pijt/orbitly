package app.orbitly

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Suche und Prüfsummen über einen JobRunner: so übernimmt die Oberfläche das Ergebnis (JobRunner.result). */
class AnalysisJobHandoffTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val runner = JobRunner(scope)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun write(name: String, text: String) = File(tmp.root, name).also { it.writeText(text) }
    private fun item(f: File) = FileItem(f.name, f.path, false, f.length(), f.lastModified())

    @Test
    fun duplikateLiefernGruppenImPayload() = runBlocking {
        val a = write("a.txt", "gleich")
        val b = write("b.txt", "gleich")
        val c = write("c.txt", "anders!")
        val id = runner.submit(
            JobKind.ANALYSIS, "Duplikate suchen",
            AnalysisJobs.duplicates(listOf(a, b, c).map(::item), false, DupCriteria(size = true, checksum = true)),
        )
        val info = runner.await(id)
        assertEquals(JobState.DONE, info.state)
        val res = runner.result(id)?.payload as DuplicateJobResult
        assertEquals(3, res.fileCount)
        assertEquals(1, res.groups.size)
        assertEquals(setOf(a.path, b.path), res.groups[0].candidates.map { it.item.path }.toSet())
        runner.dismiss(id)
        assertNull(runner.result(id))
    }

    @Test
    fun abbruchLiefertKeinErgebnis() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val id = runner.submit(JobKind.ANALYSIS, "Suche", { ctx ->
            started.complete(Unit)
            while (true) {
                ctx.throwIfCancelled()
                Thread.sleep(5)
            }
            @Suppress("UNREACHABLE_CODE")
            JobOutcome("nie")
        })
        started.await()
        runner.cancel(id)
        assertEquals(JobState.CANCELLED, runner.await(id).state)
        assertNull(runner.result(id))
    }

    @Test
    fun aehnlichMitExaktIstFehlgeschlagen() = runBlocking {
        val id = runner.submit(JobKind.ANALYSIS, "x", AnalysisJobs.similar(emptyList(), false, DupMode.EXACT, DupSimilarSettings()))
        assertEquals(JobState.FAILED, runner.await(id).state)
    }

    @Test
    fun pruefsummenTextImSha256sumFormat() = runBlocking {
        val f = write("abc.txt", "abc")
        val texts = ChecksumAlgorithm.values().associateWith { algo ->
            val id = runner.submit(JobKind.ANALYSIS, "${algo.label}: abc.txt", AnalysisJobs.checksums(listOf(f.path), algo))
            assertEquals(JobState.DONE, runner.await(id).state)
            @Suppress("UNCHECKED_CAST")
            Checksums.format(runner.result(id)?.payload as List<ChecksumEntry>)
        }
        assertEquals("900150983cd24fb0d6963f7d28e17f72  ${f.absolutePath}", texts[ChecksumAlgorithm.MD5])
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d  ${f.absolutePath}", texts[ChecksumAlgorithm.SHA1])
        assertTrue(texts.getValue(ChecksumAlgorithm.SHA256).startsWith("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad  "))
        assertNotNull(texts[ChecksumAlgorithm.SHA256])
    }
}
