package app.orbitly

/** Betriebsart des Duplikatfinders (Umschalter oben im Bildschirm). */
enum class DupMode(val label: String) {
    EXACT("Exakte Duplikate"),
    PHOTOS("Ähnliche Fotos"),
    VIDEOS("Ähnliche Videos"),
    MUSIC("Ähnliche Musik"),
}

/** Bildermodus der Videosuche. */
enum class DupFrameMode(val label: String) {
    FIXED("Feste Stellen (Anfang/Mitte/Ende)"),
    MINUTES("Alle 60 Sekunden"),
}

/** Einstellungen der Ähnlichkeitssuche mit den vorgegebenen Grenzen und Standardwerten. */
data class DupSimilarSettings(
    val photoPercent: Int = PHOTO_DEFAULT,
    val frameMode: DupFrameMode = DupFrameMode.FIXED,
    val subclip: Boolean = false,
    val videoPercent: Int = VIDEO_DEFAULT,
    val toleranceSec: Int = TOLERANCE_DEFAULT,
) {
    fun withPhotoPercent(p: Int) = copy(photoPercent = p.coerceIn(PHOTO_MIN, 100))
    fun withVideoPercent(p: Int) = copy(videoPercent = p.coerceIn(VIDEO_MIN, 100))
    fun withToleranceSec(s: Int) = copy(toleranceSec = s.coerceAtLeast(0))

    companion object {
        const val PHOTO_MIN = 70
        const val PHOTO_DEFAULT = 90
        const val VIDEO_MIN = 50
        const val VIDEO_DEFAULT = 70
        const val TOLERANCE_DEFAULT = 2
    }
}

/** Eine Ergebnisgruppe der Anzeige. [percent] null = exakte Duplikate. [offsetsSec]: Pfad -> Sekunde im längeren Video. */
data class DupResultGroup(
    val candidates: List<DupCandidate>,
    val percent: Int? = null,
    val offsetsSec: Map<String, Int> = emptyMap(),
)

/** Sortierschlüssel für Gruppen und Dateien (die Parameter des Duplikat-Tools plus Ähnlichkeit). */
enum class DupSortKey(val label: String, val similarityOnly: Boolean = false) {
    SIMILARITY("Ähnlichkeit", true),
    GROUP_SIZE("Gruppengröße"),
    FILE_SIZE("Dateigröße"),
    SAVINGS("Mögliche Ersparnis"),
    DURATION("Dauer"),
    RESOLUTION("Auflösung"),
    ASPECT("Seitenverhältnis"),
    NAME("Name"),
    DATE("Datum"),
    EXTENSION("Endung"),
}

/** Reine Sortierlogik. Gruppen/Dateien ohne Wert stehen immer am Ende; Gleichstand behält die bisherige Reihenfolge. */
object DupSort {
    /** Schlüssel, die im aktuellen Modus angeboten werden (Ähnlichkeit nur bei Ähnlichkeitsmodi). */
    fun keysFor(mode: DupMode): List<DupSortKey> =
        DupSortKey.values().filter { mode != DupMode.EXACT || !it.similarityOnly }

    private fun aspect(c: DupCandidate): Double? {
        val w = c.width
        val h = c.height
        return if (w != null && h != null && h > 0) w.toDouble() / h else null
    }

    private fun pixels(c: DupCandidate): Long? {
        val w = c.width
        val h = c.height
        return if (w != null && h != null) w.toLong() * h else null
    }

    /** Wert einer Datei für [key]; SIMILARITY gibt es für Dateien nicht. */
    fun fileValue(c: DupCandidate, key: DupSortKey): Comparable<*>? = when (key) {
        DupSortKey.SIMILARITY, DupSortKey.GROUP_SIZE, DupSortKey.SAVINGS -> null
        DupSortKey.FILE_SIZE -> c.item.size
        DupSortKey.DURATION -> c.durationMs
        DupSortKey.RESOLUTION -> pixels(c)
        DupSortKey.ASPECT -> aspect(c)
        DupSortKey.NAME -> c.item.name.lowercase()
        DupSortKey.DATE -> c.item.modified
        DupSortKey.EXTENSION -> FmLogic.extension(c.item.name)
    }

    /** Wert einer Gruppe für [key] (größte/neueste Werte; Name/Endung: kleinster Wert). */
    fun groupValue(g: DupResultGroup, key: DupSortKey): Comparable<*>? {
        val c = g.candidates
        return when (key) {
            DupSortKey.SIMILARITY -> g.percent
            DupSortKey.GROUP_SIZE -> c.size
            DupSortKey.FILE_SIZE -> c.maxOfOrNull { it.item.size }
            DupSortKey.SAVINGS -> if (c.isEmpty()) null else c.sumOf { it.item.size } - c.maxOf { it.item.size }
            DupSortKey.DURATION -> c.mapNotNull { it.durationMs }.maxOrNull()
            DupSortKey.RESOLUTION -> c.mapNotNull { pixels(it) }.maxOrNull()
            DupSortKey.ASPECT -> c.mapNotNull { aspect(it) }.maxOrNull()
            DupSortKey.NAME -> c.minOfOrNull { it.item.name.lowercase() }
            DupSortKey.DATE -> c.maxOfOrNull { it.item.modified }
            DupSortKey.EXTENSION -> c.minOfOrNull { FmLogic.extension(it.item.name) }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> nullsLast(list: List<T>, ascending: Boolean, value: (T) -> Comparable<*>?): List<T> {
        val (withValue, without) = list.partition { value(it) != null }
        val cmp = Comparator<T> { a, b -> (value(a) as Comparable<Any>).compareTo(value(b)!!) }
        return withValue.sortedWith(if (ascending) cmp else cmp.reversed()) + without
    }

    fun sortGroups(groups: List<DupResultGroup>, key: DupSortKey, ascending: Boolean): List<DupResultGroup> =
        nullsLast(groups, ascending) { groupValue(it, key) }

    /** Dateien in einer Gruppe; bei SIMILARITY bleibt die Reihenfolge der Gruppe. */
    fun sortFiles(files: List<DupCandidate>, key: DupSortKey, ascending: Boolean): List<DupCandidate> =
        if (key == DupSortKey.SIMILARITY) files else nullsLast(files, ascending) { fileValue(it, key) }

    /** Beides zusammen: Gruppen nach [key] ordnen, Dateien darin nach [key] (Ähnlichkeit: Reihenfolge behalten). */
    fun apply(groups: List<DupResultGroup>, key: DupSortKey, ascending: Boolean): List<DupResultGroup> =
        sortGroups(groups, key, ascending).map { it.copy(candidates = sortFiles(it.candidates, key, ascending)) }
}

/** Reine UI-Logik für Vorschau und Ähnlichkeitssuche (ohne Android-Klassen). */
object DupSimilarLogic {
    /** Nur Dateien (keine Ordner) des zum Modus passenden Typs; EXACT lässt alles durch. */
    fun filterForMode(files: List<FileItem>, mode: DupMode): List<FileItem> {
        val kind = when (mode) {
            DupMode.EXACT -> return files
            DupMode.PHOTOS -> OpenType.Kind.IMAGE
            DupMode.VIDEOS -> OpenType.Kind.VIDEO
            DupMode.MUSIC -> OpenType.Kind.AUDIO
        }
        return files.filter { !it.isDir && OpenType.classify(null, it.name) == kind }
    }

    /** "beginnt bei 12:30 im längeren Video" oder null, wenn kein Versatz bekannt ist. */
    fun offsetText(offsetsSec: Map<String, Int>, path: String): String? {
        val sec = offsetsSec[path] ?: return null
        return "beginnt bei ${FmLogic.formatDuration(sec.coerceAtLeast(0) * 1000L)} im längeren Video"
    }

    fun percentText(percent: Int?): String? = percent?.let { "$it % ähnlich" }

    fun groupTitle(index: Int, group: DupResultGroup): String {
        val base = "Gruppe ${index + 1}: ${group.candidates.size} Dateien"
        return percentText(group.percent)?.let { "$base, $it" } ?: base
    }

    /** "n von m" für den Fortschrittsbalken. */
    fun progressText(done: Int, total: Int): String = "$done von $total"

    fun progressFraction(done: Int, total: Int): Float =
        if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)

    /** Gruppen auf Pfade kürzen, die noch existieren; Gruppen unter 2 Dateien fallen weg. */
    fun prune(groups: List<DupResultGroup>, exists: (String) -> Boolean): List<DupResultGroup> =
        groups.map { g ->
            val kept = g.candidates.filter { exists(it.item.path) }
            g.copy(candidates = kept, offsetsSec = g.offsetsSec.filterKeys { k -> kept.any { it.item.path == k } })
        }.filter { it.candidates.size >= 2 }

    /** Die zwei markierten Dateien für die Nebeneinander-Ansicht; null, wenn nicht genau zwei markiert sind. */
    fun comparePair(marked: Set<String>, groups: List<DupResultGroup>): Pair<FileItem, FileItem>? {
        if (marked.size != 2) return null
        val byPath = groups.flatMap { it.candidates }.associate { it.item.path to it.item }
        val items = marked.mapNotNull { byPath[it] }.sortedBy { it.path }
        return if (items.size == 2) items[0] to items[1] else null
    }

    /** Zeitpunkte (ms) der Standbilder bei 0 %, 50 % und 100 %; 100 % liegt 1 ms vor dem Ende. Ohne Dauer nur 0. */
    fun framePositionsMs(durationMs: Long?): List<Long> {
        val d = durationMs ?: return listOf(0L)
        if (d <= 0) return listOf(0L)
        return listOf(0L, d / 2, (d - 1).coerceAtLeast(0))
    }

    fun frameLabels(): List<String> = listOf("0 %", "50 %", "100 %")

    /** Zeilen unter einem Vergleichsbild: Größe, Dauer, Auflösung (nur Bekanntes). */
    fun detailParts(sizeText: String, durationMs: Long?, width: Int?, height: Int?): List<String> =
        listOfNotNull(
            sizeText,
            durationMs?.let { FmLogic.formatDuration(it) },
            if (width != null && height != null) "${width}×$height" else null,
        )
}
