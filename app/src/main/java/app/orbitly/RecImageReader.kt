package app.orbitly

import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Locale

/**
 * Der Datenträger ist weg (abgezogen, Karte gewechselt, antwortet nicht mehr). Anders als bei einem unlesbaren
 * Sektor lohnt Weitersuchen nicht: Danach scheitert jedes Lesen sofort. Die Meldung ist für Menschen gedacht.
 */
class RecSourceGoneException(message: String) : IOException(message)

/**
 * Rohes Lesen in ganzen Sektoren, nur vom [RecBufferedSource] benutzt. Offset und Länge sind Vielfache von
 * [sectorSize]; nur das letzte Stück einer Abbilddatei darf kürzer sein. Entweder alles gelesen oder [IOException].
 */
interface RecRawReader : Closeable {
    val sizeBytes: Long
    val sectorSize: Int
    fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int)
}

/**
 * Macht aus sektorweisem Lesen eine Quelle mit beliebigen Grenzen und festem Speicherbedarf.
 * Scheitert ein Block, wird er bis zum einzelnen Sektor halbiert; danach wächst die Blockgröße wieder. Lesbares vor
 * einem defekten Sektor kommt als kürzeres Ergebnis zurück, erst das Lesen ab dem defekten Sektor wirft.
 */
class RecBufferedSource(
    override val name: String,
    private val reader: RecRawReader,
    bufferSize: Int = DEFAULT_BUFFER,
) : RecBlockSource {
    override val sizeBytes: Long = reader.sizeBytes
    override val sectorSize: Int = reader.sectorSize

    private val maxBlock: Int
    private val cache: ByteArray
    private var cacheStart = 0L
    private var cacheLength = 0
    private var blockSize: Int
    private var gone: RecSourceGoneException? = null

    @Volatile
    private var closed = false

    init {
        require(sectorSize in 1..MAX_SECTOR && sizeBytes >= 0) { "Ungültige Quelle" }
        maxBlock = (bufferSize / sectorSize).coerceAtLeast(1) * sectorSize
        cache = ByteArray(maxBlock)
        blockSize = maxBlock
    }

    override fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
        require(offset >= 0) { "Negativer Offset" }
        require(bufferOffset >= 0 && length >= 0 && length <= buffer.size - bufferOffset) { "Ungültiger Bereich" }
        if (length == 0) return 0
        synchronized(this) {
            if (offset >= sizeBytes) {
                ensureOpen()
                return -1
            }
            val wanted = minOf(length.toLong(), sizeBytes - offset).toInt()
            var done = 0
            while (done < wanted) {
                ensureOpen()
                val pos = offset + done
                if (pos < cacheStart || pos >= cacheStart + cacheLength) {
                    try {
                        load(pos)
                    } catch (e: IOException) {
                        if (done > 0) return done
                        throw e
                    }
                }
                val from = (pos - cacheStart).toInt()
                val n = minOf(wanted - done, cacheLength - from)
                System.arraycopy(cache, from, buffer, bufferOffset + done, n)
                done += n
            }
            return done
        }
    }

    private fun load(pos: Long) {
        gone?.let { throw it }
        val start = pos - pos % sectorSize
        cacheLength = 0
        while (true) {
            ensureOpen()
            val length = minOf(blockSize.toLong(), sizeBytes - start).toInt()
            try {
                reader.readAt(start, cache, 0, length)
                cacheStart = start
                cacheLength = length
                blockSize = minOf(maxBlock.toLong(), blockSize * 2L).toInt()
                return
            } catch (e: RecSourceGoneException) {
                gone = e
                throw e
            } catch (e: IOException) {
                if (length <= sectorSize) {
                    blockSize = sectorSize
                    throw e
                }
                // Ganze Sektoren und immer weniger als zuvor.
                blockSize = (length / sectorSize / 2).coerceAtLeast(1) * sectorSize
            }
        }
    }

    private fun ensureOpen() {
        if (closed) throw IOException("Die Quelle ist geschlossen.")
    }

    /** Wartet einen laufenden Lesevorgang ab und gehört deshalb nicht auf den Hauptthread. */
    override fun close() {
        closed = true
        synchronized(this) { reader.close() }
    }

    companion object {
        const val DEFAULT_BUFFER = 256 * 1024
        const val MAX_SECTOR = 65536
    }
}

/** Wahlfreies Lesen aus einer Abbilddatei. [owner] hält den Dateizugriff offen und wird mit geschlossen. */
class RecImageChannelReader(private val channel: FileChannel, private val owner: Closeable) : RecRawReader {
    override val sizeBytes: Long = channel.size()
    override val sectorSize: Int = 512

    override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int) {
        val target = ByteBuffer.wrap(buffer, bufferOffset, length)
        var pos = offset
        while (target.hasRemaining()) {
            val n = channel.read(target, pos)
            if (n <= 0) throw IOException("Die Abbilddatei ist kürzer als erwartet.")
            pos += n
        }
    }

    override fun close() {
        try {
            channel.close()
        } finally {
            owner.close()
        }
    }

    companion object {
        /** Beweist wahlfreies Lesen durch Lesen am Ende und danach am Anfang; Pipes scheitern daran. */
        fun isRandomAccess(channel: FileChannel): Boolean = try {
            val size = channel.size()
            val one = ByteBuffer.allocate(1)
            size > 0 && channel.read(one, size - 1) == 1 && run { one.clear(); channel.read(one, 0) == 1 }
        } catch (e: IOException) {
            false
        }
    }
}

/**
 * Kennungen der Dateisysteme auf einer Quelle, geschrieben wie im Android-Pfad `/storage/<Kennung>`.
 * So wird eine Karte wiedererkannt, auch wenn sie nach der Suche vom USB-Leser ins Gerät wandert.
 */
data class RecImageVolumeIds(val ids: Set<String>, val complete: Boolean) {
    companion object {
        private const val MAX_GPT_ENTRIES = 128

        fun of(source: RecBlockSource): RecImageVolumeIds = try {
            scan(source)
        } catch (e: IOException) {
            RecImageVolumeIds(emptySet(), false)
        }

        private fun scan(source: RecBlockSource): RecImageVolumeIds {
            val first = sector(source, 0) ?: return RecImageVolumeIds(emptySet(), false)
            volumeId(first)?.let { return RecImageVolumeIds(setOf(it), true) }
            if (u8(first, 510) != 0x55 || u8(first, 511) != 0xAA) return RecImageVolumeIds(emptySet(), false)

            val ids = mutableSetOf<String>()
            var complete = true
            var partitions = 0
            fun add(lba: Long) {
                partitions++
                val id = if (lba in 1..(source.sizeBytes / source.sectorSize)) {
                    sector(source, lba * source.sectorSize)?.let(::volumeId)
                } else null
                if (id == null) complete = false else ids += id
            }
            for (i in 0 until 4) {
                val entry = 446 + i * 16
                when (u8(first, entry + 4)) {
                    0x00 -> Unit
                    0xEE -> gptStarts(source)?.forEach(::add) ?: run { complete = false }
                    else -> add(u32(first, entry + 8))
                }
            }
            return RecImageVolumeIds(ids, complete && partitions > 0)
        }

        private fun gptStarts(source: RecBlockSource): List<Long>? {
            val size = source.sectorSize
            val header = sector(source, size.toLong()) ?: return null
            if (String(header, 0, 8, Charsets.US_ASCII) != "EFI PART") return null
            val table = u64(header, 72)
            val count = u32(header, 80)
            val entrySize = u32(header, 84)
            if (table !in 2..(source.sizeBytes / size) || count !in 1..MAX_GPT_ENTRIES.toLong()) return null
            if (entrySize !in 128L..4096L) return null
            val entry = ByteArray(128)
            val starts = mutableListOf<Long>()
            for (i in 0 until count) {
                if (!fill(source, table * size + i * entrySize, entry)) return null
                if ((0 until 16).any { entry[it].toInt() != 0 }) starts += u64(entry, 32)
            }
            return starts
        }

        /** FAT und exFAT: `1A2B-3C4D`; NTFS: 16 Hexziffern; sonst null. */
        internal fun volumeId(boot: ByteArray): String? {
            fun text(at: Int, n: Int) = String(boot, at, n, Charsets.US_ASCII)
            fun serial(at: Int) = u32(boot, at).let {
                String.format(Locale.ROOT, "%04X-%04X", it ushr 16, it and 0xFFFF)
            }
            return when {
                text(3, 8) == "EXFAT   " -> serial(100)
                text(3, 8) == "NTFS    " -> String.format(Locale.ROOT, "%016X", u64(boot, 72))
                text(82, 5) == "FAT32" && u8(boot, 66) in 0x28..0x29 -> serial(67)
                text(54, 3) == "FAT" && u8(boot, 38) in 0x28..0x29 -> serial(39)
                else -> null
            }
        }

        private fun sector(source: RecBlockSource, offset: Long): ByteArray? =
            ByteArray(512).takeIf { fill(source, offset, it) }

        private fun fill(source: RecBlockSource, offset: Long, target: ByteArray): Boolean {
            var done = 0
            while (done < target.size) {
                val n = source.read(offset + done, target, done, target.size - done)
                if (n <= 0) return false
                done += n
            }
            return true
        }

        private fun u8(b: ByteArray, at: Int) = b[at].toInt() and 0xFF
        private fun u32(b: ByteArray, at: Int) = (0 until 4).fold(0L) { v, i -> v or (u8(b, at + i).toLong() shl (8 * i)) }
        private fun u64(b: ByteArray, at: Int) = (0 until 8).fold(0L) { v, i -> v or (u8(b, at + i).toLong() shl (8 * i)) }
    }
}
