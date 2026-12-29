package app.orbitly

import java.util.BitSet

/** Liest den Verzeichnisbaum von exFAT. Jeder Cluster wird höchstens einmal als Ordner gelesen. */
internal class RecExfatTree(
    private val io: RecFatIo,
    private val geo: RecFatGeometry,
    private val table: RecFatTable,
    private val findings: RecFatFindings,
    private val progress: (Double) -> Unit,
) {
    private val visited = BitSet()
    private val live = ArrayDeque<RecFatDir>()
    private val gone = ArrayDeque<RecFatDir>()

    /** Der gerade gelesene Eintragssatz: Datei, Datenstrom, Namensteile. */
    private val set = ArrayList<ByteArray>()
    private var setOffset = 0L
    private var setSize = 0
    private var done = 0L

    /** Sucht die Belegungskarte im Hauptordner und liest sie. */
    fun loadUsed(progress: (Double) -> Unit) {
        val seen = BitSet()
        var cluster = geo.rootCluster
        while (cluster != 0 && !seen[cluster]) {
            seen.set(cluster)
            for (i in 0 until geo.clusterBytes / 32) {
                val at = geo.offsetOf(cluster) + i * 32L
                val type = io.number(at, 1).toInt()
                if (type == 0) {
                    table.incomplete = true
                    return
                }
                if (type != 0x81) continue
                val entry = io.bytes(at, 32) ?: continue
                if (entry.recU8(1) and 1 != geo.activeBitmap) continue
                val start = entry.recU32(20)
                table.loadFromBitmap(if (geo.valid(start)) start.toInt() else 0, entry.recU64(24), progress)
                return
            }
            cluster = table.next(cluster)
        }
        table.incomplete = true
    }

    fun walk() {
        read(RecFatDir(RecFatPath.ROOT, geo.rootCluster, 0), inDeleted = false)
        while (true) {
            val dir = live.removeFirstOrNull() ?: break
            step()
            read(dir, inDeleted = false)
        }
        while (true) {
            val dir = gone.removeFirstOrNull() ?: break
            step()
            read(dir, inDeleted = true)
        }
    }

    private fun step() {
        io.checkCancel()
        done++
        progress(done.toDouble() / (done + live.size + gone.size))
    }

    private fun read(dir: RecFatDir, inDeleted: Boolean) {
        set.clear()
        var cluster = dir.start
        var left = minOf(dir.clusters, maxOf(1L, MAX_BYTES / geo.clusterBytes))
        while (left > 0 && geo.valid(cluster.toLong()) && !visited[cluster]) {
            // Ein wieder belegter Cluster gehört längst zu etwas anderem.
            if (inDeleted && table.used[cluster]) return
            visited.set(cluster)
            if (!region(dir, geo.offsetOf(cluster), inDeleted)) return
            left--
            cluster = when {
                dir.contiguous -> cluster + 1
                inDeleted && table.entry(cluster) == 0L -> cluster + 1
                else -> table.next(cluster)
            }
        }
    }

    private fun region(dir: RecFatDir, offset: Long, inDeleted: Boolean): Boolean {
        for (i in 0 until geo.clusterBytes / 32) {
            val at = offset + i * 32L
            val entry = io.bytes(at, 32)
            if (entry == null) {
                set.clear()
                continue
            }
            val type = entry.recU8(0)
            if (type == 0) return false
            if (set.isNotEmpty()) {
                val same = type and 0x40 != 0 && (type xor set[0].recU8(0)) and 0x80 == 0
                if (same) {
                    set.add(entry)
                    if (set.size == setSize) {
                        evaluate(dir, inDeleted)
                        set.clear()
                    }
                    continue
                }
                set.clear()
            }
            if (type and 0x7F == 0x05 && entry.recU8(1) in 2..18) {
                set.add(entry)
                setSize = entry.recU8(1) + 1
                setOffset = at
            }
        }
        return true
    }

    private fun evaluate(dir: RecFatDir, inDeleted: Boolean) {
        val file = set[0]
        val stream = set[1]
        if (stream.recU8(0) and 0x7F != 0x40) return
        val erased = file.recU8(0) and 0x80 == 0
        val isGone = erased || inDeleted
        val isFolder = file.recU16(4) and 0x10 != 0
        val contiguous = stream.recU8(1) and 2 != 0
        val start = stream.recU32(20)
        val size = stream.recU64(24)
        if (!isGone && !isFolder) {
            findings.addLive(start, size)
            return
        }
        if (!geo.valid(start) || size !in 1..geo.capacity) return
        val name = name(stream.recU8(3)) ?: return
        val intact = checksum() == file.recU16(2)
        // In gelöschten Ordnern kann alles Mögliche stehen: Dort zählt nur, was nachweislich ein Eintrag ist.
        if (inDeleted && !intact) return
        if (isFolder) {
            if (dir.depth >= RecFatPath.MAX_DEPTH || !findings.mayQueue(live.size + gone.size)) return
            if (!isGone && visited[start.toInt()]) return
            val child = RecFatDir(
                findings.path(dir.path, name), start.toInt(), dir.depth + 1,
                clusters = (size - 1) / geo.clusterBytes + 1, contiguous = contiguous,
            )
            if (isGone) gone.addLast(child) else live.addLast(child)
            return
        }
        val written = stream.recU64(8)
        findings.addDeleted(
            RecFatEntry(
                name = name, folder = dir.path, start = start.toInt(), size = size,
                modifiedAt = RecFatNames.time(file.recU32(12), file.recU8(21), file.recU8(23)), offset = setOffset,
                layout = if (contiguous) RecFatEntry.Layout.CONTIGUOUS else RecFatEntry.Layout.CHAIN,
                doubtful = !intact || written !in 0..size, writtenBytes = if (written in 0..size) written else size,
            ),
        )
    }

    private fun name(length: Int): String? {
        if (length == 0 || (length + 14) / 15 > set.size - 2) return null
        val text = StringBuilder(length)
        for (i in 0 until length) {
            val part = set[2 + i / 15]
            if (part.recU8(0) and 0x7F != 0x41) return null
            text.append(part.recU16(2 + i % 15 * 2).toChar())
        }
        return text.toString().takeIf { RecFatNames.longCharsOk(it) }?.let { RecFatNames.clean(it) }
    }

    /** Prüfsumme des Satzes, wie sie vor dem Löschen war: Damals war in jedem Eintrag das oberste Bit gesetzt. */
    private fun checksum(): Int {
        var sum = 0
        for ((index, entry) in set.withIndex()) {
            for (i in 0 until 32) {
                if (index == 0 && (i == 2 || i == 3)) continue
                val value = if (i == 0) entry.recU8(0) or 0x80 else entry.recU8(i)
                sum = (((sum and 1) shl 15) + (sum ushr 1) + value) and 0xFFFF
            }
        }
        return sum
    }

    private companion object {
        /** Größter laut Format erlaubter Ordner. */
        const val MAX_BYTES = 256L * 1024 * 1024
    }
}
