package app.orbitly

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Hülle um die geöffnete Quelle: Suche, Vorschau und Speichern lesen nacheinander, und ein abgezogener Datenträger
 * wird von einzelnen unlesbaren Sektoren unterschieden. Wie [RecBlockSource] nur lesend.
 */
class RecSharedSource(
    private val inner: RecBlockSource,
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
) : RecBlockSource {
    private val lock = ReentrantLock(true)
    private var closed = false
    private var failures = 0
    private var lastGood = 0L

    /** true, sobald auch zuvor lesbare Stellen nicht mehr lesbar sind. */
    @Volatile var isLost = false
        private set

    override val name: String get() = inner.name
    override val sizeBytes: Long get() = inner.sizeBytes
    override val sectorSize: Int get() = inner.sectorSize

    override fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int = lock.withLock {
        if (closed || isLost) throw IOException("Quelle nicht mehr verfügbar")
        try {
            val n = inner.read(offset, buffer, bufferOffset, length)
            if (n > 0) {
                failures = 0
                lastGood = offset
            }
            n
        } catch (e: IOException) {
            failures++
            // Die Quelle meldet das Abziehen selbst; sonst entscheidet die Probe an einer zuvor lesbaren Stelle.
            if (e is RecSourceGoneException || (failures == 2 || failures % 16 == 0) && !answers()) lose()
            throw e
        }
    }

    /** Kontrollzugriff nach einem Suchschritt: Ein Scanner kann nach dem Abziehen still enden. false = Datenträger weg. */
    fun check(): Boolean = lock.withLock {
        if (!closed && !isLost && !answers()) lose()
        !isLost
    }

    /** Der Datenträger ist weg: Verbindung gleich freigeben, nicht erst beim Schließen der Suche. Aufruf unter [lock]. */
    private fun lose() {
        isLost = true
        close()
    }

    /**
     * Antwortet die Quelle noch am Anfang oder, falls gerade der erste Sektor defekt ist, an der zuletzt lesbaren Stelle?
     * Zuerst wird das Ende gelesen: Das verdrängt den Lesepuffer der Quelle, der sonst für den Datenträger antworten könnte.
     */
    private fun answers(): Boolean {
        val sector = sectorSize.coerceIn(512, 65536)
        val probe = ByteArray(sector)
        fun works(offset: Long): Boolean = try {
            inner.read(offset, probe, 0, sector) > 0
        } catch (e: IOException) {
            false
        }
        if (sizeBytes <= 0) return true
        repeat(2) { attempt ->
            if (attempt > 0) pause(300)
            works((sizeBytes - sector).coerceAtLeast(0L))
            if (works(0L) || lastGood != 0L && works(lastGood)) return true
        }
        return false
    }

    override fun close() = lock.withLock {
        if (!closed) {
            closed = true
            runCatching { inner.close() }
            Unit
        }
    }
}

enum class RecPhase(val finished: Boolean) {
    RUNNING(false),
    DONE(true),
    CANCELLED(true),
    FAILED(true),

    /** Datenträger während der Suche verschwunden. */
    LOST(true),

    /** Mehr Funde, als die Liste fasst. */
    LIMIT(true),
}

data class RecSearchState(
    val phase: RecPhase = RecPhase.RUNNING,
    val step: Int = 0,
    val steps: Int = 1,
    val stepLabel: String = "",
    /** null = unbekannt. */
    val percent: Int? = null,
    val etaSeconds: Long = -1L,
    val items: List<RecEntry> = emptyList(),
    val unreadableBytes: Long = 0L,
    val notice: String? = null,
)

/** Ein Suchschritt, z. B. „Gelöschte Einträge“. */
class RecStep(
    val label: String,
    /** Nach dem Schritt gefragt: was offen blieb, in Alltagssprache, oder null. */
    val hint: () -> String? = { null },
    val run: (RecSink) -> Unit,
)

sealed interface RecSaveState {
    data class Running(val percent: Int, val doneItems: Int, val totalItems: Int, val etaSeconds: Long) : RecSaveState
    data class Finished(val report: RecSaveReport) : RecSaveState
}

/**
 * Eine Suche samt Funden, Auswahl und Speicherstand. Lebt unabhängig von der Activity, ohne Android.
 * [info] und [source] sind null bei den Resten auf dem Gerät.
 */
class RecSession(
    val title: String,
    val info: RecSourceInfo?,
    val source: RecSharedSource?,
    private val kinds: Set<RecKind> = RecKind.entries.toSet(),
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    limit: Int = RecCollector.MAX_ITEMS,
    /** Im Privat-Modus gestartete Suche nach Resten; sie wird beim Verlassen des Modus verworfen. */
    val isPrivate: Boolean = false,
) {
    private val lock = Any()
    private val collector = RecCollector(limit)
    private var unreadable = 0L
    private var changed = false
    private var lastPublish = Long.MIN_VALUE

    private val _search = MutableStateFlow(RecSearchState())
    val search: StateFlow<RecSearchState> = _search

    val selected = MutableStateFlow<Set<Long>>(emptySet())
    val saving = MutableStateFlow<RecSaveState?>(null)

    @Volatile var searchJob = 0L
    @Volatile var saveJob = 0L

    /**
     * Führt [steps] nacheinander aus (blockierend). Scheitert ein Schritt, läuft der nächste trotzdem.
     * [report]: Prozent des Schritts oder null, Restzeit in Sekunden oder -1, Zahl der Funde.
     */
    fun run(steps: List<RecStep>, isCancelled: () -> Boolean, report: (Int?, Long, Int) -> Unit = { _, _, _ -> }): RecPhase {
        val broken = ArrayList<String>()
        val hints = ArrayList<String>()
        fun stop() = isCancelled() || source?.isLost == true || synchronized(lock) { collector.isFull }
        for ((i, step) in steps.withIndex()) {
            if (stop()) break
            synchronized(lock) {
                _search.value = _search.value.copy(
                    step = i + 1, steps = steps.size, stepLabel = step.label, percent = null, etaSeconds = -1L,
                )
            }
            val meter = SpeedMeter(clock)
            var damaged = 0
            val sink = object : RecSink {
                override val isCancelled: Boolean get() = stop()

                override fun found(item: RecFound) {
                    if (item.kind !in kinds) return
                    synchronized(lock) {
                        collector.add(i, item)
                        changed = true
                        publish(force = false)
                    }
                }

                override fun progress(done: Long, total: Long) {
                    synchronized(lock) {
                        val known = total > 0
                        val percent = if (known) (done.toDouble() / total * 100).toInt().coerceIn(0, 100) else null
                        // Scanner zählen in eigenen Einheiten (Bytes oder Tausendstel): nur der Anteil zählt, fein aufgelöst.
                        val part = if (known) (done.toDouble() / total * SCALE).toLong().coerceIn(0L, SCALE) else 0L
                        val eta = if (known) meter.eta(SCALE - part, meter.update(part)) else -1L
                        publish(force = false, percent = percent, eta = eta)
                        report(percent, eta, collector.size)
                    }
                }

                override fun unreadable(offset: Long, length: Long) {
                    val many = synchronized(lock) {
                        unreadable += length.coerceAtLeast(0L)
                        ++damaged % CHECK_EVERY == 0
                    }
                    if (many) source?.check()
                }
            }
            try {
                step.run(sink)
            } catch (e: CancellationException) {
                if (!stop()) broken += step.label
            } catch (e: Exception) {
                // Fremde Bytes können einen Scanner aus dem Tritt bringen; die übrigen Schritte sollen trotzdem laufen.
                if (!stop()) broken += step.label
            } catch (e: OutOfMemoryError) {
                broken += step.label
            }
            // Sonst sähe ein abgezogener Datenträger aus wie „fertig, nichts gefunden“.
            source?.check()
            runCatching { step.hint() }.getOrNull()?.let { hints += it }
        }
        val phase = when {
            source?.isLost == true -> RecPhase.LOST
            isCancelled() -> RecPhase.CANCELLED
            synchronized(lock) { collector.isFull } -> RecPhase.LIMIT
            broken.size == steps.size && steps.isNotEmpty() -> RecPhase.FAILED
            else -> RecPhase.DONE
        }
        if (broken.isNotEmpty()) {
            hints += "Nicht vollständig durchsucht: " + broken.joinToString(", ") { "„$it“" } + ". Die Daten dort ließen sich nicht auswerten."
        }
        val notice = hints.joinToString(" ").ifEmpty { null }
        finish(phase, notice)
        return phase
    }

    /** Letzter Stand; mehrfacher Aufruf ändert nichts mehr. */
    fun finish(phase: RecPhase, notice: String? = null) = synchronized(lock) {
        if (!_search.value.phase.finished) {
            changed = true
            publish(force = true)
            _search.value = _search.value.copy(phase = phase, notice = notice, etaSeconds = -1L)
        }
    }

    /** Gebündelt, bei langen Listen seltener: Jede Meldung kopiert die Liste. Aufruf unter [lock]. */
    private fun publish(force: Boolean, percent: Int? = _search.value.percent, eta: Long = _search.value.etaSeconds) {
        val now = clock()
        val gap = maxOf(MIN_GAP_MS, collector.size / 50L)
        if (!force && lastPublish != Long.MIN_VALUE && now - lastPublish < gap) return
        lastPublish = now
        val items = if (changed) collector.snapshot() else _search.value.items
        changed = false
        _search.value = _search.value.copy(percent = percent, etaSeconds = eta, items = items, unreadableBytes = unreadable)
    }

    fun toggle(key: Long) {
        selected.value = selected.value.let { if (key in it) it - key else it + key }
    }

    /** Alle [shown] auswählen oder, wenn sie es schon sind, wieder abwählen; anderes bleibt unberührt. */
    fun toggleAll(shown: List<RecEntry>) {
        val keys = shown.mapTo(HashSet(shown.size * 2)) { it.key }
        selected.value = selected.value.let { if (it.containsAll(keys)) it - keys else it + keys }
    }

    fun selectedItems(): List<RecEntry> {
        val keys = selected.value
        return synchronized(lock) { collector.snapshot() }.filter { it.key in keys }
    }

    fun close() {
        source?.close()
    }

    companion object {
        const val MIN_GAP_MS = 500L
        private const val SCALE = 1_000_000_000L
        private const val CHECK_EVERY = 32
    }
}
