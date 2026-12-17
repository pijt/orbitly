package app.orbitly

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Kriterien (UND-Verknüpfung). [durationToleranceSec] gilt nur mit [duration]. */
data class DupCriteria(
    val size: Boolean = false,
    val duration: Boolean = false,
    val durationToleranceSec: Int = 0,
    val resolution: Boolean = false,
    val aspect: Boolean = false,
    val name: Boolean = false,
    val extension: Boolean = false,
    val checksum: Boolean = false,
) {
    /** Mindestens ein Kriterium angekreuzt. */
    val any: Boolean get() = size || duration || resolution || aspect || name || extension || checksum
}

/** Eine Datei mit ihren Metadaten (null = unbekannt). */
data class DupCandidate(val item: FileItem, val durationMs: Long?, val width: Int?, val height: Int?)

/** Reine Logik des Duplikat-/Ähnlichkeitsfinders. Löscht nie etwas. */
object DuplicateFinderLogic {
    private val COUNTER = Regex("""\s*\(\d+\)$""")
    private val COPY = Regex("""_copy$""")

    /** Name ohne Endung, ohne Klammer-Zähler (" (1)") und ohne "_copy", klein geschrieben. */
    fun normalizeName(name: String): String {
        var base = name.lowercase()
        val dot = base.lastIndexOf('.')
        if (dot > 0) base = base.substring(0, dot)
        while (true) {
            val next = base.replace(COUNTER, "").replace(COPY, "").trim()
            if (next == base) return next
            base = next
        }
    }

    /** Für die Ähnlichkeitssuche: klein geschrieben, nur Buchstaben und Ziffern, Leerzeichen zusammengefasst. */
    fun looseText(text: String): String =
        text.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").trim().replace(Regex("""\s+"""), " ")

    /** Namensähnlichkeit 0..100 (Levenshtein auf [looseText] des Namens ohne Endung, Zähler und "_copy"). Zwei leere Namen = 0. */
    fun nameSimilarity(a: String, b: String): Int {
        val x = looseText(normalizeName(a))
        val y = looseText(normalizeName(b))
        if (x.isEmpty() || y.isEmpty()) return 0
        if (x == y) return 100
        val prev = IntArray(y.length + 1) { it }
        val cur = IntArray(y.length + 1)
        for (i in 1..x.length) {
            cur[0] = i
            for (j in 1..y.length) {
                val cost = if (x[i - 1] == y[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            System.arraycopy(cur, 0, prev, 0, cur.size)
        }
        return (100 - prev[y.length] * 100 / maxOf(x.length, y.length)).coerceIn(0, 100)
    }

    /** Mit Prüfsumme-Kriterium gilt "Größe gleich" als Vorauswahl (teuer, nur für gleich große Dateien). */
    fun effective(c: DupCriteria): DupCriteria = if (c.checksum) c.copy(size = true) else c

    /**
     * Gruppen ohne Prüfsumme (bei angekreuzter Prüfsumme sind es die Vorauswahl-Gruppen mit gleicher Größe).
     * Nur Gruppen mit mindestens 2 Dateien. Dateien mit unbekanntem Wert in einem angekreuzten Kriterium bleiben draußen.
     */
    fun preGroups(cands: List<DupCandidate>, criteria: DupCriteria): List<List<DupCandidate>> {
        val c = effective(criteria)
        if (!c.any) return emptyList()
        val eligible = cands.filter {
            (!c.duration || it.durationMs != null) &&
                ((!c.resolution && !c.aspect) || (it.width != null && it.height != null))
        }
        val exact = eligible.groupBy { cand ->
            listOf(
                if (c.size) cand.item.size else null,
                if (c.resolution) cand.width to cand.height else null,
                if (c.aspect) FmLogic.aspect(cand.width!!, cand.height!!) else null,
                if (c.name) normalizeName(cand.item.name) else null,
                if (c.extension) FmLogic.extension(cand.item.name) else null,
            )
        }.values
        val result = ArrayList<List<DupCandidate>>()
        for (g in exact) {
            if (!c.duration) {
                if (g.size >= 2) result += g
            } else {
                result += clusterByDuration(g, c.durationToleranceSec.coerceAtLeast(0) * 1000L).filter { it.size >= 2 }
            }
        }
        return result
    }

    /** Dauer-Gruppen: nach Dauer sortiert, ein Abstand über [toleranceMs] zum Vorgänger beginnt eine neue Gruppe. */
    fun clusterByDuration(list: List<DupCandidate>, toleranceMs: Long): List<List<DupCandidate>> {
        val sorted = list.sortedBy { it.durationMs ?: 0L }
        val out = ArrayList<MutableList<DupCandidate>>()
        var last = Long.MIN_VALUE
        for (cand in sorted) {
            val d = cand.durationMs ?: 0L
            if (out.isEmpty() || d - last > toleranceMs) out += mutableListOf(cand) else out.last() += cand
            last = d
        }
        return out
    }

    /** Anzahl der Dateien, für die eine Prüfsumme berechnet würde (für den Fortschritt). */
    fun hashCount(pre: List<List<DupCandidate>>): Int = pre.sumOf { it.size }

    /**
     * Fertige Gruppen. Mit Prüfsumme wird jede Vorauswahl-Gruppe nach [hash] geteilt ([hash] null = Datei nicht lesbar, fällt heraus).
     * Sortiert: größte Gruppe zuerst, dann nach Name.
     */
    fun group(cands: List<DupCandidate>, criteria: DupCriteria, hash: (DupCandidate) -> String? = { null }): List<List<DupCandidate>> {
        val pre = preGroups(cands, criteria)
        val groups = if (!criteria.checksum) pre else pre.flatMap { g ->
            g.mapNotNull { c -> hash(c)?.let { it to c } }.groupBy({ it.first }, { it.second }).values.filter { it.size >= 2 }
        }
        return groups
            .map { g -> g.sortedWith(compareBy({ it.item.name.lowercase() }, { it.item.path })) }
            .sortedWith(compareBy<List<DupCandidate>> { -it.size }.thenBy { it.first().item.name.lowercase() }.thenBy { it.first().item.path })
    }

    /** Vorschlag "Älteste behalten": alle anderen Pfade der Gruppe (Gleichstand: kleinster Pfad bleibt). */
    fun markKeepOldest(group: List<DupCandidate>): Set<String> =
        markExcept(group, compareBy<DupCandidate> { it.item.modified }.thenBy { it.item.path })

    fun markKeepNewest(group: List<DupCandidate>): Set<String> =
        markExcept(group, compareByDescending<DupCandidate> { it.item.modified }.thenBy { it.item.path })

    fun markKeepLargest(group: List<DupCandidate>): Set<String> =
        markExcept(group, compareByDescending<DupCandidate> { it.item.size }.thenBy { it.item.path })

    private fun markExcept(group: List<DupCandidate>, keep: Comparator<DupCandidate>): Set<String> {
        val k = group.minWithOrNull(keep) ?: return emptySet()
        return group.map { it.item.path }.filter { it != k.item.path }.toSet()
    }

    /** SHA-256 als Hex-Text über den Strom; [onChunk] kann mit einer Exception abbrechen. */
    fun sha256(input: InputStream, onChunk: () -> Unit = {}): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        input.use {
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
                onChunk()
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Sammelt Dateien (keine Ordner) aus [entries]. Ordner werden nur mit [recursive] betreten, Links auf Ordner nie,
     * der Papierkorb wird übersprungen.
     */
    fun collect(entries: List<FileItem>, recursive: Boolean): List<FileItem> {
        val out = LinkedHashMap<String, FileItem>()
        fun walk(dir: File) {
            val children = dir.listFiles() ?: return
            for (f in children) {
                val link = runCatching { java.nio.file.Files.isSymbolicLink(f.toPath()) }.getOrDefault(false)
                if (f.isDirectory) {
                    if (!link && !StorageLogic.isInTrash(f.absolutePath)) walk(f)
                } else if (f.isFile) {
                    out.putIfAbsent(f.absolutePath, FileItem(f.name, f.absolutePath, false, f.length(), f.lastModified(), link))
                }
            }
        }
        for (e in entries) {
            if (!e.isDir) out.putIfAbsent(e.path, e)
            else if (recursive && !StorageLogic.isInTrash(e.path)) walk(File(e.path))
        }
        return out.values.toList()
    }
}
