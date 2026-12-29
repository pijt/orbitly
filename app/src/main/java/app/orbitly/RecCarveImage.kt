package app.orbitly

import java.util.zip.CRC32

/** Bildformate: JPEG, PNG, GIF, BMP. WEBP steckt in RIFF, HEIC in der Box-Kette (siehe [RecCarveMedia]). */
internal class RecCarveImage(private val r: RecCarveReader) {
    private val crc = CRC32()

    fun jpeg(s: Long, h: RecCarveHit): Boolean {
        h.type("jpg", RecKind.IMAGE)
        val limit = s + MAX_JPEG
        var p = s + 2
        var restart = 0
        var frame = false
        var scans = 0
        while (p < limit) {
            val at = p
            if (r.u8(p) != 0xFF) return h.broken(p)
            while (r.u8(p) == 0xFF) if (++p - at > MAX_FILL) return h.broken(at)
            val marker = r.u8(p++)
            if (marker == 0xD9) return if (frame && scans > 0) h.good(p) else h.broken(p)
            val length = r.u16be(p)
            if (length < 2) return h.broken(at)
            val next = p + length
            val valid = when (marker) {
                0xDB -> quantTables(p + 2, next)
                0xC4 -> huffmanTables(p + 2, next)
                0xC0, 0xC1, 0xC2, 0xC3, 0xC9, 0xCA, 0xCB -> !frame && frameHeader(p, length)
                0xDA -> frame && r.u8(p + 2) in 1..4 && length == 6 + 2 * r.u8(p + 2)
                0xDD -> length == 4
                0xDC -> length == 4 && scans > 0
                0xCC, 0xFE -> true
                in 0xE0..0xEF -> scans == 0
                else -> false
            }
            if (!valid) return h.broken(at)
            when (marker) {
                0xDB -> h.confirmed = true
                0xC0, 0xC1, 0xC2, 0xC3, 0xC9, 0xCA, 0xCB -> {
                    frame = true
                    h.confirmed = true
                }
                0xDD -> restart = r.u16be(p + 2)
            }
            p = next
            if (marker == 0xDA) {
                scans++
                p = entropy(p, restart != 0)
                if (p < 0) return h.broken(-p)
            }
        }
        return h.confirmed && h.unknown(limit)
    }

    /** Überspringt Bilddaten. Rückgabe: Stelle der nächsten Marke; negativ, wenn die Daten dort abreißen. */
    private fun entropy(from: Long, restarts: Boolean): Long {
        var q = from
        var expected = 0
        var fill = 0
        while (true) {
            val f = r.indexOf(0xFF, q, q + MAX_QUIET)
            if (f < 0) {
                if (q + MAX_QUIET >= r.size) return -r.size
                return -r.endOfContent(q, q + MAX_QUIET)
            }
            when (val b = r.u8(f + 1)) {
                0x00 -> q = f + 2
                0xFF -> {
                    q = f + 1
                    if (++fill > MAX_FILL) return -f
                    continue
                }
                in 0xD0..0xD7 -> {
                    if (!restarts || b != 0xD0 + expected) return -f
                    expected = (expected + 1) and 7
                    q = f + 2
                }
                else -> return f
            }
            fill = 0
        }
    }

    private fun quantTables(from: Long, end: Long): Boolean {
        var p = from
        while (p < end) {
            val v = r.u8(p)
            if (v shr 4 > 1 || v and 15 > 3) return false
            p += 1 + 64 * ((v shr 4) + 1)
        }
        return p == end && end > from
    }

    private fun huffmanTables(from: Long, end: Long): Boolean {
        var p = from
        while (p < end) {
            val v = r.u8(p)
            if (v shr 4 > 1 || v and 15 > 3) return false
            var count = 0
            for (i in 1..16) count += r.u8(p + i)
            if (count > 256) return false
            p += 17 + count
        }
        return p == end && end > from
    }

    private fun frameHeader(p: Long, length: Int): Boolean {
        val depth = r.u8(p + 2)
        val parts = r.u8(p + 7)
        return (depth == 8 || depth == 12 || depth == 16) && r.u16be(p + 5) > 0 && parts in 1..4 && length == 8 + 3 * parts
    }

    fun png(s: Long, h: RecCarveHit): Boolean {
        h.type("png", RecKind.IMAGE)
        if (r.u8(s + 7) != 0x0A || r.u32be(s + 8) != 13L || r.i32be(s + 12) != IHDR) return false
        if (r.i32be(s + 16) <= 0 || r.i32be(s + 20) <= 0) return false
        var p = s + 8
        var data = false
        var damaged = false
        while (true) {
            if (h.confirmed && p == r.size) return h.partial(p)
            val length = r.u32be(p)
            val type = r.i32be(p + 4)
            if (length > Int.MAX_VALUE || !isLetters(type)) return h.broken(p)
            val end = p + 8 + length
            crc.reset()
            r.crc(crc, p + 4, end)
            val same = crc.value == r.u32be(end)
            if (type == IHDR) {
                if (!same || h.confirmed) return h.broken(p)
                h.confirmed = true
            }
            if (!same) damaged = true
            if (type == IDAT) data = true
            p = end + 4
            if (type == IEND) return if (length == 0L && data && !damaged) h.good(p) else h.partial(p)
        }
    }

    private fun isLetters(code: Int): Boolean {
        for (shift in 0..24 step 8) if (((code ushr shift) and 0xDF) !in 0x41..0x5A) return false
        return true
    }

    fun gif(s: Long, h: RecCarveHit): Boolean {
        h.type("gif", RecKind.IMAGE)
        val version = r.u8(s + 4)
        if (version != '7'.code && version != '9'.code || r.u8(s + 5) != 'a'.code) return false
        val width = r.u16le(s + 6)
        val height = r.u16le(s + 8)
        if (width == 0 || height == 0) return false
        val flags = r.u8(s + 10)
        var p = s + 13 + if (flags and 0x80 != 0) 3L shl ((flags and 7) + 1) else 0L
        var images = 0
        while (true) {
            val at = p
            when (r.u8(p)) {
                0x3B -> return if (images > 0) h.good(p + 1) else false
                0x21 -> {
                    val size = r.u8(p + 2)
                    val known = when (r.u8(p + 1)) {
                        0xF9 -> size == 4
                        0xFF -> size == 11
                        0x01 -> size == 12
                        0xFE -> true
                        else -> false
                    }
                    if (!known) return h.broken(at)
                    p = subBlocks(p + 2)
                }
                0x2C -> {
                    if (r.u16le(p + 5) == 0 || r.u16le(p + 7) == 0) return h.broken(at)
                    if (images == 0 && (r.u16le(p + 1) + r.u16le(p + 5) > width || r.u16le(p + 3) + r.u16le(p + 7) > height)) {
                        return h.broken(at)
                    }
                    val local = r.u8(p + 9)
                    p += 10 + if (local and 0x80 != 0) 3L shl ((local and 7) + 1) else 0L
                    if (r.u8(p) !in 2..8) return h.broken(at)
                    h.confirmed = true
                    p = subBlocks(p + 1)
                    images++
                }
                else -> return h.broken(at)
            }
            if (p - s > MAX_GIF) return h.confirmed && h.unknown(at)
        }
    }

    private fun subBlocks(from: Long): Long {
        var p = from
        while (true) {
            val n = r.u8(p)
            p += 1 + n
            if (n == 0) return p
        }
    }

    fun bmp(s: Long, h: RecCarveHit): Boolean {
        h.type("bmp", RecKind.IMAGE)
        val stated = r.u32le(s + 2)
        val pixels = r.u32le(s + 10)
        val header = r.i32le(s + 14)
        if (r.i32le(s + 6) != 0 || header !in BMP_HEADERS) return false
        val old = header == 12
        val width = if (old) r.u16le(s + 18).toLong() else r.i32le(s + 18).toLong()
        val height = if (old) r.u16le(s + 20).toLong() else Math.abs(r.i32le(s + 22).toLong())
        val planes = r.u16le(s + if (old) 22 else 26)
        val depth = r.u16le(s + if (old) 24 else 28)
        val packing = if (old) 0 else r.i32le(s + 30)
        if (planes != 1 || depth !in BMP_DEPTHS || packing !in 0..6) return false
        if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE) return false
        if (pixels < 14L + header || pixels > 14L + header + 4096) return false
        h.confirmed = true
        if (packing == 0 || packing == 3 || packing == 6) {
            val needed = pixels + (width * depth + 31) / 32 * 4 * height
            // Etwas Auffüllung am Schluss ist üblich, mehr spricht für eine falsche Größenangabe.
            return if (stated in needed..needed + 4096) h.good(s + stated) else h.unknown(s + needed)
        }
        return stated > pixels && h.good(s + stated)
    }

    private companion object {
        const val MAX_JPEG = 256L shl 20
        const val MAX_GIF = 512L shl 20
        const val MAX_SIDE = 100_000L

        /** So lange ohne ein einziges FF kommt in Bilddaten nicht vor. */
        const val MAX_QUIET = 1L shl 20
        const val MAX_FILL = 64
        val BMP_HEADERS = intArrayOf(12, 40, 52, 56, 64, 108, 124)
        val BMP_DEPTHS = intArrayOf(1, 4, 8, 16, 24, 32)
        val IHDR = RecCarveFormats.code("IHDR")
        val IDAT = RecCarveFormats.code("IDAT")
        val IEND = RecCarveFormats.code("IEND")
    }
}
