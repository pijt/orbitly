package app.orbitly

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Gemeinsame Job-Schicht: führt Aufgaben (Dateioperationen, Downloads, Suchen, Medien bearbeiten) im Hintergrund aus,
 * höchstens [maxParallel] gleichzeitig, der Rest wartet. Kennt kein Android; die Benachrichtigung macht [JobService],
 * der den Fluss [jobs] beobachtet. Abbruch: [cancel].
 *
 * [callbackContext] bestimmt, wo `onDone` läuft (App: Hauptthread). [clock] liefert Millisekunden.
 */
class JobRunner(
    private val scope: CoroutineScope,
    maxParallel: Int = DEFAULT_PARALLEL,
    private val callbackContext: CoroutineContext = EmptyCoroutineContext,
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** Beim Einreihen gefragt: Dürfen Namen dieser Aufgabe nicht in Benachrichtigungen? Siehe [isDiscreet]. */
    private val discreet: () -> Boolean = { false },
) {
    private class Handle(val discreet: Boolean) {
        @Volatile var cancelled = false
        @Volatile var job: Job? = null
        @Volatile var outcome: JobOutcome? = null
        val done = CompletableDeferred<JobInfo>()
    }

    private val lock = Any()
    private val handles = HashMap<Long, Handle>()
    private val permits = Semaphore(maxParallel.coerceAtLeast(1))
    private var nextId = 1L
    private val state = MutableStateFlow<List<JobInfo>>(emptyList())

    /** Alle bekannten Aufgaben (laufende, wartende und die letzten beendeten), älteste zuerst. */
    val jobs: StateFlow<List<JobInfo>> = state.asStateFlow()

    val activeCount: Int get() = state.value.count { !it.state.finished }

    fun info(id: Long): JobInfo? = state.value.firstOrNull { it.id == id }

    /** Gilt für die ganze Laufzeit der Aufgabe, auch wenn der Modus inzwischen wechselt. Unbekannte zählen vorsichtshalber dazu. */
    fun isDiscreet(id: Long): Boolean = synchronized(lock) { handles[id]?.discreet ?: true }

    /** Fachliches Ergebnis einer beendeten Aufgabe (null, solange sie läuft oder nach [dismiss]). */
    fun result(id: Long): JobOutcome? = synchronized(lock) { handles[id]?.outcome }

    /**
     * Reiht eine Aufgabe ein und gibt ihre Nummer zurück. [onDone] bekommt den Endzustand und das Ergebnis
     * (null bei Abbruch) in [callbackContext].
     */
    fun submit(
        kind: JobKind,
        title: String,
        work: JobWork,
        onDone: (JobInfo, JobOutcome?) -> Unit = { _, _ -> },
    ): Long {
        val h = Handle(discreet())
        val id: Long
        synchronized(lock) {
            id = nextId++
            handles[id] = h
            state.update { list -> trimFinished(list) + JobInfo(id, kind, title, JobState.QUEUED) }
        }
        h.job = scope.launch {
            var outcome: JobOutcome? = null
            var end = JobState.CANCELLED
            var error = ""
            try {
                permits.withPermit {
                    if (h.cancelled) throw CancellationException("Abgebrochen")
                    update(id) { it.copy(state = JobState.RUNNING, startedAt = clock()) }
                    val ctx = JobContext(id, { p -> update(id) { it.copy(progress = p) } }, { h.cancelled }, clock)
                    outcome = work(ctx)
                    end = if (outcome?.failed == true) JobState.FAILED else JobState.DONE
                }
            } catch (e: CancellationException) {
                end = JobState.CANCELLED
            } catch (e: Exception) {
                if (h.cancelled) {
                    end = JobState.CANCELLED // z. B. ArchiveCancelledException nach Abbruch
                } else {
                    end = JobState.FAILED
                    error = JobErrorText.describe(e)
                }
            }
            withContext(NonCancellable) {
                val o = if (end == JobState.CANCELLED) null else outcome
                h.outcome = o
                val message = when {
                    end == JobState.FAILED && o != null -> o.message
                    end == JobState.FAILED -> error
                    o != null -> o.message
                    else -> ""
                }
                update(id) { it.copy(state = end, progress = null, message = message, finishedAt = clock()) }
                val finalInfo = info(id)!!
                h.done.complete(finalInfo)
                withContext(callbackContext) { runCatching { onDone(finalInfo, o) } }
            }
        }
        return id
    }

    /** Wartet, bis die Aufgabe beendet ist, und liefert ihren Endzustand. */
    suspend fun await(id: Long): JobInfo {
        val h = synchronized(lock) { handles[id] } ?: return info(id) ?: error("Unbekannte Aufgabe $id")
        return h.done.await()
    }

    /** Bricht eine laufende oder wartende Aufgabe ab. Wartende enden sofort. */
    fun cancel(id: Long) {
        val h = synchronized(lock) { handles[id] } ?: return
        if (h.done.isCompleted) return
        h.cancelled = true // zuerst: blockierende Arbeit prüft das Flag
        h.job?.cancel()
    }

    fun cancelAll() {
        val ids = state.value.filter { !it.state.finished }.map { it.id }
        ids.forEach { cancel(it) }
    }

    /** Entfernt eine beendete Aufgabe aus der Liste (laufende bleiben). */
    fun dismiss(id: Long) {
        synchronized(lock) {
            val cur = state.value.firstOrNull { it.id == id } ?: return
            if (!cur.state.finished) return
            handles.remove(id)
            state.update { l -> l.filter { it.id != id } }
        }
    }

    fun clearFinished() {
        synchronized(lock) {
            val gone = state.value.filter { it.state.finished }.map { it.id }
            gone.forEach { handles.remove(it) }
            state.update { l -> l.filter { !it.state.finished } }
        }
    }

    private fun update(id: Long, f: (JobInfo) -> JobInfo) {
        state.update { l -> l.map { if (it.id == id) f(it) else it } }
    }

    /** Hält höchstens [KEEP_FINISHED] beendete Aufgaben vor; die ältesten fallen heraus. Aufruf unter [lock]. */
    private fun trimFinished(list: List<JobInfo>): List<JobInfo> {
        val finished = list.filter { it.state.finished }
        if (finished.size < KEEP_FINISHED) return list
        val drop = finished.sortedBy { it.finishedAt }.take(finished.size - KEEP_FINISHED + 1).map { it.id }.toSet()
        drop.forEach { handles.remove(it) }
        return list.filter { it.id !in drop }
    }

    companion object {
        const val DEFAULT_PARALLEL = 2
        const val KEEP_FINISHED = 20

        /** Die App-weite Instanz: Arbeit im IO-Pool, Rückmeldungen im Hauptthread. */
        val shared: JobRunner by lazy {
            JobRunner(
                CoroutineScope(SupervisorJob() + Dispatchers.IO), DEFAULT_PARALLEL, Dispatchers.Main,
                discreet = { PrivateMode.active },
            )
        }
    }
}
