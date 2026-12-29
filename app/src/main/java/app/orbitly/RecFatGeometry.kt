package app.orbitly

internal enum class RecFatType(val label: String) { FAT12("FAT12"), FAT16("FAT16"), FAT32("FAT32"), EXFAT("exFAT") }

/**
 * Geprüfte Kenndaten eines FAT- oder exFAT-Volumes. Alle Stellen zählen ab Anfang der Quelle; jeder gültige Cluster
 * liegt vollständig innerhalb der Quelle.
 */
internal class RecFatGeometry(
    val type: RecFatType,
    val clusterBytes: Int,
    /** Höchste gültige Clusternummer; die kleinste ist immer 2. */
    val maxCluster: Int,
    /** Anfang der Belegungstabellen, die gültige zuerst. */
    val tables: LongArray,
    val heapOffset: Long,
    val rootCluster: Int,
    /** Nur FAT12/16: fester Platz des Hauptordners. */
    val rootOffset: Long,
    val rootEntries: Int,
    val sizeBytes: Long,
    val bootLabel: String,
    val activeBitmap: Int,
) {
    val clusterCount: Int get() = maxCluster - 1
    val capacity: Long get() = clusterCount.toLong() * clusterBytes

    fun valid(cluster: Long): Boolean = cluster in 2..maxCluster.toLong()
    fun offsetOf(cluster: Int): Long = heapOffset + (cluster - 2L) * clusterBytes

    companion object {
        /** Obergrenze für die Belegungskarte im Speicher (höchstens 64 MB). */
        private const val MAX_CLUSTERS = 1L shl 29

        /** [limit]: Platz ab [base], der dem Volume höchstens gehört. */
        fun read(io: RecFatIo, base: Long, limit: Long): RecFatGeometry? {
            val boot = io.bytes(base, 512) ?: return null
            val end = minOf(io.size, if (limit > 0 && base <= Long.MAX_VALUE - limit) base + limit else io.size)
            return if (boot.recAscii(3, 8) == "EXFAT   ") exfat(boot, base, end) else fat(io, boot, base, end)
        }

        private fun clusters(declared: Long, table: Long, heap: Long, end: Long, clusterBytes: Int): Int? {
            // Abgeschnittene Abbilder: nur Cluster zählen, die es wirklich gibt.
            val present = (end - heap) / clusterBytes
            val count = minOf(declared, table - 2, present)
            return if (count in 1..MAX_CLUSTERS) (count + 1).toInt() else null
        }

        private fun exfat(boot: ByteArray, base: Long, end: Long): RecFatGeometry? {
            val sectorShift = boot.recU8(108)
            val clusterShift = boot.recU8(109)
            if (sectorShift !in 9..12 || sectorShift + clusterShift > 25) return null
            val volumeSectors = boot.recU64(72)
            val tableSectors = boot.recU32(84)
            val tableCount = boot.recU8(110)
            val heap = boot.recU32(88) shl sectorShift
            val table = boot.recU32(80) shl sectorShift
            if (volumeSectors <= 0 || volumeSectors > Long.MAX_VALUE shr sectorShift || tableCount !in 1..2) return null
            if (table == 0L || tableSectors == 0L || heap < table + (tableSectors shl sectorShift)) return null
            val clusterBytes = 1 shl (sectorShift + clusterShift)
            val max = clusters(boot.recU32(92), (tableSectors shl sectorShift) / 4, base + heap, end, clusterBytes)
                ?: return null
            val root = boot.recU32(96)
            if (root !in 2..max.toLong()) return null
            val active = if (tableCount == 2) boot.recU16(106) and 1 else 0
            val first = base + table + active * (tableSectors shl sectorShift)
            return RecFatGeometry(
                RecFatType.EXFAT, clusterBytes, max, longArrayOf(first), base + heap, root.toInt(), 0, 0,
                minOf(volumeSectors shl sectorShift, end - base), "", active,
            )
        }

        private fun fat(io: RecFatIo, boot: ByteArray, base: Long, end: Long): RecFatGeometry? {
            val sector = boot.recU16(11)
            val perCluster = boot.recU8(13)
            val reserved = boot.recU16(14)
            val tableCount = boot.recU8(16)
            val media = boot.recU8(21)
            if (sector !in 512..4096 || sector and (sector - 1) != 0) return null
            if (perCluster == 0 || perCluster and (perCluster - 1) != 0) return null
            if (reserved == 0 || tableCount !in 1..4 || (media != 0xF0 && media < 0xF8)) return null
            val rootEntries = boot.recU16(17)
            val small = boot.recU16(22)
            val wide = small == 0
            val tableSectors = if (wide) boot.recU32(36) else small.toLong()
            val total = boot.recU16(19).toLong().takeIf { it != 0L } ?: boot.recU32(32)
            if (tableSectors == 0L || total == 0L || wide != (rootEntries == 0)) return null
            val rootSectors = (rootEntries * 32L + sector - 1) / sector
            val rootStart = reserved + tableCount * tableSectors
            val dataStart = rootStart + rootSectors
            if (dataStart >= total) return null
            val clusterBytes = sector * perCluster
            val declared = (total - dataStart) / perCluster
            val type = when {
                wide -> RecFatType.FAT32
                declared < 4085 -> RecFatType.FAT12
                declared < 65_525 -> RecFatType.FAT16
                else -> return null
            }
            val bits = when (type) {
                RecFatType.FAT12 -> 12
                RecFatType.FAT16 -> 16
                else -> 32
            }
            val heap = base + dataStart * sector
            val max = clusters(declared, tableSectors * sector * 8 / bits, heap, end, clusterBytes) ?: return null
            val firstTable = base + reserved.toLong() * sector
            val jump = boot.recU8(0) == 0xEB || boot.recU8(0) == 0xE9
            if (!jump && io.number(firstTable, 1) != media.toLong()) return null
            val root = if (wide) boot.recU32(44) else 0
            if (wide && root !in 2..max.toLong()) return null
            val flags = if (wide) boot.recU16(40) else 0
            val active = (flags and 15).takeIf { flags and 0x80 != 0 && it < tableCount }
            val order = if (active != null) listOf(active) else (0 until tableCount).toList()
            return RecFatGeometry(
                type, clusterBytes, max,
                LongArray(order.size) { firstTable + order[it] * tableSectors * sector },
                heap, root.toInt(), base + rootStart * sector, rootEntries,
                minOf(total * sector, end - base), boot.recAscii(if (wide) 71 else 43, 11), 0,
            )
        }
    }
}

/** Belegungstabelle und Belegungskarte. In [used] ist jeder zurzeit benutzte Cluster gesetzt. */
internal class RecFatTable(private val io: RecFatIo, private val geo: RecFatGeometry) {
    val used = java.util.BitSet()

    /** Ein Teil der Belegung war nicht lesbar: Aussagen über freie Bereiche sind unsicher. */
    var incomplete = false

    /** Rohwert für [cluster] oder -1, wenn er in keiner Kopie lesbar ist. */
    fun entry(cluster: Int): Long {
        for (table in geo.tables) {
            val value = when (geo.type) {
                RecFatType.FAT12 -> io.number(table + cluster + cluster / 2, 2)
                    .let { if (it < 0) it else if (cluster and 1 == 0) it and 0xFFF else it ushr 4 }
                RecFatType.FAT16 -> io.number(table + cluster * 2L, 2)
                RecFatType.FAT32 -> io.number(table + cluster * 4L, 4).let { if (it < 0) it else it and 0x0FFFFFFF }
                RecFatType.EXFAT -> io.number(table + cluster * 4L, 4)
            }
            if (value >= 0) return value
        }
        return -1
    }

    fun isEnd(value: Long): Boolean = when (geo.type) {
        RecFatType.FAT12 -> value >= 0xFF8
        RecFatType.FAT16 -> value >= 0xFFF8
        RecFatType.FAT32 -> value >= 0x0FFFFFF8
        RecFatType.EXFAT -> value == 0xFFFFFFFFL
    }

    /** Folgecluster oder 0, wenn die Kette hier endet oder ungültig ist. */
    fun next(cluster: Int): Int = entry(cluster).let { if (geo.valid(it)) it.toInt() else 0 }

    /** FAT: Alles außer 0 ist belegt (auch als defekt markierte Cluster). */
    fun loadFromTable(progress: (Double) -> Unit) {
        for (cluster in 2..geo.maxCluster) {
            if (cluster and 0xFFFF == 0) {
                io.checkCancel()
                progress(cluster.toDouble() / geo.maxCluster)
            }
            when (entry(cluster)) {
                0L -> Unit
                -1L -> incomplete = true
                else -> used.set(cluster)
            }
        }
    }

    /** exFAT: eigene Belegungskarte ab Cluster [start]. */
    fun loadFromBitmap(start: Int, length: Long, progress: (Double) -> Unit) {
        val needed = (geo.clusterCount + 7L) / 8
        if (!geo.valid(start.toLong()) || length < needed) {
            incomplete = true
            return
        }
        var cluster = start
        var done = 0L
        while (done < needed) {
            val base = geo.offsetOf(cluster)
            val part = minOf(needed - done, geo.clusterBytes.toLong()).toInt()
            for (i in 0 until part) {
                val value = io.number(base + i, 1).toInt()
                if (value < 0) incomplete = true
                if (value <= 0) continue
                for (bit in 0..7) {
                    val number = (done + i) * 8 + bit + 2
                    if (value and (1 shl bit) != 0 && number <= geo.maxCluster) used.set(number.toInt())
                }
            }
            done += part
            io.checkCancel()
            progress(done.toDouble() / needed)
            if (done < needed) {
                // done wächst in jedem Schritt, eine Schleife in der Kette endet deshalb von selbst.
                cluster = next(cluster)
                if (cluster == 0) {
                    incomplete = true
                    return
                }
            }
        }
    }
}
