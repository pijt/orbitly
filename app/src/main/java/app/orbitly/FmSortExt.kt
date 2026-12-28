package app.orbitly

import java.io.File
import java.util.Locale

/** Metadaten einer Datei für die erweiterte Sortierung (reine Daten, ohne Android). */
data class FmMetaVals(val durationMs: Long? = null, val width: Int? = null, val height: Int? = null, val bitrate: Int? = null)

/**
 * Werte für die erweiterte Sortierung. [meta] liefert nur bereits geladene Werte (nie blockierend),
 * [scores] die Ähnlichkeit (0-100) zur Referenzdatei, [checksums] die SHA-256-Summen (Hex).
 */
class FmSortData(
    val meta: (String) -> FmMetaVals? = { null },
    val scores: Map<String, Int> = emptyMap(),
    val checksums: Map<String, String> = emptyMap(),
) {
    companion object { val EMPTY = FmSortData() }
}

/** Fortschritt beim Bewerten: [done] von [total] Dateien. */
data class FmProgress(val done: Int, val total: Int)

/** Erweiterte Sortierung: Ähnlichkeit, Parameter des Duplikat-Tools. Reine Logik, per Unit-Test geprüft. */
object FmSortExt {
    /** Schlüssel im Abschnitt "Erweiterte Sortierung" des Sortier-Menüs. */
    val ADVANCED: List<FmSortKey> = listOf(
        FmSortKey.SIMILARITY, FmSortKey.NAME_SIMILAR, FmSortKey.BITRATE, FmSortKey.DUP_NEIGHBOR, FmSortKey.CHECKSUM,
    )

    /** Schlüssel, die [FmLogic.sort] über [sort] ordnet. */
    fun isExtended(key: FmSortKey): Boolean = key in ADVANCED

    /** Schlüssel für die Standardsortierung: ohne Ähnlichkeit (braucht eine markierte Datei) und Prüfsumme (braucht Bestätigung). */
    fun usableAsDefault(key: FmSortKey): Boolean = key != FmSortKey.SIMILARITY && key != FmSortKey.CHECKSUM

    /** true, wenn für den Schlüssel Medien-Metadaten geladen werden müssen (preload/metaTick). */
    fun needsMeta(key: FmSortKey): Boolean = when (key) {
        FmSortKey.DURATION, FmSortKey.RESOLUTION, FmSortKey.ASPECT, FmSortKey.BITRATE, FmSortKey.DUP_NEIGHBOR -> true
        else -> false
    }

    /** Normalisierter Name wie im Duplikat-Tool (ohne Endung, Zähler " (1)" und "_copy", klein). */
    fun nameKey(name: String): String = DuplicateFinderLogic.normalizeName(name)

    /** Infotext "87 % ähnlich" oder null ohne Wert. */
    fun similarityText(score: Int?): String? = score?.let { "$it % ähnlich" }

    /** Pfade aller Dateien (keine Ordner), deren Größe in [items] mehrfach vorkommt: nur dort ist eine Prüfsumme sinnvoll. */
    fun sameSizePaths(items: List<FileItem>): List<String> =
        items.filter { !it.isDir }.groupBy { it.size }.values.filter { it.size > 1 }.flatten().map { it.path }

    /** Prüft die Auswahl für die Ähnlichkeit: genau eine Datei (kein Ordner). Sonst null. */
    fun referenceOf(selected: Set<String>, items: List<FileItem>): String? {
        if (selected.size != 1) return null
        val p = selected.first()
        return items.firstOrNull { it.path == p && !it.isDir }?.path
    }

    const val NEED_ONE_FILE = "Bitte erst genau eine Datei auswählen (lange darauf tippen)"

    /**
     * Sortiert nach einem erweiterten Schlüssel; Ordner zuerst (nach Name), Dateien ohne Wert ans Ende (nach Name).
     * Ähnlichkeit: höhere Werte sind "größer", aufsteigend = niedrigster zuerst. Prüfsumme: gleiche Summen stehen nebeneinander.
     */
    fun sort(items: List<FileItem>, sort: FmSort, data: FmSortData, foldersByName: Comparator<FileItem>): List<FileItem> {
        val byName = compareBy<FileItem> { it.name.lowercase() }.thenBy { it.name }
        val folders = items.filter { it.isDir }.sortedWith(foldersByName)
        val plain = items.filter { !it.isDir }
        fun <K : Comparable<K>> byValue(value: (FileItem) -> K?): List<FileItem> {
            val (with, without) = plain.partition { value(it) != null }
            val cmp = compareBy<FileItem> { value(it)!! }.then(byName)
            return with.sortedWith(if (sort.ascending) cmp else cmp.reversed()) + without.sortedWith(byName)
        }
        val ordered = when (sort.key) {
            FmSortKey.SIMILARITY -> byValue { data.scores[it.path] }
            FmSortKey.NAME_SIMILAR -> byValue { nameKey(it.name).takeIf { k -> k.isNotEmpty() } }
            FmSortKey.BITRATE -> byValue { data.meta(it.path)?.bitrate?.toLong() }
            FmSortKey.CHECKSUM -> byValue { data.checksums[it.path] }
            FmSortKey.DUP_NEIGHBOR -> {
                // Größe, dann Dauer, dann Auflösung (Pixel): potenzielle Duplikate stehen nebeneinander
                val cmp = compareBy<FileItem> { it.size }
                    .thenComparator { a, b -> cmpNullsLast(dur(data, a), dur(data, b)) }
                    .thenComparator { a, b -> cmpNullsLast(pix(data, a), pix(data, b)) }
                    .then(byName)
                plain.sortedWith(if (sort.ascending) cmp else cmp.reversed())
            }
            else -> plain.sortedWith(byName)
        }
        return folders + ordered
    }

    private fun dur(d: FmSortData, f: FileItem): Long? = d.meta(f.path)?.durationMs
    private fun pix(d: FmSortData, f: FileItem): Long? =
        d.meta(f.path)?.let { m -> if (m.width != null && m.height != null) FmLogic.pixels(m.width, m.height) else null }

    private fun cmpNullsLast(a: Long?, b: Long?): Int = when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        else -> a.compareTo(b)
    }

    /**
     * SHA-256 (Hex) der [paths], im aktuellen Thread (blockiert). Fortschritt in Dateien, Abbruch über [isCancelled]
     * (dann Teilergebnis). Nicht lesbare Dateien entfallen.
     */
    fun checksums(
        paths: List<String>,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
        onItem: (String, String) -> Unit = { _, _ -> },
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        paths.forEachIndexed { i, p ->
            if (isCancelled()) return out
            runCatching {
                File(p).inputStream().let { s ->
                    DuplicateFinderLogic.sha256(s) { if (isCancelled()) throw java.util.concurrent.CancellationException() }
                }
            }.onSuccess { out[p] = it; onItem(p, it) }
            onProgress(i + 1, paths.size)
        }
        return out
    }

    /** Fortschrittszeile über der Liste: "n von m Dateien bewertet". */
    fun evaluatedText(done: Int, total: Int): String = "$done von $total Dateien bewertet"

    /** Bestätigung nach dem Sortieren: "Sortiert: Dauer (12 Dateien)" bzw. "(1 Datei)". */
    fun sortedText(key: FmSortKey, files: Int): String = sortedLabel(key.label, files)

    /** Wie [sortedText] mit frei gewähltem Text (z. B. die Kette "Größe ↓ › Dauer ↑"). */
    fun sortedLabel(label: String, files: Int): String = "Sortiert: $label ($files ${if (files == 1) "Datei" else "Dateien"})"

    /** Anteil 0..1 für den Balken (0 bei leerer Menge). */
    fun fraction(done: Int, total: Int): Float = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)

    /** "Datei x von n" für die Fortschrittsanzeige. */
    fun progressText(what: String, done: Int, total: Int): String = String.format(Locale.GERMANY, "%s: %d von %d", what, done, total)
}

/**
 * Drosselt das Neusortieren während des Ladens: [shouldEmit] ist true beim ersten Aufruf, nach [minCount] weiteren Dateien,
 * nach [minIntervalMs] Millisekunden und immer beim Abschluss (done >= total). Thread-sicher.
 */
class FmThrottle(private val minIntervalMs: Long = 300, private val minCount: Int = 50) {
    private var lastTime = Long.MIN_VALUE
    private var lastDone = 0

    @Synchronized
    fun shouldEmit(done: Int, total: Int, nowMs: Long): Boolean {
        val emit = lastTime == Long.MIN_VALUE || done >= total || done - lastDone >= minCount || nowMs - lastTime >= minIntervalMs
        if (emit) { lastTime = nowMs; lastDone = done }
        return emit
    }
}
