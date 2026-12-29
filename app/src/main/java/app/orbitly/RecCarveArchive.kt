package app.orbitly

import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** Packt Deflate-Daten nur zum Prüfen aus: So steht das Ende fest, auch wenn keine Länge angegeben ist. */
internal class RecCarveInflate(private val r: RecCarveReader) {
    private var inflater: Inflater? = null
    private val output = ByteArray(64 * 1024)
    private val sum = CRC32()

    /** Nach [run]: ausgepackte Länge, Prüfsumme und die Stelle, bis zu der gelesen wurde. */
    var length = 0L
        private set
    var position = 0L
        private set
    val crc: Long get() = sum.value

    fun close() {
        inflater?.end()
        inflater = null
    }

    /** Rückgabe: Ende der gepackten Daten oder -1. Ab [CONFIRM] fehlerfreien Bytes gilt [hit] als bestätigt. */
    fun run(from: Long, hit: RecCarveHit): Long {
        val z = inflater ?: Inflater(true).also { inflater = it }
        z.reset()
        sum.reset()
        length = 0
        position = from
        var p = from
        try {
            while (!z.finished()) {
                if (z.needsInput()) {
                    position = p
                    val i = r.ensure(p)
                    val n = minOf(r.available(i), 64 * 1024)
                    z.setInput(r.active, i, n)
                    p += n
                }
                val n = z.inflate(output)
                if (n > 0) {
                    r.checkCancelled()
                    sum.update(output, 0, n)
                    length += n
                    if (length >= CONFIRM) hit.confirmed = true
                } else if (z.needsDictionary() || !z.finished() && !z.needsInput()) {
                    return -1
                }
            }
        } catch (_: DataFormatException) {
            position = maxOf(from, p - z.remaining)
            return -1
        }
        position = p - z.remaining
        return position
    }

    private companion object {
        const val CONFIRM = 4096
    }
}

/** Archive: ZIP samt Büro-Dokumenten, EPUB und APK, 7Z, RAR, GZ, TAR. */
internal class RecCarveArchive(private val r: RecCarveReader, private val inflate: RecCarveInflate) {
    private val crc = CRC32()

    // ---- ZIP ----

    fun zip(s: Long, h: RecCarveHit): Boolean {
        h.type("zip", RecKind.ARCHIVE)
        var p = s
        var types = false
        var office = ""
        while (r.has(p, 4) && r.i32be(p) == LOCAL) {
            val flags = r.u16le(p + 6)
            val method = r.u16le(p + 8)
            val nameLength = r.u16le(p + 26)
            val name = p + 30
            if (r.u8(p + 4) > 90 || method !in ZIP_METHODS || nameLength !in 1..4096 || !isName(name, nameLength)) {
                return h.broken(p)
            }
            h.confirmed = true
            when {
                p == s && method == 0 && r.matches(name, "mimetype") && nameLength == 8 -> {
                    val text = name + 8 + r.u16le(p + 28)
                    when {
                        r.matches(text, "application/epub+zip") -> h.type("epub", RecKind.DOCUMENT)
                        r.matches(text, "$OPEN_DOCUMENT.text") -> h.type("odt", RecKind.DOCUMENT)
                        r.matches(text, "$OPEN_DOCUMENT.spreadsheet") -> h.type("ods", RecKind.DOCUMENT)
                        r.matches(text, "$OPEN_DOCUMENT.presentation") -> h.type("odp", RecKind.DOCUMENT)
                    }
                }
                nameLength == 19 && r.matches(name, "[Content_Types].xml") -> types = true
                nameLength == 19 && r.matches(name, "AndroidManifest.xml") -> h.type("apk", RecKind.ARCHIVE)
                r.matches(name, "word/") -> office = "docx"
                r.matches(name, "xl/") -> office = "xlsx"
                r.matches(name, "ppt/") -> office = "pptx"
            }
            if (types && office.isNotEmpty()) h.type(office, RecKind.DOCUMENT)
            val data = name + nameLength + r.u16le(p + 28)
            var packed = r.u32le(p + 18)
            var large = packed == 0xFFFFFFFFL
            if (large) {
                packed = zip64Size(name + nameLength, data, r.u32le(p + 22) == 0xFFFFFFFFL)
                if (packed < 0) return h.partial(p)
            }
            if (flags and 8 != 0 && packed == 0L) {
                p = afterOpenEntry(data, method, flags, h)
                if (p < 0) return h.partial(-p)
            } else {
                if (packed > r.size - data) return h.partial(r.size)
                p = data + packed
                if (flags and 8 != 0) {
                    // Größen stehen im Kopf und noch einmal dahinter.
                    if (r.has(p, 4) && r.i32be(p) == DESCRIPTOR) p += 4
                    p += 12
                    if (r.i32beOrZero(p) !in ZIP_NEXT && r.i32beOrZero(p + 8) in ZIP_NEXT) {
                        p += 8
                        large = true
                    }
                }
            }
        }
        if (p > r.size) return h.partial(r.size)
        return zipDirectory(s, p, h)
    }

    private fun RecCarveReader.i32beOrZero(p: Long): Int = if (has(p, 4)) i32be(p) else 0

    private fun isName(p: Long, length: Int): Boolean {
        for (i in 0 until minOf(length, 64)) if (r.u8(p + i) < 0x20) return false
        return true
    }

    private fun zip64Size(from: Long, end: Long, both: Boolean): Long {
        var p = from
        while (p + 4 <= end) {
            val size = r.u16le(p + 2)
            if (r.u16le(p) == 1 && size >= if (both) 16 else 8) return r.i64le(p + if (both) 12 else 4)
            p += 4 + size
        }
        return -1
    }

    /** Eintrag ohne Längenangabe. Rückgabe: Stelle dahinter oder negativ die Stelle, an der die Daten abreißen. */
    private fun afterOpenEntry(data: Long, method: Int, flags: Int, h: RecCarveHit): Long {
        if (method == 8 && flags and 1 == 0) {
            val end = inflate.run(data, h)
            if (end < 0) return -inflate.position
            val next = afterDescriptor(end, end - data)
            return if (next < 0) -end else next
        }
        // Ungepackt oder verschlüsselt: die Längenangabe dahinter muss zum Abstand passen.
        val limit = minOf(r.size, data + MAX_OPEN_ENTRY)
        var q = r.indexOf('P'.code, data, limit)
        while (q >= 0) {
            if (r.has(q, 16) && r.i32be(q) == DESCRIPTOR) {
                val next = afterDescriptor(q, q - data)
                if (next > 0) return next
            } else if (r.has(q, 4) && r.i32be(q) in ZIP_NEXT && q - 12 >= data && r.u32le(q - 8) == q - 12 - data) {
                return q
            }
            q = r.indexOf('P'.code, q + 1, limit)
        }
        return -limit
    }

    private fun afterDescriptor(from: Long, packed: Long): Long {
        val p = if (r.i32be(from) == DESCRIPTOR) from + 4 else from
        if (r.i64le(p + 4) == packed && r.i32beOrZero(p + 20) in ZIP_NEXT) return p + 20
        return if (r.u32le(p + 4) == packed and 0xFFFFFFFFL) p + 12 else -1
    }

    private fun zipDirectory(s: Long, from: Long, h: RecCarveHit): Boolean {
        var p = from
        if (!r.has(p, 4)) return h.broken(r.size)
        if (r.i32be(p) !in ZIP_NEXT) {
            // Signaturblock eines APK zwischen Inhalt und Verzeichnis.
            val size = r.i64le(p)
            if (size !in 24..MAX_SIGNATURE || !r.matches(p + size - 8, "APK Sig Block 42")) return h.broken(p)
            p += 8 + size
        }
        val directory = p
        var entries = 0L
        while (r.i32be(p) == CENTRAL) {
            p += 46 + r.u16le(p + 28) + r.u16le(p + 30) + r.u16le(p + 32)
            entries++
        }
        val directorySize = p - directory
        if (r.i32be(p) == SIGNATURE) p += 6 + r.u16le(p + 4)
        if (r.i32be(p) == END_64) {
            val size = r.i64le(p + 4)
            if (size !in 44..MAX_SIGNATURE) return h.broken(p)
            p += 12 + size
            if (r.i32be(p) == LOCATOR_64) p += 20
        }
        if (entries == 0L || r.i32be(p) != END) return h.broken(p)
        val end = p + 22 + r.u16le(p + 20)
        val count = r.u16le(p + 10)
        val size = r.u32le(p + 12)
        val offset = r.u32le(p + 16)
        val fits = (count == 0xFFFF || count.toLong() == entries and 0xFFFF) &&
            (size == 0xFFFFFFFFL || size == directorySize) &&
            (offset == 0xFFFFFFFFL || offset == directory - s)
        return if (fits) h.good(end) else h.partial(end)
    }

    // ---- 7Z ----

    fun sevenZip(s: Long, h: RecCarveHit): Boolean {
        h.type("7z", RecKind.ARCHIVE)
        if (r.u8(s + 4) != 0x27 || r.u8(s + 5) != 0x1C || r.u8(s + 6) != 0) return false
        crc.reset()
        r.crc(crc, s + 12, s + 32)
        if (crc.value != r.u32le(s + 8)) return false
        h.confirmed = true
        val offset = r.i64le(s + 12)
        val size = r.i64le(s + 20)
        if (offset < 0 || size < 0 || offset > r.size - s - 32 || size > r.size - s - 32 - offset) return h.partial(r.size)
        val directory = s + 32 + offset
        if (size > MAX_SIGNATURE) return h.unknown(directory + size)
        crc.reset()
        r.crc(crc, directory, directory + size)
        return if (crc.value == r.u32le(s + 28)) h.good(directory + size) else h.partial(directory + size)
    }

    // ---- RAR ----

    fun rar(s: Long, h: RecCarveHit): Boolean {
        h.type("rar", RecKind.ARCHIVE)
        return when {
            r.u8(s + 6) == 0 -> rar4(s, h)
            r.u8(s + 6) == 1 && r.u8(s + 7) == 0 -> rar5(s, h)
            else -> false
        }
    }

    private fun rar4(s: Long, h: RecCarveHit): Boolean {
        var p = s + 7
        var files = 0
        while (true) {
            // Alte Fassungen schreiben keinen Schlussblock.
            if (p == r.size && files > 0) return h.good(p)
            val type = r.u8(p + 2)
            val flags = r.u16le(p + 3)
            val size = r.u16le(p + 5)
            val valid = size >= 7 && type in 0x72..0x7B && (type == 0x73) == (p == s + 7)
            if (!valid) return if (files > 0) h.unknown(p) else h.broken(p)
            if (type == 0x73 || type == 0x74 || type == 0x7B) {
                crc.reset()
                r.crc(crc, p + 2, p + size)
                if (crc.value.toInt() and 0xFFFF != r.u16le(p)) return h.broken(p)
            }
            h.confirmed = true
            if (type == 0x7B) return h.good(p + size)
            if (type == 0x73 && flags and 0x80 != 0) return encrypted(s, h)
            var next = p + size
            if (flags and 0x8000 != 0) next += r.u32le(p + 7)
            if (type == 0x74 || type == 0x7A) {
                if (flags and 0x100 != 0 && size >= 40) {
                    val high = r.u32le(p + 32)
                    if (high > 0xFFFF) return h.broken(p)
                    next += high shl 32
                }
                if (type == 0x74) files++
            }
            if (next > r.size) return h.partial(r.size)
            p = next
        }
    }

    private fun rar5(s: Long, h: RecCarveHit): Boolean {
        var p = s + 8
        while (true) {
            val size = rarNumber(p + 4)
            var q = p + 4 + r.lastLength
            if (size !in 2..MAX_RAR_HEADER) return h.broken(p)
            val end = q + size
            crc.reset()
            r.crc(crc, p + 4, end)
            if (crc.value != r.u32le(p)) return h.broken(p)
            h.confirmed = true
            val type = rarNumber(q)
            q += r.lastLength
            val flags = rarNumber(q)
            q += r.lastLength
            if (type == 5L) return h.good(end)
            if (type == 4L) return encrypted(s, h)
            if (flags and 1 != 0L) {
                rarNumber(q)
                q += r.lastLength
            }
            val data = if (flags and 2 != 0L) rarNumber(q) else 0L
            if (data < 0) return h.broken(p)
            if (data > r.size - end) return h.partial(r.size)
            p = end + data
        }
    }

    private fun encrypted(s: Long, h: RecCarveHit): Boolean =
        h.unknown(minOf(r.size, s + MAX_ENCRYPTED), "Verschlüsselt, das Ende ist nicht erkennbar. Am Schluss können fremde Daten stehen.")

    private fun rarNumber(p: Long): Long {
        var v = 0L
        for (i in 0..9) {
            val b = r.u8(p + i)
            v = v or ((b and 0x7F).toLong() shl (7 * i))
            if (b < 0x80) {
                r.lastLength = i + 1
                return v
            }
        }
        r.lastLength = 10
        return -1
    }

    // ---- GZ ----

    fun gzip(s: Long, h: RecCarveHit): Boolean {
        h.type("gz", RecKind.ARCHIVE)
        var p = s
        do {
            val data = gzipData(p)
            if (data < 0) return h.broken(p)
            val end = inflate.run(data, h)
            if (end < 0) return h.broken(inflate.position)
            if (r.u32le(end) != inflate.crc || r.u32le(end + 4) != inflate.length and 0xFFFFFFFFL) return h.broken(end + 8)
            h.confirmed = true
            p = end + 8
        } while (r.has(p, 18) && r.u16be(p) == 0x1F8B && r.u8(p + 2) == 8)
        return h.good(p)
    }

    private fun gzipData(s: Long): Long {
        val flags = r.u8(s + 3)
        val system = r.u8(s + 9)
        if (flags > 0x1F || r.u8(s + 8) !in GZIP_EXTRA || system > 13 && system != 255) return -1
        var p = s + 10
        if (flags and 4 != 0) p += 2 + r.u16le(p)
        for (bit in intArrayOf(8, 16)) {
            if (flags and bit == 0) continue
            val end = r.indexOf(0, p, p + 4096)
            if (end < 0) return -1
            p = end + 1
        }
        return if (flags and 2 != 0) p + 2 else p
    }

    // ---- TAR ----

    fun tar(s: Long, h: RecCarveHit): Boolean {
        h.type("tar", RecKind.ARCHIVE)
        var p = s
        while (true) {
            if (h.confirmed && p == r.size) return h.partial(p)
            if (r.u8(p) == 0 && r.isZero(p, minOf(r.size, p + 512))) break
            if (!r.matches(p + 257, "ustar") || !tarSum(p)) return h.broken(p)
            val size = tarSize(p + 124)
            if (size < 0) return h.broken(p)
            h.confirmed = true
            val type = r.u8(p + 156)
            var data = p + 512
            if (type == 'S'.code && r.u8(p + 482) == 1) {
                while (r.u8(data + 504) == 1) data += 512
                data += 512
            }
            // Verweise und Ordner haben keinen Inhalt, auch wenn eine Größe dasteht.
            val stored = if (type in '1'.code..'6'.code) 0L else size
            if (stored > r.size - data) return h.partial(r.size)
            p = data + (stored + 511) / 512 * 512
        }
        if (!h.confirmed) return false
        if (!r.has(p, 1024) || !r.isZero(p + 512, p + 1024)) return h.unknown(minOf(r.size, p + 512))
        // Üblich ist Auffüllen auf 10240 Bytes; nur mitnehmen, wenn dort wirklich Nullen stehen.
        val padded = s + (p + 1024 - s + 10239) / 10240 * 10240
        return h.good(if (padded <= r.size && r.isZero(p + 1024, padded)) padded else p + 1024)
    }

    private fun tarSum(p: Long): Boolean {
        val stated = octal(p + 148, 8)
        var sum = 0L
        for (i in 0 until 512) sum += if (i in 148..155) 0x20 else r.u8(p + i)
        return sum == stated
    }

    private fun tarSize(p: Long): Long {
        if (r.u8(p) and 0x80 == 0) return octal(p, 12)
        var v = (r.u8(p) and 0x7F).toLong()
        for (i in 1 until 12) {
            if (v > Long.MAX_VALUE shr 9) return -1
            v = (v shl 8) or r.u8(p + i).toLong()
        }
        return if (v > Long.MAX_VALUE / 2) -1 else v
    }

    private fun octal(from: Long, length: Int): Long {
        var v = 0L
        var digits = 0
        for (i in 0 until length) {
            val b = r.u8(from + i)
            when {
                b in 0x30..0x37 -> {
                    v = v * 8 + (b - 0x30)
                    digits++
                }
                b == 0x20 && digits == 0 -> Unit
                b == 0 || b == 0x20 -> return v
                else -> return -1
            }
        }
        return v
    }

    private companion object {
        const val LOCAL = 0x504B0304
        const val CENTRAL = 0x504B0102
        const val END = 0x504B0506
        const val END_64 = 0x504B0606
        const val LOCATOR_64 = 0x504B0607
        const val SIGNATURE = 0x504B0505
        const val DESCRIPTOR = 0x504B0708
        val ZIP_NEXT = intArrayOf(LOCAL, CENTRAL, END, END_64)
        val ZIP_METHODS = intArrayOf(0, 1, 2, 3, 4, 5, 6, 8, 9, 12, 14, 93, 95, 96, 97, 98, 99)
        val GZIP_EXTRA = intArrayOf(0, 2, 4)
        const val OPEN_DOCUMENT = "application/vnd.oasis.opendocument"
        const val MAX_OPEN_ENTRY = 256L shl 20
        const val MAX_SIGNATURE = 64L shl 20
        const val MAX_RAR_HEADER = 2L shl 20
        const val MAX_ENCRYPTED = 128L shl 20
    }
}
