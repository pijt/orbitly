package app.orbitly

import java.util.BitSet

/** Bestimmt zu jedem gelöschten Eintrag, wo der Inhalt lag und wie viel davon vermutlich noch da ist. */
internal class RecFatResolver(
    private val io: RecFatIo,
    private val geo: RecFatGeometry,
    private val table: RecFatTable,
    private val findings: RecFatFindings,
    private val probe: RecFatProbe,
    private val idPrefix: String,
) {
    private class Plan(
        /** Abwechselnd erster Cluster und Anzahl. */
        val runs: IntArray,
        /** Belegte Cluster wurden ausgelassen. */
        val skipped: Boolean = false,
        /** Es fehlen Cluster am Ende. */
        val truncated: Boolean = false,
        /** Teile der bekannten Lage gehören inzwischen anderen Dateien. */
        val overwritten: Boolean = false,
        val startUsed: Boolean = false,
        /** Lage angenommen, nicht bekannt. */
        val assumed: Boolean = false,
    )

    private val claimed = BitSet()
    private val shared = BitSet()
    private val seen = BitSet()
    private var chainBudget = 1L shl 28
    private var extentBudget = MAX_EXTENTS

    /** Eintrag mit endgültigem Anfang; [guessed]: am Inhalt wiedergefunden. */
    private class Place(
        val entry: RecFatEntry, val start: Int, val sign: RecFatSignature.Result, val guessed: Boolean, val note: String?,
    )

    fun resolve(sink: RecSink, progress: (Double) -> Unit) {
        val entries = unique(findings.deleted.filter { it.highLost || !findings.isLive(it.start, it.size) })
        // Erst alle Anfänge bestimmen und alle Bereiche vormerken: Nur so fällt jede Überschneidung auf, egal in welcher Reihenfolge.
        val places = ArrayList<Place>(entries.size)
        for ((index, entry) in entries.withIndex()) {
            io.checkCancel()
            progress(index.toDouble() / entries.size * 0.8)
            val place = locate(entry) ?: continue
            claim(plan(entry, place.start))
            places += place
        }
        for ((index, place) in places.withIndex()) {
            io.checkCancel()
            progress(0.8 + index.toDouble() / places.size * 0.2)
            item(place)?.let { sink.found(it) }
        }
    }

    /** Umbenennen hinterlässt auf derselben Stelle mehrere gelöschte Einträge; gemeldet wird der aussagekräftigste. */
    private fun unique(list: List<RecFatEntry>): List<RecFatEntry> {
        val best = LinkedHashMap<Pair<Int, Long>, RecFatEntry>()
        val order = compareBy<RecFatEntry>(
            { !it.name.startsWith('.') && RecFatNames.extension(it.name) !in TEMPORARY },
            { !it.doubtful },
            { !it.firstLetterLost },
            { it.offset },
        )
        for (entry in list) {
            val key = entry.start to entry.size
            val other = best[key]
            if (other == null || order.compare(entry, other) > 0) best[key] = entry
        }
        return best.values.toList()
    }

    private fun claim(plan: Plan) {
        for (i in plan.runs.indices step 2) {
            val from = plan.runs[i]
            val to = from + plan.runs[i + 1]
            var at = claimed.nextSetBit(from)
            while (at in 0 until to) {
                val end = minOf(claimed.nextClearBit(at), to)
                shared.set(at, end)
                at = claimed.nextSetBit(end)
            }
            claimed.set(from, to)
        }
    }

    private fun touches(set: BitSet, from: Int, count: Int): Boolean = set.nextSetBit(from) in 0 until from + count

    private fun plan(entry: RecFatEntry, start: Int): Plan {
        val count = ((entry.size - 1) / geo.clusterBytes + 1).toInt()
        return when (entry.layout) {
            RecFatEntry.Layout.ASSUMED -> keptChain(start, count) ?: assumed(start, count)
            RecFatEntry.Layout.CONTIGUOUS -> direct(start, count)
            RecFatEntry.Layout.CHAIN -> chain(start, count)
        }
    }

    private fun direct(start: Int, count: Int): Plan {
        val present = minOf(count, geo.maxCluster - start + 1)
        return Plan(
            intArrayOf(start, present), truncated = present < count,
            overwritten = touches(table.used, start, present), startUsed = table.used[start],
        )
    }

    /** Ab dem Startcluster die nächsten freien Cluster: So legen die meisten Geräte Dateien ab. */
    private fun assumed(start: Int, count: Int): Plan {
        if (table.used[start]) {
            // Der Anfang ist überschrieben, dahinter also eher auch: gerade weiterlesen, damit der Rest an seinem Platz bleibt.
            val plan = direct(start, count)
            return Plan(plan.runs, truncated = plan.truncated, overwritten = true, startUsed = true, assumed = true)
        }
        val runs = Runs(MAX_ASSUMED_RUNS)
        val skipped = free(runs, start, count)
        return Plan(runs.toArray(), skipped = skipped, truncated = runs.total < count, assumed = true)
    }

    /** Sammelt [count] freie Cluster ab [from]; true, wenn dazwischen belegte lagen. */
    private fun free(runs: Runs, from: Int, count: Int): Boolean {
        var left = count
        var gap = 0
        var cluster = from
        var skipped = false
        while (left > 0) {
            val next = table.used.nextClearBit(cluster)
            gap += next - cluster
            if (next > geo.maxCluster || gap > MAX_GAP) break
            if (next != cluster) skipped = true
            val end = table.used.nextSetBit(next).let { if (it < 0) geo.maxCluster + 1 else minOf(it, geo.maxCluster + 1) }
            val take = minOf(left, end - next)
            if (!runs.add(next, take)) break
            left -= take
            cluster = next + take
        }
        return skipped
    }

    /** Manche Geräte löschen nur den Eintrag und lassen die Kette stehen; dann ist die Lage genau bekannt. */
    private fun keptChain(start: Int, count: Int): Plan? {
        if (!table.used[start] || findings.startsLive(start)) return null
        val (runs, last) = follow(start, count)
        return if (runs.total == count && table.isEnd(table.entry(last))) Plan(runs.toArray()) else null
    }

    private fun chain(start: Int, count: Int): Plan {
        val (runs, last) = follow(start, count)
        val rest = count - runs.total
        val cleared = rest > 0 && table.entry(last) == 0L
        val skipped = cleared && last < geo.maxCluster && free(runs, last + 1, rest)
        val array = runs.toArray()
        return Plan(
            array, skipped = skipped, truncated = runs.total < count, assumed = cleared,
            overwritten = (array.indices step 2).any { touches(table.used, array[it], array[it + 1]) },
            startUsed = table.used[start],
        )
    }

    /** Folgt der Kette höchstens [count] Schritte und bricht bei Schleifen ab. */
    private fun follow(start: Int, count: Int): Pair<Runs, Int> {
        val runs = Runs(MAX_CHAIN_RUNS)
        var cluster = start
        var last = start
        while (cluster != 0 && runs.total < count && chainBudget-- > 0 && !seen[cluster]) {
            if (chainBudget and 0xFFFF == 0L) io.checkCancel()
            if (!runs.add(cluster, 1)) break
            seen.set(cluster)
            last = cluster
            if (runs.total < count) cluster = table.next(cluster)
        }
        runs.toArray().let { for (i in it.indices step 2) seen.clear(it[i], it[i] + it[i + 1]) }
        return runs to last
    }

    /** Bestimmt den Anfang; null, wenn die Datei noch vorhanden oder nicht auffindbar ist. */
    private fun locate(entry: RecFatEntry): Place? {
        val extension = RecFatNames.extension(entry.name)
        val strong = RecFatSignature.isStrong(extension)
        var note: String? = null
        var start = entry.start
        var sign = RecFatSignature.Result.UNKNOWN
        if (geo.valid(start.toLong())) {
            if (entry.highLost && findings.isLive(start, entry.size)) return null
            sign = signature(start, extension, entry.size)
        }
        var guessed = false
        val fits = geo.valid(start.toLong()) && !table.used[start] && sign == RecFatSignature.Result.MATCH
        if (entry.highLost && !fits) {
            if ((1..(geo.maxCluster ushr 16)).any { findings.isLive((it shl 16) or start, entry.size) }) return null
            val hit = if (strong) probe.findFile(entry, extension) else null
            if (hit != null) {
                start = hit.cluster
                sign = RecFatSignature.Result.MATCH
                guessed = true
                note = if (hit.unique) {
                    "Die Startposition war beim Löschen beschädigt und wurde am Inhalt wiedergefunden."
                } else {
                    "Die Startposition war beschädigt. Mehrere Stellen passen, gewählt wurde die wahrscheinlichste."
                }
            } else if (!geo.valid(start.toLong())) {
                return null
            }
        }
        return Place(entry, start, sign, guessed, note)
    }

    private fun item(place: Place): RecFound? {
        val entry = place.entry
        val sign = place.sign
        val guessed = place.guessed
        val extension = RecFatNames.extension(entry.name)
        val strong = RecFatSignature.isStrong(extension)
        val notes = ArrayList<String>()
        place.note?.let { notes += it }
        val plan = limited(plan(entry, place.start))
        val extents = extents(plan, entry.size)
        val bytes = extents.sumOf { it.length }
        if (bytes == 0L) return null

        val overlaps = (plan.runs.indices step 2).any { touches(shared, plan.runs[it], plan.runs[it + 1]) }
        val clusters = plan.runs.indices.step(2).sumOf { plan.runs[it + 1] }
        val wrongContent = strong && sign == RecFatSignature.Result.MISMATCH
        val partial = plan.skipped || plan.truncated || plan.overwritten || plan.startUsed || wrongContent
        val unsureStart = entry.highLost && !guessed && !strong
        val unsure = table.incomplete || overlaps || guessed || unsureStart || entry.doubtful ||
            entry.writtenBytes < entry.size || sign == RecFatSignature.Result.MISMATCH ||
            (sign == RecFatSignature.Result.UNKNOWN && plan.assumed && clusters > 1)

        when {
            plan.startUsed -> notes += "Der Anfang ist inzwischen von einer anderen Datei belegt."
            plan.overwritten -> notes += "Teile sind inzwischen von anderen Dateien belegt."
        }
        if (plan.skipped) notes += "Zwischen den Teilen liegen andere Dateien; die Reihenfolge ist nur angenommen."
        if (plan.truncated) notes += "Das Ende der Datei ist nicht mehr auffindbar."
        if (wrongContent) notes += "Der Inhalt passt nicht zur Dateiendung, wahrscheinlich wurde er überschrieben."
        if (unsureStart) notes += "Die Startposition ist nicht sicher."
        if (overlaps) notes += "Eine andere gelöschte Datei lag ganz oder teilweise an derselben Stelle."
        if (table.incomplete) notes += "Die Belegung des Datenträgers war nicht vollständig lesbar."
        if (entry.doubtful) notes += "Der Eintrag selbst ist beschädigt."
        if (entry.writtenBytes < entry.size) notes += "Die Datei war nicht vollständig geschrieben."
        if (plan.assumed && !partial && clusters > 1) notes += "Angenommen ist, dass die Datei am Stück gespeichert war."
        if (entry.firstLetterLost) notes += "Der erste Buchstabe des Namens ist nicht mehr bekannt."

        return RecFound(
            id = "$idPrefix-${entry.offset}",
            name = entry.name,
            extension = extension,
            kind = RecFatNames.kind(extension),
            sizeBytes = bytes,
            origin = RecOrigin.DELETED_ENTRY,
            quality = if (partial) RecQuality.PARTIAL else if (unsure) RecQuality.UNKNOWN else RecQuality.GOOD,
            location = RecLocation.Extents(extents),
            folder = entry.folder,
            modifiedAt = entry.modifiedAt,
            note = notes.joinToString(" ").ifEmpty { null },
        )
    }

    /** Begrenzt die Abschnitte aller Funde zusammen, damit absichtlich zerstückelte Abbilder nicht den Speicher füllen. */
    private fun limited(plan: Plan): Plan {
        val runs = plan.runs.size / 2
        val room = maxOf(extentBudget, MIN_EXTENTS)
        extentBudget -= minOf(runs, room)
        if (runs <= room) return plan
        return Plan(plan.runs.copyOf(room * 2), plan.skipped, truncated = true, plan.overwritten, plan.startUsed, plan.assumed)
    }

    private fun signature(cluster: Int, extension: String, size: Long): RecFatSignature.Result {
        val head = io.peek(geo.offsetOf(cluster), minOf(RecFatSignature.HEAD, geo.clusterBytes))
        return head?.let { RecFatSignature.check(extension, it, size) } ?: RecFatSignature.Result.MISMATCH
    }

    private fun extents(plan: Plan, size: Long): List<RecExtent> {
        val list = ArrayList<RecExtent>(plan.runs.size / 2)
        var left = size
        for (i in plan.runs.indices step 2) {
            val length = minOf(left, plan.runs[i + 1].toLong() * geo.clusterBytes)
            if (length <= 0) break
            list += RecExtent(geo.offsetOf(plan.runs[i]), length)
            left -= length
        }
        return list
    }

    /** Wachsende Liste zusammenhängender Abschnitte mit fester Obergrenze. */
    private class Runs(private val limit: Int) {
        private var data = IntArray(8)
        private var used = 0
        var total = 0
            private set

        fun add(cluster: Int, count: Int): Boolean {
            if (used > 0 && data[used - 2] + data[used - 1] == cluster) {
                data[used - 1] += count
            } else {
                if (used / 2 >= limit) return false
                if (used == data.size) data = data.copyOf(used * 2)
                data[used++] = cluster
                data[used++] = count
            }
            total += count
            return true
        }

        fun toArray(): IntArray = data.copyOf(used)
    }

    private companion object {
        const val MAX_GAP = 65_536
        const val MAX_ASSUMED_RUNS = 4096
        const val MAX_CHAIN_RUNS = 65_536
        const val MAX_EXTENTS = 1_000_000
        const val MIN_EXTENTS = 4
        val TEMPORARY = setOf("tmp", "temp", "part", "crdownload")
    }
}
