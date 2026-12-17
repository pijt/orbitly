package app.orbitly

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class JobRunnerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun runner(parallel: Int = 2) = JobRunner(scope, parallel)

    private fun waitUntil(what: String, timeoutMs: Long = 5000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Zeit abgelaufen: $what")
            Thread.sleep(10)
        }
    }

    @Test
    fun erfolgreicheAufgabeLiefertErgebnis() = runBlocking {
        val r = runner()
        val id = r.submit(JobKind.FILE, "Test", { JobOutcome("alles gut", payload = 42) })
        val info = r.await(id)
        assertEquals(JobState.DONE, info.state)
        assertEquals("alles gut", info.message)
        assertEquals(42, r.result(id)?.payload)
        assertNull(info.progress)
    }

    @Test
    fun ausnahmeWirdZuFehlgeschlagenMitText() = runBlocking {
        val r = runner()
        val id = r.submit(JobKind.DOWNLOAD, "Test", { throw IllegalStateException("kaputt") })
        val info = r.await(id)
        assertEquals(JobState.FAILED, info.state)
        assertEquals("kaputt", info.message)
    }

    @Test
    fun failedFlagImErgebnisGiltAlsFehlgeschlagen() = runBlocking {
        val r = runner()
        val id = r.submit(JobKind.MEDIA, "Test", { JobOutcome.failed("nicht speicherbar") })
        val info = r.await(id)
        assertEquals(JobState.FAILED, info.state)
        assertEquals("nicht speicherbar", info.message)
    }

    @Test
    fun abbruchLaufenderAufgabe() = runBlocking {
        val r = runner()
        val started = CompletableDeferred<Unit>()
        val id = r.submit(JobKind.ANALYSIS, "Test", { started.complete(Unit); awaitCancellation() })
        started.await()
        assertEquals(JobState.RUNNING, r.info(id)?.state)
        r.cancel(id)
        val info = r.await(id)
        assertEquals(JobState.CANCELLED, info.state)
        assertNull(r.result(id))
    }

    @Test
    fun abbruchEinerBlockierendenSchleifeUeberDasFlag() = runBlocking {
        val r = runner()
        val started = CompletableDeferred<Unit>()
        val id = r.submit(JobKind.FILE, "Test", { ctx ->
            started.complete(Unit)
            while (!ctx.isCancelled) Thread.sleep(5)
            ctx.throwIfCancelled()
            JobOutcome("nie")
        })
        started.await()
        r.cancel(id)
        assertEquals(JobState.CANCELLED, r.await(id).state)
    }

    @Test
    fun ioAusnahmeNachAbbruchZaehltAlsAbgebrochen() = runBlocking {
        val r = runner()
        val started = CompletableDeferred<Unit>()
        val id = r.submit(JobKind.FILE, "Test", { ctx ->
            started.complete(Unit)
            while (!ctx.isCancelled) Thread.sleep(5)
            throw ArchiveCancelledException()
        })
        started.await()
        r.cancel(id)
        assertEquals(JobState.CANCELLED, r.await(id).state)
    }

    @Test
    fun beiEinemPlatzWartetDieZweiteUndLaesstSichInDerWarteschlangeAbbrechen() = runBlocking {
        val r = runner(parallel = 1)
        val gate = CompletableDeferred<Unit>()
        val secondRan = AtomicBoolean(false)
        val a = r.submit(JobKind.FILE, "A", { gate.await(); JobOutcome("a") })
        val b = r.submit(JobKind.FILE, "B", { secondRan.set(true); JobOutcome("b") })
        waitUntil("A läuft") { r.info(a)?.state == JobState.RUNNING }
        assertEquals(JobState.QUEUED, r.info(b)?.state)
        r.cancel(b)
        assertEquals(JobState.CANCELLED, r.await(b).state)
        gate.complete(Unit)
        assertEquals(JobState.DONE, r.await(a).state)
        assertFalse(secondRan.get())
    }

    @Test
    fun zweiAufgabenLaufenParallel() = runBlocking {
        val r = runner(parallel = 2)
        val gate = CompletableDeferred<Unit>()
        val a = r.submit(JobKind.FILE, "A", { gate.await(); JobOutcome("a") })
        val b = r.submit(JobKind.DOWNLOAD, "B", { gate.await(); JobOutcome("b") })
        waitUntil("beide laufen") { r.info(a)?.state == JobState.RUNNING && r.info(b)?.state == JobState.RUNNING }
        assertEquals(2, r.activeCount)
        gate.complete(Unit)
        r.await(a); r.await(b)
        assertEquals(0, r.activeCount)
    }

    @Test
    fun fortschrittIstSichtbar() = runBlocking {
        val r = runner()
        val gate = CompletableDeferred<Unit>()
        val id = r.submit(JobKind.FILE, "Test", { ctx ->
            ctx.items(3, 10, "datei.txt")
            gate.await()
            JobOutcome("fertig")
        })
        waitUntil("Fortschritt") { r.info(id)?.progress != null }
        val p = r.info(id)!!.progress!!
        assertEquals("datei.txt", p.current)
        assertEquals(0.3f, p.fraction, 0.001f)
        assertEquals(30, JobText.percent(r.info(id)!!))
        gate.complete(Unit)
        assertNull(r.await(id).progress)
    }

    @Test
    fun onDoneBekommtEndzustandUndErgebnis() = runBlocking {
        val r = runner()
        val got = AtomicReference<Pair<JobInfo, JobOutcome?>>()
        val id = r.submit(JobKind.FILE, "Test", { JobOutcome("ok", payload = "x") }) { i, o -> got.set(i to o) }
        r.await(id)
        waitUntil("onDone") { got.get() != null }
        assertEquals(JobState.DONE, got.get().first.state)
        assertEquals("x", got.get().second?.payload)
    }

    @Test
    fun onDoneBekommtBeiAbbruchNull() = runBlocking {
        val r = runner()
        val started = CompletableDeferred<Unit>()
        val got = AtomicReference<Pair<JobInfo, JobOutcome?>>()
        val id = r.submit(JobKind.FILE, "Test", { started.complete(Unit); awaitCancellation() }) { i, o -> got.set(i to o) }
        started.await()
        r.cancel(id)
        waitUntil("onDone") { got.get() != null }
        assertEquals(JobState.CANCELLED, got.get().first.state)
        assertNull(got.get().second)
    }

    @Test
    fun dismissEntferntNurBeendete() = runBlocking {
        val r = runner()
        val gate = CompletableDeferred<Unit>()
        val run = r.submit(JobKind.FILE, "läuft", { gate.await(); JobOutcome("x") })
        val done = r.submit(JobKind.FILE, "fertig", { JobOutcome("x") })
        r.await(done)
        waitUntil("läuft") { r.info(run)?.state == JobState.RUNNING }
        r.dismiss(run)
        assertNotNull(r.info(run))
        r.dismiss(done)
        assertNull(r.info(done))
        gate.complete(Unit)
        r.await(run)
        r.clearFinished()
        assertTrue(r.jobs.value.isEmpty())
    }

    @Test
    fun hoechstensZwanzigBeendeteBleibenErhalten() = runBlocking {
        val r = runner()
        repeat(25) { r.await(r.submit(JobKind.FILE, "n$it", { JobOutcome("x") })) }
        assertEquals(JobRunner.KEEP_FINISHED, r.jobs.value.count { it.state.finished })
    }

    @Test
    fun cancelAllBrichtAllesAb() = runBlocking {
        val r = runner(parallel = 1)
        val a = r.submit(JobKind.FILE, "A", { awaitCancellation() })
        val b = r.submit(JobKind.FILE, "B", { awaitCancellation() })
        waitUntil("A läuft") { r.info(a)?.state == JobState.RUNNING }
        r.cancelAll()
        assertEquals(JobState.CANCELLED, r.await(a).state)
        assertEquals(JobState.CANCELLED, r.await(b).state)
    }

    @Test
    fun fortschrittMeldungenWerdenGedrosselt() {
        var now = 1000L
        val seen = ArrayList<OpProgress>()
        val ctx = JobContext(1, { seen += it }, { false }, { now })
        ctx.items(1, 10, "a")
        now += 50
        ctx.items(2, 10, "b") // zu früh -> verworfen
        now += 100
        ctx.items(3, 10, "c")
        assertEquals(listOf("a", "c"), seen.map { it.current })
    }

    @Test
    fun bytesMeldenTempoUndRestzeit() {
        var now = 0L
        val seen = ArrayList<OpProgress>()
        val ctx = JobContext(1, { seen += it }, { false }, { now })
        ctx.bytes(0, 1000, "x")
        now += 1000
        ctx.bytes(500, 1000, "x")
        val p = seen.last()
        assertEquals(500L, p.bytesPerSec)
        assertEquals(1L, p.etaSeconds)
    }

    @Test
    fun fromOpResultUnterscheidetFehlschlagUndTeilerfolg() {
        val fail = JobOutcome.fromOpResult(OpResult(0, 0, listOf("x"), emptyList()), "Kopiert")
        assertTrue(fail.failed)
        val partial = JobOutcome.fromOpResult(OpResult(2, 1, listOf("y"), emptyList()), "Kopiert")
        assertFalse(partial.failed)
        assertEquals("Kopiert: 2, übersprungen 1. Fehler: y", partial.message)
    }

    @Test
    fun benachrichtigungstexte() {
        val running = JobInfo(1, JobKind.FILE, "Kopieren", JobState.RUNNING, OpProgress(50, 100, "a.txt", 0, 0))
        assertEquals("a.txt", JobText.body(running))
        assertEquals(50, JobText.percent(running))
        assertNull(JobText.percent(running.copy(progress = null)))
        assertEquals("Wartet auf einen freien Platz", JobText.body(running.copy(state = JobState.QUEUED)))
        assertEquals("Kopieren", JobText.summaryTitle(listOf(running)))
        assertEquals("2 Aufgaben laufen", JobText.summaryTitle(listOf(running, running.copy(id = 2))))
        val other = running.copy(id = 2, progress = OpProgress(0, 100, "", 0, 0))
        assertEquals(25, JobText.summaryPercent(listOf(running, other)))
        assertEquals("Download", JobText.title(running.copy(title = "", kind = JobKind.DOWNLOAD)))
    }
}
