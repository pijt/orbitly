package app.orbitly

import kotlinx.coroutines.CancellationException

/** Art einer Hintergrundaufgabe (bestimmt nur Beschriftung und Benachrichtigungstext). */
enum class JobKind(val label: String) {
    FILE("Dateioperation"),
    DOWNLOAD("Download"),
    ANALYSIS("Suche/Auswertung"),
    MEDIA("Medien bearbeiten"),
}

enum class JobState(val label: String, val finished: Boolean) {
    QUEUED("Wartet", false),
    RUNNING("Läuft", false),
    DONE("Fertig", true),
    FAILED("Fehlgeschlagen", true),
    CANCELLED("Abgebrochen", true),
}

/** Sichtbarer Zustand einer Aufgabe. [progress] nutzt dieselbe Struktur wie die Dateioperationen. */
data class JobInfo(
    val id: Long,
    val kind: JobKind,
    val title: String,
    val state: JobState,
    val progress: OpProgress? = null,
    /** Kurzes Ergebnis bzw. Fehlertext, erst nach dem Ende gefüllt. */
    val message: String = "",
    val startedAt: Long = 0L,
    val finishedAt: Long = 0L,
)

/**
 * Ergebnis einer Aufgabe. [failed] = die Aufgabe gilt als fehlgeschlagen (Zustand FAILED).
 * [payload] ist das fachliche Ergebnis (z. B. [OpResult], Duplikatgruppen, Zieldatei); wer die Aufgabe gestartet hat,
 * holt es über [JobRunner.result].
 */
class JobOutcome(
    val message: String,
    val errors: List<String> = emptyList(),
    val payload: Any? = null,
    val failed: Boolean = false,
) {
    companion object {
        /** Aus einer Dateioperation: fehlgeschlagen, wenn nichts gelang, aber Fehler vorliegen. */
        fun fromOpResult(r: OpResult, verb: String): JobOutcome {
            val text = buildString {
                append("$verb: ${r.done}")
                if (r.skipped > 0) append(", übersprungen ${r.skipped}")
                if (r.errors.isNotEmpty()) append(". " + JobErrorText.summary(r.errors))
            }
            return JobOutcome(text, r.errors, r, failed = r.done == 0 && r.errors.isNotEmpty())
        }

        fun failed(message: String) = JobOutcome(message, listOf(message), null, failed = true)
    }
}

/** Die eigentliche Arbeit einer Aufgabe. Abbruch: Coroutine-Abbruch bzw. [JobContext.isCancelled]. */
typealias JobWork = suspend (JobContext) -> JobOutcome

/**
 * Wird der Arbeit übergeben: Fortschritt melden, Abbruch prüfen.
 * [report] wird gedrosselt (höchstens alle [MIN_INTERVAL_MS] ms), damit schnelle Kopierschleifen nichts ausbremsen;
 * der letzte Stand geht nie verloren, weil der Endzustand der Aufgabe den Fortschritt ohnehin ersetzt.
 */
class JobContext internal constructor(
    val id: Long,
    private val sink: (OpProgress) -> Unit,
    private val cancelledFlag: () -> Boolean,
    private val clock: () -> Long,
) {
    private var lastReport = Long.MIN_VALUE
    private val meter = SpeedMeter(clock)

    val isCancelled: Boolean get() = cancelledFlag()

    /** Wirft [CancellationException], wenn der Benutzer abgebrochen hat (für blockierende Schleifen ohne Coroutine). */
    fun throwIfCancelled() {
        if (cancelledFlag()) throw CancellationException("Abgebrochen")
    }

    fun report(p: OpProgress) {
        val now = clock()
        if (lastReport != Long.MIN_VALUE && now - lastReport < MIN_INTERVAL_MS) return
        lastReport = now
        sink(p)
    }

    /** Fortschritt nach Bytes; Geschwindigkeit und Restzeit werden hier berechnet. */
    fun bytes(done: Long, total: Long, current: String, doneItems: Int = 0, totalItems: Int = 0) {
        val speed = meter.update(done)
        val eta = if (total > 0) meter.eta(total - done, speed) else -1L
        report(OpProgress(done, total, current, doneItems, totalItems, speed, eta))
    }

    /** Fortschritt nach Elementen (Dateien, Bilder, Schritte). */
    fun items(done: Int, total: Int, current: String) {
        report(OpProgress(0L, 0L, current, done, total))
    }

    /** Fortschritt in Prozent (0..100), z. B. von Media3. */
    fun percent(percent: Int, current: String = "") {
        report(OpProgress(0L, 0L, current, percent.coerceIn(0, 100), 100))
    }

    companion object {
        const val MIN_INTERVAL_MS = 100L
    }
}

/** Texte für Benachrichtigung und Anzeige, ohne Android. */
object JobText {
    fun title(info: JobInfo): String = info.title.ifEmpty { info.kind.label }

    /** Zeile unter dem Titel: laufend = aktuelle Datei und Tempo, danach = Ergebnis. */
    fun body(info: JobInfo): String = when (info.state) {
        JobState.QUEUED -> "Wartet auf einen freien Platz"
        JobState.RUNNING -> {
            val p = info.progress
            if (p == null) "Wird gestartet …"
            else listOf(p.current, p.detailLabel).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "Läuft …" }
        }
        JobState.DONE -> info.message.ifEmpty { "Fertig" }
        JobState.FAILED -> info.message.ifEmpty { "Fehlgeschlagen" }
        JobState.CANCELLED -> "Abgebrochen"
    }

    /** 0..100 oder null = unbestimmt (kein Fortschritt bekannt). */
    fun percent(info: JobInfo): Int? {
        val p = info.progress ?: return null
        if (p.totalBytes <= 0L && p.totalItems <= 0) return null
        return (p.fraction * 100).toInt().coerceIn(0, 100)
    }

    /** Sammeltitel bei mehreren laufenden Aufgaben, z. B. "3 Aufgaben laufen". */
    fun summaryTitle(active: List<JobInfo>): String =
        if (active.size == 1) title(active[0]) else "${active.size} Aufgaben laufen"

    /** Gesamtfortschritt über alle Aufgaben mit bekanntem Fortschritt (null, wenn keine einen hat). */
    fun summaryPercent(active: List<JobInfo>): Int? {
        val known = active.mapNotNull { percent(it) }
        return if (known.isEmpty()) null else known.sum() / known.size
    }
}
