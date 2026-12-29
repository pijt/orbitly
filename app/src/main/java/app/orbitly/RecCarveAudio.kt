package app.orbitly

/** Tonformate ohne Behälter: MP3 (Rahmenkette), FLAC (Rahmenkette bis zur angekündigten Länge), OGG (Seitenkette). */
internal class RecCarveAudio(private val r: RecCarveReader) {

    // ---- MP3 ----

    fun id3(s: Long, h: RecCarveHit): Boolean {
        val audio = afterId3(s)
        if (audio < 0) return false
        var p = audio
        if (r.matches(p, "ID3")) p = afterId3(p)
        if (p < 0) return false
        if (r.matches(p, "fLaC")) return flac(s, p, h)
        // Manche Programme lassen zwischen Titelangaben und Ton Platz.
        val limit = minOf(r.size, p + MAX_GAP)
        while (p < limit && r.u8(p) == 0) p++
        return mp3(s, p, h, tagged = true)
    }

    private fun afterId3(p: Long): Long {
        if (!r.has(p, 10)) return -1
        val flags = r.u8(p + 5)
        if (r.u8(p + 3) !in 2..4 || r.u8(p + 4) == 0xFF || flags and 0x0F != 0) return -1
        var size = 0L
        for (i in 6..9) {
            val b = r.u8(p + i)
            if (b > 0x7F) return -1
            size = (size shl 7) or b.toLong()
        }
        val end = p + 10 + size + if (flags and 0x10 != 0) 10 else 0
        return if (end < r.size) end else -1
    }

    /** [s] ist der Dateianfang, [audio] der erste Rahmen. Ohne Titelangaben ([tagged]) wird strenger geprüft. */
    fun mp3(s: Long, audio: Long, h: RecCarveHit, tagged: Boolean): Boolean {
        h.type("mp3", RecKind.AUDIO)
        if (!r.has(audio, 4)) return false
        val first = r.i32be(audio)
        val firstLength = frameLength(first)
        if (firstLength == 0) return false
        val needed = if (tagged) 3 else 8
        var p = audio
        var frames = 0L
        var statedFrames = -1L
        var statedEnd = -1L
        while (r.has(p, 4) && p != statedEnd) {
            val header = r.i32be(p)
            if (header and SAME_STREAM != first and SAME_STREAM) break
            val length = frameLength(header)
            if (length == 0) break
            if (length > r.size - p) return h.confirmed && h.partial(r.size)
            p += length
            frames++
            if (frames == needed.toLong()) h.confirmed = true
            if (frames == 2L) {
                val info = audio + infoOffset(first)
                if (r.matches(info, "Xing") || r.matches(info, "Info")) {
                    val flags = r.i32be(info + 4)
                    if (flags and 1 != 0) statedFrames = r.u32be(info + 8)
                    if (flags and 2 != 0) statedEnd = audio + r.u32be(info + if (flags and 1 != 0) 12 else 8)
                }
            }
        }
        if (!h.confirmed) return false
        val stated = p == statedEnd || statedFrames > 0 && (frames == statedFrames || frames == statedFrames + 1)
        val chainEnd = p
        p = afterTrailingTags(p)
        val trailing = p > chainEnd
        if (!tagged && statedFrames < 0 && !startsClean(audio, first)) return h.partial(p, RecCarveHit.NOTE_NO_START)
        if (statedFrames > 0 && !stated && !trailing && frames < statedFrames) return h.partial(p)
        // Betriebssysteme füllen den angebrochenen letzten Sektor mit Nullen; das belegt das Ende.
        val rest = RecCarver.nextSector(p)
        val clean = p == r.size || rest > p && rest <= r.size && r.isZero(p, rest)
        return if (stated || trailing || clean) h.good(p) else h.unknown(p)
    }

    private fun afterTrailingTags(from: Long): Long {
        var p = from
        if (r.matches(p, "APETAGEX") && r.has(p, 32)) {
            val end = p + 32 + r.u32le(p + 12)
            if (end <= r.size && end - p < MAX_TAG) p = end
        }
        if (r.matches(p, "TAG") && r.has(p, 128)) p += 128
        return p
    }

    /** Länge eines Rahmens der Schicht III oder 0. */
    private fun frameLength(header: Int): Int {
        if (header ushr 21 != 0x7FF) return 0
        val version = header ushr 19 and 3
        val rate = header ushr 12 and 15
        val sampling = header ushr 10 and 3
        if (version == 1 || header ushr 17 and 3 != 1 || rate == 0 || rate == 15 || sampling == 3 || header and 3 == 2) return 0
        val hertz = SAMPLING[sampling] shr if (version == 3) 0 else if (version == 2) 1 else 2
        val bits = (if (version == 3) RATES_1 else RATES_2)[rate] * 1000
        return (if (version == 3) 144 else 72) * bits / hertz + (header ushr 9 and 1)
    }

    private fun sideInfo(header: Int): Int {
        val mono = header ushr 6 and 3 == 3
        return if (header ushr 19 and 3 == 3) (if (mono) 17 else 32) else (if (mono) 9 else 17)
    }

    private fun infoOffset(header: Int): Int = 4 + sideInfo(header)

    /** Der erste Rahmen einer Datei greift nie auf frühere zurück; ein Rahmen aus der Mitte meistens schon. */
    private fun startsClean(p: Long, header: Int): Boolean {
        val side = p + 4 + if (header ushr 16 and 1 == 0) 2 else 0
        return r.u8(side) == 0 && (header ushr 19 and 3 != 3 || r.u8(side + 1) and 0x80 == 0)
    }

    // ---- FLAC ----

    private var number = 0L
    private var blockSize = 0
    private var channels = 0
    private var bits = 0
    private var variable = false

    /** [s] ist der Dateianfang (eventuell mit ID3 davor), [flac] die Stelle von „fLaC“. */
    fun flac(s: Long, flac: Long, h: RecCarveHit): Boolean {
        h.type("flac", RecKind.AUDIO)
        if (r.u8(flac + 4) and 0x7F != 0 || r.i32be(flac + 4) and 0xFFFFFF != 34) return false
        val info = flac + 8
        val smallest = r.u16be(info)
        val rate = r.i32be(info + 10) ushr 12
        if (smallest < 16 || r.u16be(info + 2) < smallest || rate !in 1..655_350) return false
        val streamBits = (r.u16be(info + 12) ushr 4 and 0x1F) + 1
        val total = (r.u8(info + 13).toLong() and 15 shl 32) or r.u32be(info + 14)
        if (streamBits < 4) return false
        var p = flac + 4
        while (true) {
            val head = r.i32be(p)
            if (head ushr 24 and 0x7F == 0x7F) return false
            p += 4 + (head and 0xFFFFFF)
            if (head < 0) break
        }
        var headerLength = flacHeader(p, streamBits)
        if (headerLength == 0) return false
        h.confirmed = true
        var samples = 0L
        while (true) {
            samples += blockSize
            val expected = if (variable) number + blockSize else number + 1
            val last = total in 1..samples
            if (!last) {
                val next = nextFlacFrame(p + headerLength, blockSize.toLong() * channels * (bits + 1) / 8 + 256, expected, streamBits)
                if (next >= 0) {
                    p = next
                    headerLength = flacHeader(p, streamBits)
                    continue
                }
                flacHeader(p, streamBits)
            }
            val end = flacFrameEnd(p, headerLength)
            return when {
                end < 0 -> h.partial(p)
                last || total == 0L -> h.good(end)
                else -> h.partial(end)
            }
        }
    }

    private fun nextFlacFrame(from: Long, span: Long, expected: Long, streamBits: Int): Long {
        val limit = from + span
        var q = r.indexOf(0xFF, from, limit)
        while (q >= 0) {
            if (r.peek(q + 1) and 0xFE == 0xF8 && flacHeader(q, streamBits) > 0 && number == expected) return q
            q = r.indexOf(0xFF, q + 1, limit)
        }
        return -1
    }

    /** Liest einen Rahmenkopf samt Prüfsumme; Rückgabe ist seine Länge oder 0. */
    private fun flacHeader(p: Long, streamBits: Int): Int {
        if (r.peek(p) != 0xFF || r.peek(p + 1) and 0xFE != 0xF8) return 0
        val sizes = r.peek(p + 2)
        val layout = r.peek(p + 3)
        val sizeCode = sizes ushr 4
        val rateCode = sizes and 15
        if (sizeCode == 0 || rateCode == 15 || layout ushr 4 > 10 || layout and 1 != 0) return 0
        val depth = FLAC_BITS[layout ushr 1 and 7]
        if (depth < 0) return 0
        var q = p + 4
        val lead = r.peek(q++)
        val more = Integer.numberOfLeadingZeros(lead.inv() and 0xFF) - 24
        if (more == 1 || more > 7) return 0
        var value = if (more == 0) lead.toLong() else (lead and (0x7F ushr more)).toLong()
        for (i in 1 until more) {
            val b = r.peek(q++)
            if (b and 0xC0 != 0x80) return 0
            value = (value shl 6) or (b and 0x3F).toLong()
        }
        val size = when (sizeCode) {
            1 -> 192
            in 2..5 -> 576 shl (sizeCode - 2)
            6 -> r.peek(q++) + 1
            7 -> (r.peek(q++) shl 8 or r.peek(q++)) + 1
            else -> 256 shl (sizeCode - 8)
        }
        if (rateCode == 12) q++ else if (rateCode > 12) q += 2
        var crc = 0
        for (o in p until q) crc = CRC8[crc xor r.peek(o)]
        if (crc != r.peek(q)) return 0
        number = value
        blockSize = size
        channels = if (layout ushr 4 < 8) (layout ushr 4) + 1 else 2
        stereo = layout ushr 4
        bits = if (depth == 0) streamBits else depth
        variable = r.peek(p + 1) and 1 != 0
        return (q - p).toInt() + 1
    }

    private var stereo = 0
    private var bitPos = 0L
    private var bitLeft = 0
    private var bitByte = 0

    private fun bit(): Int {
        if (bitLeft == 0) {
            bitByte = r.u8(bitPos++)
            bitLeft = 8
        }
        return bitByte ushr --bitLeft and 1
    }

    private fun bitValue(n: Int): Int {
        var v = 0
        repeat(n) { v = v shl 1 or bit() }
        return v
    }

    private fun skipBits(n: Long) {
        if (n <= bitLeft) {
            bitLeft -= n.toInt()
            return
        }
        val rest = n - bitLeft
        bitPos += rest ushr 3
        bitLeft = 0
        val odd = (rest and 7).toInt()
        if (odd > 0) {
            bitByte = r.u8(bitPos++)
            bitLeft = 8 - odd
        }
    }

    /** Anzahl Nullen bis zur nächsten Eins; -1, wenn unsinnig viele. */
    private fun zeros(): Int {
        var n = 0
        while (true) {
            if (bitLeft == 0) {
                bitByte = r.u8(bitPos++)
                bitLeft = 8
            }
            val rest = bitByte and ((1 shl bitLeft) - 1)
            if (rest != 0) {
                val lead = bitLeft - (32 - Integer.numberOfLeadingZeros(rest))
                bitLeft -= lead + 1
                return n + lead
            }
            n += bitLeft
            bitLeft = 0
            if (n > 1 shl 24) return -1
        }
    }

    /** Liest den Rahmen ab [p] ganz durch; Rückgabe ist sein Ende, wenn auch die Prüfsumme stimmt, sonst -1. */
    private fun flacFrameEnd(p: Long, headerLength: Int): Long {
        bitPos = p + headerLength
        bitLeft = 0
        for (c in 0 until channels) {
            val side = stereo == 8 && c == 1 || stereo == 9 && c == 0 || stereo == 10 && c == 1
            if (!flacPart(bits + if (side) 1 else 0)) return -1
        }
        val end = bitPos
        var crc = 0
        for (o in p until end) crc = (crc shl 8 and 0xFFFF) xor CRC16[(crc ushr 8) xor r.u8(o)]
        return if (crc == r.u16be(end)) end + 2 else -1
    }

    private fun flacPart(depth: Int): Boolean {
        if (bit() != 0) return false
        val type = bitValue(6)
        var width = depth
        if (bit() == 1) width -= zeros() + 1
        if (width < 1) return false
        val order = when {
            type == 0 -> {
                skipBits(width.toLong())
                return true
            }
            type == 1 -> {
                skipBits(width.toLong() * blockSize)
                return true
            }
            type in 8..12 -> type - 8
            type >= 32 -> type - 31
            else -> return false
        }
        if (order > blockSize) return false
        skipBits(order.toLong() * width)
        if (type >= 32) {
            val precision = bitValue(4) + 1
            if (precision == 16) return false
            skipBits(5L + order * precision)
        }
        val method = bitValue(2)
        if (method > 1) return false
        val width2 = 4 + method
        val partitions = 1 shl bitValue(4)
        if (blockSize % partitions != 0 || blockSize / partitions < order) return false
        for (i in 0 until partitions) {
            val count = blockSize / partitions - if (i == 0) order else 0
            val parameter = bitValue(width2)
            if (parameter == (1 shl width2) - 1) {
                skipBits(bitValue(5).toLong() * count)
            } else {
                for (k in 0 until count) {
                    if (zeros() < 0) return false
                    skipBits(parameter.toLong())
                }
            }
        }
        return true
    }

    // ---- OGG ----

    fun ogg(s: Long, h: RecCarveHit): Boolean {
        h.type("ogg", RecKind.AUDIO)
        if (r.u8(s + 5) != 2) return false
        var p = s
        var open = 0
        var ended = 0
        while (r.matches(p, "OggS")) {
            val flags = r.u8(p + 5)
            val starts = flags and 2 != 0
            // Alle Spuren sind zu Ende und an der Sektorgrenze beginnt etwas Neues: nächste Datei.
            if (starts && ended > 0 && open == 0 && p % RecCarver.SECTOR == 0L) break
            val segments = r.u8(p + 26)
            var length = 27L + segments
            for (i in 0 until segments) length += r.u8(p + 27 + i)
            if (r.u8(p + 4) != 0 || flags > 7 || pageCrc(p, length) != r.i32le(p + 22)) return h.broken(p)
            if (starts) {
                open++
                val body = p + 27 + segments
                if (r.matches(body, "\u0080theora")) h.type("ogv", RecKind.VIDEO)
                if (p == s && r.matches(body, "OpusHead")) h.type("opus", RecKind.AUDIO)
            }
            if (flags and 4 != 0) {
                open--
                ended++
            }
            h.confirmed = true
            p += length
        }
        return when {
            open <= 0 && ended > 0 -> h.good(p)
            else -> h.broken(p)
        }
    }

    private fun pageCrc(p: Long, length: Long): Int {
        var crc = 0
        for (i in 0 until length) {
            val b = if (i in 22..25) 0 else r.u8(p + i)
            crc = (crc shl 8) xor CRC_OGG[(crc ushr 24) xor b]
        }
        return crc
    }

    private companion object {
        const val MAX_GAP = 64L shl 10
        const val MAX_TAG = 16L shl 20

        /** Diese Kopfbits (Kennung, Version, Schicht, Abtastrate) bleiben in einer Datei gleich. */
        const val SAME_STREAM = 0xFFFE0C00.toInt()
        val SAMPLING = intArrayOf(44_100, 48_000, 32_000)
        val RATES_1 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        val RATES_2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)

        /** 0 = steht im Dateikopf, -1 = ungültig. */
        val FLAC_BITS = intArrayOf(0, 8, 12, -1, 16, 20, 24, 32)
        val CRC8 = IntArray(256) { v -> table(v, 0x07, 8) }
        val CRC16 = IntArray(256) { v -> table(v, 0x8005, 16) }
        val CRC_OGG = IntArray(256) { v -> table(v, 0x04C11DB7, 32) }

        private fun table(value: Int, polynomial: Int, width: Int): Int {
            val top = 1 shl (width - 1)
            var c = value shl (width - 8)
            repeat(8) { c = if (c and top != 0) (c shl 1) xor polynomial else c shl 1 }
            return if (width == 32) c else c and ((1 shl width) - 1)
        }
    }
}
