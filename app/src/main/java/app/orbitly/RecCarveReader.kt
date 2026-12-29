package app.orbitly

import java.io.IOException
import java.util.zip.CRC32

/**
 * Bricht das Lesen einer Struktur ab. Ohne Stapelspur, weil das bei der Suche oft vorkommt.
 * [offset] ist nur bei [UNREADABLE] gesetzt.
 */
internal class RecCarveStop(val reason: Int, val offset: Long = -1) : RuntimeException(null, null, false, false) {
    companion object {
        const val END = 0
        const val UNREADABLE = 1
        const val CANCELLED = 2
    }
}

/**
 * Lesezugriff mit festem Speicherbedarf: ein großer Block für die Suche ([main]) und ein kleines, mitwachsendes
 * Fenster für das Verfolgen einer Dateistruktur. Beide werden wiederverwendet.
 */
internal class RecCarveReader(private val source: RecBlockSource, private val sink: RecSink) {
    val unit: Int = source.sectorSize.coerceIn(RecCarver.SECTOR, MAX_UNIT)
    val size: Long = realSize()

    /** Hinter den gültigen Daten bleibt ein Sektor Nullen, damit die Vorauswahl ohne Grenzprüfung lesen darf. */
    val main = ByteArray(RecCarver.BLOCK + RecCarver.SECTOR)
    private var mainStart = 0L
    private var mainLength = 0

    private val window = ByteArray(WINDOW_MAX)
    private var windowStart = 0L
    private var windowLength = 0
    private var windowNext = WINDOW_MIN

    /** Bisher über das Fenster gelesene Bytes und die am weitesten hinten gelesene Stelle seit dem letzten Zurücksetzen. */
    var windowBytes = 0L
        private set
    var reach = 0L

    /** Gerade benutzter Puffer; nach [ensure] liegt das gesuchte Byte darin. */
    var active: ByteArray = main
        private set
    private var activeStart = 0L
    private var activeLength = 0

    /** Länge der zuletzt gelesenen EBML-Zahl. */
    var lastLength = 0

    /** Lädt den Suchblock. Rückgabe: gültige Bytes; IOException, wenn schon der Anfang unlesbar ist. */
    fun loadMain(offset: Long, length: Int): Int {
        mainLength = 0
        useMain()
        val got = readFully(offset, main, length)
        main.fill(0, got, minOf(main.size, got + RecCarver.SECTOR))
        mainStart = offset
        mainLength = got
        useMain()
        return got
    }

    fun has(offset: Long, count: Int): Boolean = offset >= 0 && offset <= size - count

    fun checkCancelled() {
        if (sink.isCancelled) throw CANCELLED
    }

    /** Sorgt dafür, dass [offset] im aktiven Puffer liegt, und gibt den Index dort zurück. */
    fun ensure(offset: Long): Int {
        val i = offset - activeStart
        if (i >= 0 && i < activeLength) return i.toInt()
        return switchTo(offset)
    }

    /** Ab dem von [ensure] gelieferten Index lesbare Bytes. */
    fun available(index: Int): Int = activeLength - index

    fun u8(offset: Long): Int {
        val i = offset - activeStart
        if (i >= 0 && i < activeLength) return active[i.toInt()].toInt() and 0xFF
        // Erst umschalten, dann zugreifen: switchTo tauscht den aktiven Puffer aus.
        val index = switchTo(offset)
        return active[index].toInt() and 0xFF
    }

    /** Wie [u8], hinter dem Ende der Quelle aber 0. */
    fun peek(offset: Long): Int = if (offset in 0 until size) u8(offset) else 0

    fun u16be(o: Long): Int = (u8(o) shl 8) or u8(o + 1)
    fun u16le(o: Long): Int = u8(o) or (u8(o + 1) shl 8)
    fun i32be(o: Long): Int = (u16be(o) shl 16) or u16be(o + 2)
    fun i32le(o: Long): Int = u16le(o) or (u16le(o + 2) shl 16)
    fun u32be(o: Long): Long = i32be(o).toLong() and 0xFFFFFFFFL
    fun u32le(o: Long): Long = i32le(o).toLong() and 0xFFFFFFFFL

    /** 64-Bit-Zahlen über 2^63 werden negativ; Aufrufer prüfen das. */
    fun i64be(o: Long): Long = (u32be(o) shl 32) or u32be(o + 4)
    fun i64le(o: Long): Long = u32le(o) or (u32le(o + 4) shl 32)

    fun matches(offset: Long, text: String): Boolean {
        if (!has(offset, text.length)) return false
        for (i in text.indices) if (u8(offset + i) != text[i].code) return false
        return true
    }

    /** Erste Stelle mit [value] in [from, limit) oder -1. */
    fun indexOf(value: Int, from: Long, limit: Long): Long = indexOf(value, value, from, limit)

    fun indexOf(a: Int, b: Int, from: Long, limit: Long): Long {
        val x = a.toByte()
        val y = b.toByte()
        val stop = minOf(limit, size)
        var p = from
        while (p < stop) {
            val i = ensure(p)
            val end = i + minOf(available(i).toLong(), stop - p).toInt()
            val data = active
            for (k in i until end) {
                val v = data[k]
                if (v == x || v == y) return p + (k - i)
            }
            p += end - i
        }
        return -1
    }

    /** Stelle hinter dem letzten Byte ungleich 0 in [from, limit); [from], wenn alles 0 ist. */
    fun endOfContent(from: Long, limit: Long): Long {
        val stop = minOf(limit, size)
        var p = from
        var last = from
        while (p < stop) {
            val i = ensure(p)
            val end = i + minOf(available(i).toLong(), stop - p).toInt()
            var k = end - 1
            while (k >= i && active[k] == 0.toByte()) k--
            if (k >= i) last = p + (k - i) + 1
            p += end - i
        }
        return last
    }

    fun isZero(from: Long, limit: Long): Boolean {
        for (p in from until limit) if (u8(p) != 0) return false
        return true
    }

    fun crc(crc: CRC32, from: Long, to: Long) {
        var p = from
        while (p < to) {
            val i = ensure(p)
            val n = minOf(available(i).toLong(), to - p).toInt()
            crc.update(active, i, n)
            p += n
        }
    }

    private fun useMain() {
        active = main
        activeStart = mainStart
        activeLength = mainLength
    }

    private fun switchTo(offset: Long): Int {
        if (offset < 0 || offset >= size) throw END
        if (offset >= mainStart && offset < mainStart + mainLength) {
            useMain()
        } else {
            if (offset < windowStart || offset >= windowStart + windowLength) loadWindow(offset)
            active = window
            activeStart = windowStart
            activeLength = windowLength
        }
        return (offset - activeStart).toInt()
    }

    private fun loadWindow(offset: Long) {
        checkCancelled()
        // Fortlaufendes Lesen vergrößert das Fenster, Sprünge fangen wieder klein an.
        windowNext = if (windowLength > 0 && offset == windowStart + windowLength) {
            minOf(windowNext * 2, WINDOW_MAX)
        } else {
            WINDOW_MIN
        }
        val start = offset - offset % unit
        windowLength = 0
        windowStart = start
        val got = try {
            readFully(start, window, windowNext)
        } catch (_: IOException) {
            try {
                readFully(start, window, unit)
            } catch (_: IOException) {
                throw RecCarveStop(RecCarveStop.UNREADABLE, start)
            }
        }
        if (got <= offset - start) throw RecCarveStop(RecCarveStop.UNREADABLE, start)
        windowLength = got
        windowBytes += got
        reach = maxOf(reach, start + got)
    }

    private fun readFully(offset: Long, target: ByteArray, length: Int): Int {
        val want = minOf(length.toLong(), size - offset).toInt()
        var got = 0
        while (got < want) {
            val n = try {
                source.read(offset + got, target, got, want - got)
            } catch (e: IOException) {
                if (got > 0) return got
                throw e
            }
            if (n <= 0) break
            got += minOf(n, want - got)
        }
        if (got <= 0) throw IOException("keine Daten")
        return got
    }

    /** Manche Quellen kennen ihre Größe nicht oder nennen eine zu große; dann wird das Ende gesucht. */
    private fun realSize(): Long {
        val probe = ByteArray(1)
        fun exists(offset: Long): Boolean = try {
            source.read(offset, probe, 0, 1) > 0
        } catch (_: IOException) {
            true
        }
        val stated = source.sizeBytes
        if (stated > 0 && exists(stated - 1)) return stated
        if (!exists(0)) return 0
        var low = 0L
        var high = if (stated > 0) stated - 1 else 1L
        while (stated <= 0 && high < MAX_SOURCE && exists(high)) {
            low = high
            high *= 2
        }
        while (high - low > 1) {
            val middle = low + (high - low) / 2
            if (exists(middle)) low = middle else high = middle
        }
        return low + 1
    }

    companion object {
        private const val WINDOW_MIN = 16 * 1024
        private const val WINDOW_MAX = 256 * 1024
        private const val MAX_UNIT = WINDOW_MIN
        private const val MAX_SOURCE = 1L shl 46
        private val END = RecCarveStop(RecCarveStop.END)
        private val CANCELLED = RecCarveStop(RecCarveStop.CANCELLED)
    }
}

/** Ergebnis einer Strukturprüfung; ein Objekt wird für alle Kandidaten wiederverwendet. */
internal class RecCarveHit {
    var start = 0L
    var extension = ""
    var kind = RecKind.OTHER
    var end = 0L
    var quality = RecQuality.UNKNOWN
    var note: String? = null

    /** Kopf und zweite Prüfung stimmen: Ab hier lohnt sich auch ein abgeschnittener Fund. */
    var confirmed = false

    fun reset(at: Long) {
        start = at
        end = at
        confirmed = false
        note = null
        quality = RecQuality.UNKNOWN
    }

    fun type(ext: String, k: RecKind) {
        extension = ext
        kind = k
    }

    fun good(at: Long): Boolean = finish(at, RecQuality.GOOD, null)

    fun partial(at: Long, text: String = NOTE_PARTIAL): Boolean = finish(at, RecQuality.PARTIAL, text)

    fun unknown(at: Long, text: String = NOTE_UNKNOWN): Boolean = finish(at, RecQuality.UNKNOWN, text)

    /** Struktur reißt bei [at] ab: nur melden, wenn der Anfang bestätigt ist. */
    fun broken(at: Long): Boolean = confirmed && partial(at)

    private fun finish(at: Long, q: RecQuality, text: String?): Boolean {
        end = at
        quality = q
        note = text
        return at > start
    }

    companion object {
        const val NOTE_PARTIAL = "Ein Teil fehlt oder wurde überschrieben."
        const val NOTE_UNKNOWN = "Das Ende ist nicht sicher erkennbar. Am Schluss können fremde Daten stehen."
        const val NOTE_NO_START = "Der Anfang fehlt."
    }
}
