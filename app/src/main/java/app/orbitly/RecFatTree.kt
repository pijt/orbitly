package app.orbitly

import java.util.BitSet

/** Gelöschter Eintrag, noch ohne Aussage über den Inhalt. */
internal class RecFatEntry(
    val name: String,
    val folder: String,
    /** Startcluster laut Eintrag; ungeprüft nur, wenn [highLost] gesetzt ist. */
    val start: Int,
    val size: Long,
    val modifiedAt: Long?,
    /** Stelle des Eintrags auf der Quelle, zugleich seine Kennung. */
    val offset: Long,
    val layout: Layout,
    /** FAT32: Obere Hälfte des Startclusters ist 0 und könnte beim Löschen entfernt worden sein. */
    val highLost: Boolean = false,
    val parentHigh: Int = 0,
    val firstLetterLost: Boolean = false,
    /** exFAT: Prüfsumme des Eintrags stimmt nicht. */
    val doubtful: Boolean = false,
    /** exFAT: Ab hier wurde die Datei nie beschrieben. */
    val writtenBytes: Long = size,
) {
    enum class Layout {
        /** Nur der Anfang ist bekannt (FAT). */
        ASSUMED,

        /** Laut Eintrag am Stück (exFAT). */
        CONTIGUOUS,

        /** Die Kette steht noch in der Belegungstabelle (exFAT). */
        CHAIN,
    }
}

/** Gemeinsames Ergebnis des Verzeichnis-Durchlaufs. */
internal class RecFatFindings {
    val deleted = ArrayList<RecFatEntry>()
    private var pathChars = 0L
    private var keys = LongArray(1024)
    private var count = 0

    fun addDeleted(entry: RecFatEntry) {
        if (deleted.size < MAX_DELETED) deleted.add(entry)
    }

    /** Wie [RecFatPath.join]; sind die Pfade zusammen unsinnig lang, bleibt nur der letzte Teil. */
    fun path(folder: String, name: String): String {
        val path = if (pathChars < MAX_PATH_CHARS) RecFatPath.join(folder, name) else "…/$name"
        pathChars += path.length
        return path
    }

    /** Darf bei [waiting] noch nicht gelesenen Ordnern ein weiterer dazu? */
    fun mayQueue(waiting: Int): Boolean = waiting < MAX_WAITING

    fun addLive(start: Long, size: Long) {
        if (size <= 0 || start < 2 || start > Int.MAX_VALUE || count >= MAX_LIVE) return
        if (count == keys.size) keys = keys.copyOf(count * 2)
        keys[count++] = key(start.toInt(), size)
    }

    fun finish() {
        keys = keys.copyOf(count).also { it.sort() }
    }

    /** Gibt es eine vorhandene Datei mit diesem Anfang und dieser Größe? Dann wurde sie nur umbenannt oder verschoben. */
    fun isLive(start: Int, size: Long): Boolean = keys.binarySearch(key(start, size)) >= 0

    fun startsLive(start: Int): Boolean {
        val at = keys.binarySearch(start.toLong() shl 32).let { if (it < 0) -it - 1 else it }
        return at < keys.size && (keys[at] ushr 32).toInt() == start
    }

    private fun key(start: Int, size: Long) = (start.toLong() shl 32) or (size and 0xFFFFFFFFL)

    private companion object {
        const val MAX_DELETED = 200_000
        const val MAX_LIVE = 4_000_000
        const val MAX_WAITING = 200_000
        const val MAX_PATH_CHARS = 8_000_000L
    }
}

internal class RecFatDir(
    val path: String,
    val start: Int,
    val depth: Int,
    val clusters: Long = Long.MAX_VALUE,
    val contiguous: Boolean = false,
    val highLost: Boolean = false,
)

internal object RecFatPath {
    const val ROOT = "/"
    const val MAX_DEPTH = 100
    private const val MAX_LENGTH = 2000

    fun join(folder: String, name: String): String {
        val path = if (folder == ROOT) name else "$folder/$name"
        return if (path.length > MAX_LENGTH) "…/$name" else path
    }
}

/** Liest den Verzeichnisbaum von FAT12, FAT16 und FAT32. Jeder Cluster wird höchstens einmal als Ordner gelesen. */
internal class RecFatTree(
    private val io: RecFatIo,
    private val geo: RecFatGeometry,
    private val table: RecFatTable,
    private val findings: RecFatFindings,
    private val probe: RecFatProbe,
    private val progress: (Double) -> Unit,
) {
    private val visited = BitSet()
    private val live = ArrayDeque<RecFatDir>()
    private val gone = ArrayDeque<RecFatDir>()
    private val slots = ArrayList<ByteArray>()
    private var done = 0L
    private var lookahead = 100_000

    fun walk() {
        val root = RecFatDir(RecFatPath.ROOT, geo.rootCluster, 0)
        if (geo.type == RecFatType.FAT32) {
            readLive(root)
        } else {
            region(root, geo.rootOffset, geo.rootEntries, inDeleted = false)
        }
        while (true) {
            val dir = live.removeFirstOrNull() ?: break
            step()
            readLive(dir)
        }
        // Erst jetzt sind alle vorhandenen Ordner bekannt; verschobene Ordner gelten damit nicht als gelöscht.
        while (true) {
            val dir = gone.removeFirstOrNull() ?: break
            step()
            readDeleted(dir)
        }
    }

    private fun step() {
        io.checkCancel()
        done++
        progress(done.toDouble() / (done + live.size + gone.size))
    }

    private fun readLive(dir: RecFatDir) {
        slots.clear()
        var cluster = dir.start
        var left = MAX_ENTRIES
        while (cluster != 0 && left > 0 && !visited[cluster]) {
            visited.set(cluster)
            if (!region(dir, geo.offsetOf(cluster), geo.clusterBytes / 32, inDeleted = false)) return
            left -= geo.clusterBytes / 32
            cluster = table.next(cluster)
        }
    }

    private fun readDeleted(dir: RecFatDir) {
        slots.clear()
        var cluster = dir.start
        if (!geo.valid(cluster.toLong()) || !probe.isFolderStart(cluster)) {
            if (!dir.highLost) return
            cluster = probe.findFolder(cluster and 0xFFFF)
            if (cluster == 0) return
        }
        val from = RecFatDir(dir.path, cluster, dir.depth)
        var left = MAX_ENTRIES
        while (left > 0 && !visited[cluster]) {
            visited.set(cluster)
            if (!region(from, geo.offsetOf(cluster), geo.clusterBytes / 32, inDeleted = true)) return
            left -= geo.clusterBytes / 32
            if (table.used[cluster]) {
                cluster = table.next(cluster)
                if (cluster == 0) return
            } else {
                cluster = continuation(cluster)
                if (cluster == 0) return
            }
        }
    }

    /**
     * Ordner wachsen, während Dateien dazukommen; ihre nächsten Cluster liegen deshalb oft erst hinter diesen Dateien.
     * Gesucht wird vorwärts in freien Clustern, mit begrenzter Zahl von Lesezugriffen. 0 = nicht gefunden.
     */
    private fun continuation(after: Int): Int {
        var cluster = after
        repeat(MAX_LOOKAHEAD) {
            cluster = table.used.nextClearBit(cluster + 1)
            if (cluster > geo.maxCluster || cluster - after > MAX_GAP || lookahead-- <= 0) return 0
            if (!visited[cluster] && continues(cluster)) return cluster
        }
        return 0
    }

    /** Besteht der erste Sektor des Clusters nur aus Einträgen, ohne der Anfang eines anderen Ordners zu sein? */
    private fun continues(cluster: Int): Boolean {
        val head = io.peek(geo.offsetOf(cluster), 512) ?: return false
        if (head.size < 512 || head.recU8(0) == 0 || head.recU8(0) == '.'.code) return false
        for (at in 0 until 512 step 32) {
            if (head.recU8(at) == 0) return true
            val slot = head.copyOfRange(at, at + 32)
            val ok = if (isLong(slot)) slot.recU8(12) == 0 && slot.recU16(26) == 0 else plausible(slot)
            if (!ok) return false
        }
        return true
    }

    private fun isLong(slot: ByteArray) = slot.recU8(11) and 0x3F == 0x0F

    private fun plausible(slot: ByteArray): Boolean {
        val first = slot.recU8(0)
        return slot.recU8(11) and 0xC8 == 0 && (first == 0xE5 || RecFatNames.shortCharOk(first)) &&
            (1..10).all { RecFatNames.shortCharOk(slot.recU8(it)) }
    }

    /** Gibt false zurück, sobald die Endmarke des Ordners erreicht ist. */
    private fun region(dir: RecFatDir, offset: Long, entries: Int, inDeleted: Boolean): Boolean {
        for (i in 0 until entries) {
            val at = offset + i * 32L
            val slot = io.bytes(at, 32)
            when {
                slot == null -> slots.clear()
                slot.recU8(0) == 0 -> return false
                isLong(slot) -> {
                    if (slots.size == MAX_SLOTS) slots.removeAt(0)
                    slots.add(slot)
                }
                else -> {
                    entry(dir, slot, at, inDeleted)
                    slots.clear()
                }
            }
        }
        return true
    }

    private fun entry(dir: RecFatDir, slot: ByteArray, at: Long, inDeleted: Boolean) {
        val attributes = slot.recU8(11)
        if (attributes and 0xC8 != 0 || slot.recU8(0) == '.'.code) return
        val erased = slot.recU8(0) == 0xE5
        val isFolder = attributes and 0x10 != 0
        val high = if (geo.type == RecFatType.FAT32) slot.recU16(20) and 0x0FFF else 0
        val low = slot.recU16(26)
        val start = (high shl 16) or low
        val size = slot.recU32(28)
        val gone = erased || inDeleted
        if (!gone && !isFolder) {
            findings.addLive(start.toLong(), size)
            return
        }
        if (gone && !plausible(slot)) return
        val long = longName(slot, erased)
        val name = RecFatNames.clean(long ?: RecFatNames.shortName(slot, if (erased) null else slot.recU8(0)))
        val highLost = gone && geo.type == RecFatType.FAT32 && high == 0 && geo.maxCluster > 0xFFFF
        if (!highLost && !geo.valid(start.toLong())) return
        if (isFolder) {
            if (dir.depth >= RecFatPath.MAX_DEPTH || !findings.mayQueue(live.size + this.gone.size)) return
            if (!gone && visited[start]) return
            val child = RecFatDir(findings.path(dir.path, name), start, dir.depth + 1, highLost = highLost)
            if (gone) this.gone.addLast(child) else live.addLast(child)
        } else if (size in 1..geo.capacity) {
            findings.addDeleted(
                RecFatEntry(
                    name = name, folder = dir.path, start = start, size = size,
                    modifiedAt = RecFatNames.time(slot.recU32(22)), offset = at,
                    layout = RecFatEntry.Layout.ASSUMED, highLost = highLost, parentHigh = dir.start ushr 16,
                    firstLetterLost = erased && long == null,
                ),
            )
        }
    }

    /**
     * Setzt den langen Namen aus den direkt davor liegenden Teilen zusammen. Beim Löschen geht deren Reihenfolge-Zahl
     * verloren; der letzte Teil vor dem Kurznamen ist aber immer der erste des Namens.
     */
    private fun longName(short: ByteArray, erased: Boolean): String? {
        val checksum = slots.lastOrNull()?.recU8(13) ?: return null
        if (!erased && RecFatNames.shortChecksum(short) != checksum) return null
        val name = StringBuilder()
        var complete = false
        var part = 1
        for (slot in slots.asReversed()) {
            val number = slot.recU8(0)
            if (slot.recU8(13) != checksum || slot.recU8(12) != 0 || slot.recU16(26) != 0) break
            if (number == 0xE5) {
                if (!erased) return null
            } else if (number and 0x3F != part) {
                break
            }
            for (at in CHAR_OFFSETS) {
                val c = slot.recU16(at)
                if (c == 0) {
                    complete = true
                    break
                }
                name.append(c.toChar())
            }
            if (number != 0xE5 && number and 0x40 != 0) complete = true
            if (complete) break
            part++
        }
        val text = name.toString()
        if ((!complete && !erased) || text.length > 255 || '\uFFFF' in text || !RecFatNames.longCharsOk(text)) return null
        if (erased && !RecFatNames.firstFits(RecFatNames.firstByteFor(short, checksum), text)) return null
        return text
    }

    private companion object {
        const val MAX_ENTRIES = 65_536
        const val MAX_SLOTS = 20
        const val MAX_GAP = 65_536
        const val MAX_LOOKAHEAD = 4096
        val CHAR_OFFSETS = intArrayOf(1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30)
    }
}

/**
 * Sucht den wahren Anfang, wenn auf FAT32 die obere Hälfte des Startclusters fehlt: Von allen Stellen mit derselben
 * unteren Hälfte zählt nur, was dort wirklich steht. Die Zahl der Lesezugriffe ist begrenzt.
 */
internal class RecFatProbe(
    private val io: RecFatIo,
    private val geo: RecFatGeometry,
    private val table: RecFatTable,
) {
    private var budget = 50_000
    private var lastHigh = 0

    /** Ein Unterordner beginnt mit „.“ (zeigt auf sich selbst) und „..“. */
    fun isFolderStart(cluster: Int): Boolean {
        val head = io.peek(geo.offsetOf(cluster), 512) ?: return false
        fun dot(value: Int) = value == '.'.code || value == 0xE5
        return head.size >= 64 && dot(head.recU8(0)) && head.recU8(1) == ' '.code &&
            dot(head.recU8(32)) && head.recU8(33) == '.'.code && head.recU8(34) == ' '.code &&
            head.recU8(11) and 0x18 == 0x10 && head.recU16(26) == cluster and 0xFFFF &&
            (geo.type != RecFatType.FAT32 || head.recU16(20) == cluster ushr 16)
    }

    fun findFolder(low: Int): Int = candidates(low, lastHigh).firstOrNull { isFolderStart(it) }?.also { lastHigh = it ushr 16 } ?: 0

    class Hit(val cluster: Int, val unique: Boolean)

    fun findFile(entry: RecFatEntry, extension: String): Hit? {
        val near = if (entry.parentHigh != 0) entry.parentHigh else lastHigh
        var first = 0
        for (cluster in candidates(entry.start and 0xFFFF, near)) {
            val head = io.peek(geo.offsetOf(cluster), RecFatSignature.HEAD) ?: continue
            if (RecFatSignature.check(extension, head, entry.size) != RecFatSignature.Result.MATCH) continue
            if (first != 0) return Hit(first, unique = false)
            first = cluster
        }
        if (first == 0) return null
        lastHigh = first ushr 16
        return Hit(first, unique = true)
    }

    /** Freie Cluster mit passender unterer Hälfte, die naheliegendsten zuerst. */
    private fun candidates(low: Int, near: Int): Sequence<Int> {
        val top = geo.maxCluster ushr 16
        return (1..top).sortedBy { kotlin.math.abs(it - near) }.asSequence()
            .map { (it shl 16) or low }
            .filter { it <= geo.maxCluster && !table.used[it] }
            .takeWhile { budget-- > 0 }
    }
}
