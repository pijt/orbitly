package app.orbitly

/** Abbruch durch den Nutzer; verlässt nie [RecFatScanner.scan]. */
internal class RecFatCancelled : RuntimeException()

/**
 * Liest kleine Strukturen blockweise mit festem Speicherbedarf. Unlesbare Sektoren werden gemeldet und übersprungen;
 * antwortet der Datenträger gar nicht mehr, wird er nicht weiter befragt.
 */
internal class RecFatIo(private val source: RecBlockSource, private val sink: RecSink? = null) {
    val size: Long = source.sizeBytes
    val sector: Int = source.sectorSize.takeIf { it in 512..65_536 && it and (it - 1) == 0 } ?: 512

    private class Block(val index: Long, val data: ByteArray, val length: Int, val bad: BooleanArray?)

    private val blockSize = maxOf(BLOCK, sector)
    private val cache = object : LinkedHashMap<Long, Block>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Block>?): Boolean = size > MAX_BLOCKS
    }
    private var last: Block? = null
    private var failuresInRow = 0
    private val reported = HashSet<Long>()

    val dead: Boolean get() = failuresInRow >= MAX_FAILURES

    fun checkCancel() {
        if (sink?.isCancelled == true) throw RecFatCancelled()
    }

    /** Kopie von [length] Bytes oder null, wenn auch nur ein Teil fehlt. */
    fun bytes(offset: Long, length: Int): ByteArray? {
        if (length < 0 || offset < 0 || offset > size - length) return null
        val out = ByteArray(length)
        var done = 0
        while (done < length) {
            val at = offset + done
            val block = block(at / blockSize) ?: return null
            val inside = (at % blockSize).toInt()
            val n = minOf(length - done, blockSize - inside)
            if (!usable(block, inside, n)) return null
            System.arraycopy(block.data, inside, out, done, n)
            done += n
        }
        return out
    }

    /** Vorzeichenlose Zahl aus 1, 2 oder 4 Bytes (Little Endian) oder -1, wenn sie nicht lesbar ist. */
    fun number(offset: Long, width: Int): Long {
        if (offset < 0 || offset > size - width) return -1
        val inside = (offset % blockSize).toInt()
        if (inside + width > blockSize) return bytes(offset, width)?.recNumber(0, width) ?: -1
        val block = block(offset / blockSize) ?: return -1
        if (!usable(block, inside, width)) return -1
        return block.data.recNumber(inside, width)
    }

    /** Einzelner Blick auf eine Stelle, ohne den Zwischenspeicher zu füllen. Kann kürzer als [length] sein. */
    fun peek(offset: Long, length: Int): ByteArray? {
        checkCancel()
        if (dead || offset < 0 || offset >= size) return null
        val wanted = minOf(length.toLong(), size - offset).toInt()
        val out = ByteArray(wanted)
        if (readFully(offset, out, 0, wanted)) return out
        report(offset, wanted)
        return null
    }

    private fun usable(block: Block, from: Int, length: Int): Boolean {
        if (from + length > block.length) return false
        val bad = block.bad ?: return true
        for (s in from / sector..(from + length - 1) / sector) if (bad[s]) return false
        return true
    }

    private fun block(index: Long): Block? {
        last?.let { if (it.index == index) return it }
        val block = cache[index] ?: run {
            checkCancel()
            if (dead) return null
            load(index).also { cache[index] = it }
        }
        last = block
        return block
    }

    private fun load(index: Long): Block {
        val start = index * blockSize
        val length = minOf(blockSize.toLong(), size - start).toInt()
        val data = ByteArray(length)
        if (readFully(start, data, 0, length)) return Block(index, data, length, null)
        val count = (length + sector - 1) / sector
        val bad = BooleanArray(count)
        var row = 0
        for (s in 0 until count) {
            checkCancel()
            val from = s * sector
            val n = minOf(sector, length - from)
            // Nach mehreren Fehlern hintereinander den Rest des Blocks aufgeben: Jeder Versuch kann Sekunden dauern.
            if (row < MAX_ROW && !dead && readFully(start + from, data, from, n)) {
                row = 0
            } else {
                bad[s] = true
                row++
                report(start + from, n)
            }
        }
        return Block(index, data, length, bad)
    }

    private fun report(offset: Long, length: Int) {
        if (reported.size < MAX_REPORTED && reported.add(offset)) sink?.unreadable(offset, length.toLong())
    }

    private fun readFully(offset: Long, into: ByteArray, at: Int, length: Int): Boolean {
        var done = 0
        while (done < length) {
            val n = try {
                source.read(offset + done, into, at + done, length - done)
            } catch (_: Exception) {
                -1
            }
            if (n <= 0 || n > length - done) {
                failuresInRow++
                return false
            }
            done += n
        }
        failuresInRow = 0
        return true
    }

    private companion object {
        const val BLOCK = 65_536
        const val MAX_BLOCKS = 32
        const val MAX_ROW = 8
        const val MAX_FAILURES = 128
        const val MAX_REPORTED = 100_000
    }
}

internal fun ByteArray.recNumber(offset: Int, width: Int): Long {
    var value = 0L
    for (i in width - 1 downTo 0) value = (value shl 8) or (this[offset + i].toLong() and 0xFF)
    return value
}

internal fun ByteArray.recU8(offset: Int): Int = this[offset].toInt() and 0xFF
internal fun ByteArray.recU16(offset: Int): Int = recNumber(offset, 2).toInt()
internal fun ByteArray.recU32(offset: Int): Long = recNumber(offset, 4)

/** 64 Bit; Werte ab 2^63 werden negativ und müssen vom Aufrufer verworfen werden. */
internal fun ByteArray.recU64(offset: Int): Long = recNumber(offset, 8)
internal fun ByteArray.recAscii(offset: Int, length: Int): String = String(this, offset, length, Charsets.ISO_8859_1)
