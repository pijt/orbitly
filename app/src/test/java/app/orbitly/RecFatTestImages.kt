package app.orbitly

import java.io.IOException
import java.util.Random
import java.util.zip.CRC32

/** Datenträger im Speicher; nur beschriebene Sektoren belegen Platz. */
internal class RecFatDisk(override val sizeBytes: Long, override val sectorSize: Int = 512) : RecBlockSource {
    override val name = "Test"
    private val sectors = HashMap<Long, ByteArray>()
    val broken = HashSet<Long>()
    var dead = false
    var reads = 0

    override fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
        reads++
        if (dead) throw IOException("abgezogen")
        if (offset >= sizeBytes) return -1
        val n = minOf(length.toLong(), sizeBytes - offset).toInt()
        for (s in offset / 512..(offset + n - 1) / 512) if (s in broken) throw IOException("Sektor $s")
        copy(offset, buffer, bufferOffset, n, write = false)
        return n
    }

    fun put(offset: Long, data: ByteArray) = copy(offset, data, 0, data.size, write = true)
    fun get(offset: Long, length: Int): ByteArray = ByteArray(length).also { copy(offset, it, 0, length, write = false) }
    fun number(offset: Long, width: Int, value: Long) = put(offset, ByteArray(width) { (value ushr (8 * it)).toByte() })
    fun number(offset: Long, width: Int): Long = get(offset, width).recNumber(0, width)
    fun touched(): List<Long> = sectors.keys.sorted()

    private fun copy(offset: Long, data: ByteArray, from: Int, length: Int, write: Boolean) {
        var done = 0
        while (done < length) {
            val at = offset + done
            val inside = (at % 512).toInt()
            val n = minOf(length - done, 512 - inside)
            if (write) {
                data.copyInto(sectors.getOrPut(at / 512) { ByteArray(512) }, inside, from + done, from + done + n)
            } else {
                val sector = sectors[at / 512]
                if (sector == null) data.fill(0, from + done, from + done + n) else sector.copyInto(data, from + done, inside, inside + n)
            }
            done += n
        }
    }

    override fun close() = Unit
}

internal class RecFatSinkFake(private val cancelAfter: Int = Int.MAX_VALUE) : RecSink {
    val items = ArrayList<RecFound>()
    val bad = ArrayList<Long>()
    val steps = ArrayList<Long>()
    private var asked = 0
    override val isCancelled: Boolean get() = asked++ >= cancelAfter
    override fun found(item: RecFound) { items += item }
    override fun progress(done: Long, total: Long) { steps += done }
    override fun unreadable(offset: Long, length: Long) { bad += offset }
}

internal fun recFatScan(disk: RecBlockSource, volume: RecVolume = RecVolumes.list(disk).first()): List<RecFound> =
    RecFatSinkFake().also { RecFatScanner(volume).scan(disk, it) }.items

internal fun RecFatDisk.content(item: RecFound): ByteArray =
    (item.location as RecLocation.Extents).list.map { get(it.offset, it.length.toInt()) }.fold(ByteArray(0)) { a, b -> a + b }

/** Unverwechselbarer Inhalt mit echtem JPEG-Anfang. */
internal fun recFatJpeg(size: Int, seed: Long): ByteArray =
    ByteArray(size).also { Random(seed).nextBytes(it) }.also { byteArrayOf(-1, -40, -1, -32).copyInto(it) }

/** Kleiner FAT-Schreiber für Tests, unabhängig vom Leser nach der Formatbeschreibung gebaut. */
internal class RecFatBuilder(
    val disk: RecFatDisk,
    val bits: Int,
    val clusters: Int,
    val base: Long = 0,
    val perCluster: Int = 1,
    val sector: Int = 512,
) {
    val clusterBytes = perCluster * sector
    private val reserved = if (bits == 32) 32 else 1
    private val tableSectors = ((clusters + 2L) * bits / 8 + sector) / sector
    private val rootEntries = if (bits == 32) 0 else 512
    val tableAt = base + reserved.toLong() * sector
    private val rootAt = tableAt + 2 * tableSectors * sector
    private val heap = rootAt + rootEntries * 32L
    val totalSectors = (heap - base) / sector + clusters.toLong() * perCluster
    private val ends = HashMap<Int, Long>()
    private val owner = HashMap<Long, Pair<Int, Int>>()
    private var serial = 0
    var nextFree = 2
    val root: Int

    init {
        disk.put(base, byteArrayOf(0xEB.toByte(), 0x58, 0x90.toByte()) + "TESTTEST".toByteArray())
        disk.number(base + 11, 2, sector.toLong())
        disk.number(base + 13, 1, perCluster.toLong())
        disk.number(base + 14, 2, reserved.toLong())
        disk.number(base + 16, 1, 2)
        disk.number(base + 17, 2, rootEntries.toLong())
        disk.number(base + 21, 1, 0xF8)
        disk.number(base + 32, 4, totalSectors)
        if (bits == 32) {
            disk.number(base + 36, 4, tableSectors)
            disk.number(base + 44, 4, 2)
        } else {
            disk.number(base + 22, 2, tableSectors)
        }
        disk.put(base + (if (bits == 32) 71 else 43), "TESTLABEL  ".toByteArray())
        disk.number(base + 510, 2, 0xAA55)
        link(0, 0x0FFFFFF8)
        link(1, 0x0FFFFFFF)
        root = if (bits == 32) allocate(1).single() else 0
        ends[root] = 0
    }

    fun offsetOf(cluster: Int) = heap + (cluster - 2L) * clusterBytes

    fun link(cluster: Int, value: Int) {
        for (copy in 0..1) {
            val table = tableAt + copy * tableSectors * sector
            when (bits) {
                12 -> {
                    val at = table + cluster + cluster / 2
                    val old = disk.number(at, 2).toInt()
                    val v = value and 0xFFF
                    disk.number(at, 2, (if (cluster and 1 == 0) (old and 0xF000) or v else (old and 0xF) or (v shl 4)).toLong())
                }
                16 -> disk.number(table + cluster * 2L, 2, value.toLong() and 0xFFFF)
                else -> disk.number(table + cluster * 4L, 4, value.toLong())
            }
        }
    }

    fun allocate(count: Int): List<Int> = (nextFree until nextFree + count).toList().also { nextFree += count; chain(it) }

    fun chain(list: List<Int>) = list.forEachIndexed { i, c -> link(c, list.getOrElse(i + 1) { 0x0FFFFFFF }) }

    /** Legt eine Datei an und gibt die Stelle ihres Eintrags zurück. */
    fun file(name: String, data: ByteArray, folder: Int = root, short: String? = null, at: List<Int>? = null): Long {
        val count = (data.size + clusterBytes - 1) / clusterBytes
        val list = at?.also { chain(it) } ?: allocate(count)
        list.forEachIndexed { i, c ->
            disk.put(offsetOf(c), data.copyOfRange(i * clusterBytes, minOf(data.size, (i + 1) * clusterBytes)))
        }
        return entry(name, short, 0x20, list.firstOrNull() ?: 0, data.size.toLong(), folder, list)
    }

    fun folder(name: String, parent: Int = root): Int {
        val cluster = allocate(1).single()
        disk.put(offsetOf(cluster), ByteArray(clusterBytes))
        disk.put(offsetOf(cluster), slot(".          ", 0x10, cluster, 0))
        disk.put(offsetOf(cluster) + 32, slot("..         ", 0x10, if (parent == root) 0 else parent, 0))
        ends[cluster] = 64
        lastFolder = entry(name, null, 0x10, cluster, 0, parent, listOf(cluster))
        return cluster
    }

    var lastFolder = 0L
        private set

    private fun slot(short: String, attributes: Int, start: Int, size: Long): ByteArray = ByteArray(32).also {
        short.toByteArray(Charsets.ISO_8859_1).copyInto(it)
        fun put(at: Int, width: Int, value: Long) = repeat(width) { i -> it[at + i] = (value ushr (8 * i)).toByte() }
        put(11, 1, attributes.toLong())
        put(20, 2, (start ushr 16).toLong())
        put(22, 2, (13L shl 11) or (37L shl 5) or 5)
        put(24, 2, (44L shl 9) or (5L shl 5) or 17)
        put(26, 2, (start and 0xFFFF).toLong())
        put(28, 4, size)
    }

    private fun entry(name: String, short: String?, attributes: Int, start: Int, size: Long, folder: Int, chain: List<Int>): Long {
        val first = (short ?: name).first().uppercaseChar().let { if (it.code < 0x80) it else '_' }
        val alias = short ?: ("$first" + "%05d~1".format(serial++) + name.substringAfterLast('.', "").uppercase().take(3).padEnd(3))
        val slots = ArrayList<ByteArray>()
        if (short == null) {
            var sum = 0
            for (c in alias) sum = ((sum shr 1) + ((sum and 1) shl 7) + c.code) and 0xFF
            val units = name.map { it.code } + (if (name.length % 13 != 0) listOf(0) else emptyList())
            val parts = units.chunked(13).map { it + List(13 - it.size) { 0xFFFF } }
            parts.forEachIndexed { i, part ->
                val slot = ByteArray(32)
                slot[0] = ((i + 1) or (if (i == parts.lastIndex) 0x40 else 0)).toByte()
                slot[11] = 0x0F
                slot[13] = sum.toByte()
                (listOf(1, 3, 5, 7, 9) + listOf(14, 16, 18, 20, 22, 24) + listOf(28, 30)).forEachIndexed { k, at ->
                    slot[at] = part[k].toByte()
                    slot[at + 1] = (part[k] shr 8).toByte()
                }
                slots.add(0, slot)
            }
        }
        slots += slot(alias, attributes, start, size)
        var at = 0L
        for (slot in slots) {
            val position = ends.getValue(folder)
            at = place(folder, position)
            disk.put(at, slot)
            ends[folder] = position + 32
        }
        longParts[at] = slots.size - 1
        owner[at] = start to chain.size
        chains[at] = chain
        return at
    }

    private val more = HashMap<Int, ArrayList<Int>>()
    private val longParts = HashMap<Long, Int>()
    private val chains = HashMap<Long, List<Int>>()

    private fun place(folder: Int, position: Long): Long {
        if (folder == 0) return rootAt + position
        val list = more.getOrPut(folder) { arrayListOf(folder) }
        val index = (position / clusterBytes).toInt()
        while (list.size <= index) {
            list += allocate(1)
            chain(list)
            disk.put(offsetOf(list.last()), ByteArray(clusterBytes))
        }
        return offsetOf(list[index]) + position % clusterBytes
    }

    /** Löschen wie ein echtes System: Einträge markieren, Kette nullen, Inhalt stehen lassen. */
    fun delete(entry: Long, dropHigh: Boolean = false, keepChain: Boolean = false) {
        for (i in 0..longParts.getValue(entry)) disk.number(entry - i * 32L, 1, 0xE5)
        if (dropHigh) disk.number(entry + 20, 2, 0)
        val start = owner.getValue(entry).first
        if (!keepChain) (more[start] ?: chains.getValue(entry)).forEach { link(it, 0) }
    }
}

/** Kleiner exFAT-Schreiber für Tests. */
internal class RecExfatBuilder(val disk: RecFatDisk, val clusters: Int, val base: Long = 0, val perClusterShift: Int = 1) {
    val clusterBytes = 512 shl perClusterShift
    private val tableSectors = (clusters + 2L) * 4 / 512 + 1
    val tableAt = base + 24 * 512
    private val heap = tableAt + tableSectors * 512
    private val ends = HashMap<Int, Long>()
    private val chains = HashMap<Long, List<Int>>()
    var nextFree = 2
    val bitmap: Int
    val root: Int

    init {
        disk.put(base, byteArrayOf(0xEB.toByte(), 0x76, 0x90.toByte()) + "EXFAT   ".toByteArray())
        disk.number(base + 72, 8, (heap - base) / 512 + clusters.toLong() * (1 shl perClusterShift))
        disk.number(base + 80, 4, 24)
        disk.number(base + 84, 4, tableSectors)
        disk.number(base + 88, 4, (heap - base) / 512)
        disk.number(base + 92, 4, clusters.toLong())
        disk.number(base + 104, 2, 0x100)
        disk.number(base + 108, 1, 9)
        disk.number(base + 109, 1, perClusterShift.toLong())
        disk.number(base + 110, 1, 1)
        disk.number(base + 510, 2, 0xAA55)
        val bytes = (clusters + 7) / 8
        val map = (nextFree until nextFree + (bytes + clusterBytes - 1) / clusterBytes).toList()
        nextFree += map.size
        bitmap = map.first()
        root = nextFree++
        disk.number(base + 96, 4, root.toLong())
        chain(map)
        chain(listOf(root))
        (map + root).forEach { mark(it, true) }
        val label = ByteArray(32)
        label[0] = 0x83.toByte()
        label[1] = 5
        "STICK".toByteArray(Charsets.UTF_16LE).copyInto(label, 2)
        disk.put(offsetOf(root), label)
        val entry = offsetOf(root) + 32
        disk.number(entry, 1, 0x81)
        disk.number(entry + 20, 4, bitmap.toLong())
        disk.number(entry + 24, 8, bytes.toLong())
        ends[root] = 64
    }

    fun offsetOf(cluster: Int) = heap + (cluster - 2L) * clusterBytes
    fun link(cluster: Int, value: Long) = disk.number(tableAt + cluster * 4L, 4, value)
    fun chain(list: List<Int>) = list.forEachIndexed { i, c -> link(c, list.getOrNull(i + 1)?.toLong() ?: 0xFFFFFFFFL) }

    fun mark(cluster: Int, used: Boolean) {
        val at = offsetOf(bitmap) + (cluster - 2) / 8
        val bit = 1L shl ((cluster - 2) % 8)
        val old = disk.number(at, 1)
        disk.number(at, 1, if (used) old or bit else old and bit.inv())
    }

    /** Ohne [at] am Stück und ohne Kette, mit [at] als Kette in der Belegungstabelle. */
    fun file(name: String, data: ByteArray, folder: Int = root, at: List<Int>? = null): Long {
        val count = (data.size + clusterBytes - 1) / clusterBytes
        val list = at?.also { chain(it) } ?: (nextFree until nextFree + count).toList().also { nextFree += count }
        list.forEachIndexed { i, c ->
            mark(c, true)
            disk.put(offsetOf(c), data.copyOfRange(i * clusterBytes, minOf(data.size, (i + 1) * clusterBytes)))
        }
        return entry(name, 0x20, list, data.size.toLong(), folder, at == null)
    }

    fun folder(name: String, parent: Int = root): Pair<Int, Long> {
        val cluster = nextFree++
        mark(cluster, true)
        disk.put(offsetOf(cluster), ByteArray(clusterBytes))
        ends[cluster] = 0
        return cluster to entry(name, 0x10, listOf(cluster), clusterBytes.toLong(), parent, true)
    }

    private fun entry(name: String, attributes: Int, list: List<Int>, size: Long, folder: Int, contiguous: Boolean): Long {
        val parts = name.chunked(15)
        val set = ByteArray((2 + parts.size) * 32)
        fun put(at: Int, width: Int, value: Long) = repeat(width) { set[at + it] = (value ushr (8 * it)).toByte() }
        put(0, 1, 0x85)
        put(1, 1, 1L + parts.size)
        put(4, 2, attributes.toLong())
        put(12, 4, (((44L shl 9) or (5L shl 5) or 17) shl 16) or (13L shl 11) or (37L shl 5) or 5)
        put(21, 1, 150)
        put(23, 1, 0x80 or 8)
        put(32, 1, 0xC0)
        put(33, 1, if (contiguous) 3 else 1)
        put(35, 1, name.length.toLong())
        put(40, 8, size)
        put(52, 4, list.first().toLong())
        put(56, 8, size)
        parts.forEachIndexed { i, part ->
            put(64 + i * 32, 1, 0xC1)
            part.toByteArray(Charsets.UTF_16LE).copyInto(set, 66 + i * 32)
        }
        var sum = 0
        set.forEachIndexed { i, b ->
            if (i != 2 && i != 3) sum = (((sum shl 15) or (sum ushr 1)) + (b.toInt() and 0xFF)) and 0xFFFF
        }
        put(2, 2, sum.toLong())
        val at = offsetOf(folder) + ends.getValue(folder)
        disk.put(at, set)
        ends[folder] = ends.getValue(folder) + set.size
        chains[at] = list
        return at
    }

    /** Löschen: oberstes Bit jedes Eintrags und die Belegung löschen; die Kette bleibt stehen, außer bei [clearChain]. */
    fun delete(entry: Long, clearChain: Boolean = false) {
        for (i in 0..disk.number(entry + 1, 1).toInt()) disk.number(entry + i * 32L, 1, disk.number(entry + i * 32L, 1) and 0x7F)
        chains.getValue(entry).forEach { mark(it, false); if (clearChain) link(it, 0) }
    }
}

internal object RecFatTables {
    fun mbrRow(disk: RecFatDisk, table: Long, row: Int, type: Int, start: Long, count: Long) {
        val at = table + 446 + row * 16
        disk.number(at + 4, 1, type.toLong())
        disk.number(at + 8, 4, start)
        disk.number(at + 12, 4, count)
        disk.number(table + 510, 2, 0xAA55)
    }

    /** Schreibt GPT-Kopf und Liste; [parts] sind erster und letzter Sektor. */
    fun gpt(disk: RecFatDisk, unit: Int, parts: List<Triple<String, Long, Long>>, position: Long = 1, list: Long = 2) {
        mbrRow(disk, 0, 0, 0xEE, 1, 0xFFFFFFFFL)
        val rows = ByteArray(128 * 128)
        fun ByteArray.put(at: Int, width: Int, value: Long) = repeat(width) { this[at + it] = (value ushr (8 * it)).toByte() }
        parts.forEachIndexed { i, (name, from, to) ->
            rows.put(i * 128, 8, 0x4433EBD0A0A2L)
            rows.put(i * 128 + 32, 8, from)
            rows.put(i * 128 + 40, 8, to)
            name.toByteArray(Charsets.UTF_16LE).copyInto(rows, i * 128 + 56)
        }
        val head = ByteArray(92)
        "EFI PART".toByteArray().copyInto(head)
        head.put(8, 4, 0x10000)
        head.put(12, 4, 92)
        head.put(24, 8, position)
        head.put(72, 8, list)
        head.put(80, 4, 128)
        head.put(84, 4, 128)
        head.put(88, 4, CRC32().apply { update(rows) }.value)
        head.put(16, 4, CRC32().apply { update(head) }.value)
        disk.put(position * unit, head)
        disk.put(list * unit, rows)
    }
}
