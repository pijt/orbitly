package app.orbitly

/** Behälterformate: RIFF (WEBP, WAV, AVI), Box-Kette (HEIC, MP4, MOV, M4A, 3GP) und EBML (MKV, WEBM). */
internal class RecCarveMedia(private val r: RecCarveReader) {

    fun riff(s: Long, h: RecCarveHit): Boolean {
        val stated = r.u32le(s + 4)
        val form = r.i32be(s + 8)
        val first = r.i32be(s + 12)
        when (form) {
            WEBP -> {
                h.type("webp", RecKind.IMAGE)
                val ok = when (first) {
                    VP8 -> r.u8(s + 23) == 0x9D && r.u8(s + 24) == 0x01 && r.u8(s + 25) == 0x2A
                    VP8L -> r.u8(s + 20) == 0x2F
                    VP8X -> r.u32le(s + 16) == 10L
                    else -> false
                }
                if (!ok) return false
                h.confirmed = true
            }
            WAVE -> h.type("wav", RecKind.AUDIO)
            AVI -> {
                h.type("avi", RecKind.VIDEO)
                if (first != LIST || !r.matches(s + 20, "hdrlavih")) return false
                h.confirmed = true
            }
            else -> return false
        }
        // Abgebrochene oder gestreamte Aufnahmen tragen keine Länge ein.
        val open = stated == 0L || stated >= 0xFFFFFF00L
        val end = if (open) Long.MAX_VALUE else s + 8 + stated
        var p = s + 12
        var data = false
        var count = 0
        while (p + 8 <= end) {
            if (open && data && p >= r.size) break
            val id = r.i32be(p)
            val size = r.u32le(p + 4)
            if (!RecCarveFormats.isPrintable(id) || !h.confirmed && ++count > 16) {
                if (open && data) return h.unknown(p)
                return if (open) h.broken(p) else h.broken(end)
            }
            if (id == FMT) {
                if (size < 14 || r.u16le(p + 10) !in 1..64 || r.u32le(p + 12) !in 1..10_000_000L) return h.broken(p)
                h.confirmed = true
            }
            if (id == DATA && h.confirmed || id == VP8 || id == VP8L || id == ANMF || id == LIST && r.matches(p + 8, "movi")) {
                data = true
                if (open && (size == 0L || size >= 0xFFFFFF00L)) return h.unknown(minOf(r.size, s + MAX_OPEN))
            }
            val next = p + 8 + size + (size and 1)
            if (next > end + 1) return h.broken(end)
            p = next
        }
        if (!data) return h.broken(minOf(end, r.size))
        if (open) return h.unknown(p)
        if (form != AVI) return h.good(end)
        // Große AVI-Dateien bestehen aus mehreren RIFF-Teilen.
        p = end + (end and 1 xor (s and 1))
        var last = end
        while (r.matches(p, "RIFF") && r.matches(p + 8, "AVIX")) {
            last = p + 8 + r.u32le(p + 4)
            p = last + (last and 1 xor (s and 1))
        }
        return h.good(last)
    }

    fun boxes(s: Long, h: RecCarveHit): Boolean {
        val branded = r.i32be(s + 4) == FTYP
        if (branded) {
            val size = r.u32be(s)
            if (size !in 16..4096 || size % 4 != 0L || !brand(s, size, h)) return false
        } else {
            h.type("mov", RecKind.VIDEO)
        }
        var p = s
        var index = false
        var picture = false
        var data = false
        while (true) {
            val complete = data && (index || picture)
            if (!r.has(p, 8)) return endOfBoxes(p, complete, index || picture || data, h)
            val type = r.i32be(p + 4)
            var size = r.u32be(p)
            var header = 8
            val fresh = type == FTYP && p > s || type == MOOV && index
            if (type !in KNOWN_BOXES || fresh) return endOfBoxes(p, complete, index || picture || data, h)
            if (size == 0L) {
                // „Bis zum Dateiende“: Wo das war, steht nirgends.
                if (type != MDAT) return endOfBoxes(p, complete, index || picture || data, h)
                return h.confirmed && h.unknown(minOf(r.size, s + MAX_OPEN))
            }
            if (size == 1L) {
                size = r.i64be(p + 8)
                header = 16
            }
            if (size < header) return endOfBoxes(p, complete, index || picture || data, h)
            if (size > r.size - p) {
                if (complete && type != MDAT && type != MOOF) return h.good(p)
                if (branded && p > s && (type == MDAT || type == MOOV || type == META)) h.confirmed = true
                return h.broken(r.size)
            }
            when (type) {
                MOOV -> {
                    if (!movieIndex(p + header, p + size)) return h.broken(p + size)
                    index = true
                    h.confirmed = true
                }
                META -> if (r.i32be(p + header + 8) == HDLR) picture = true
                MDAT, MOOF -> data = true
            }
            if (branded && p > s) h.confirmed = true
            p += size
        }
    }

    private fun endOfBoxes(p: Long, complete: Boolean, content: Boolean, h: RecCarveHit): Boolean = when {
        complete -> h.good(p)
        content -> h.broken(p)
        else -> false
    }

    /** Das Inhaltsverzeichnis muss lückenlos aus Unterboxen bestehen, sonst ist es überschrieben. */
    private fun movieIndex(from: Long, end: Long): Boolean {
        var p = from
        var header = false
        while (p + 8 <= end) {
            val size = r.u32be(p)
            if (size == 0L) break
            val type = r.i32be(p + 4)
            if (size < 8 || size > end - p) return false
            if (type == MVHD || type == CMOV) header = true
            p += size
        }
        return header && end - p < 16
    }

    private fun brand(s: Long, size: Long, h: RecCarveHit): Boolean {
        val major = r.i32be(s + 8)
        if (!RecCarveFormats.isPrintable(major)) return false
        val name = String(CharArray(4) { (major ushr (24 - 8 * it) and 0xFF).toChar() })
        when {
            name == "avif" || name == "avis" -> h.type("avif", RecKind.IMAGE)
            name == "mif1" || name == "msf1" -> {
                var avif = false
                for (q in s + 16 until s + size step 4) if (r.i32be(q) == AVIF) avif = true
                h.type(if (avif) "avif" else "heic", RecKind.IMAGE)
            }
            name in HEIF -> h.type("heic", RecKind.IMAGE)
            name.startsWith("M4A") || name.startsWith("M4B") || name.startsWith("M4P") -> h.type("m4a", RecKind.AUDIO)
            name == "qt  " -> h.type("mov", RecKind.VIDEO)
            name.startsWith("3g2") -> h.type("3g2", RecKind.VIDEO)
            name.startsWith("3g") -> h.type("3gp", RecKind.VIDEO)
            else -> h.type("mp4", RecKind.VIDEO)
        }
        return true
    }

    fun matroska(s: Long, h: RecCarveHit): Boolean {
        val headerSize = vint(s + 4)
        if (headerSize !in 1..4096) return false
        var p = s + 4 + r.lastLength
        val headerEnd = p + headerSize
        var known = false
        while (p < headerEnd) {
            val id = elementId(p)
            if (id < 0) return false
            p += r.lastLength
            val size = vint(p)
            p += r.lastLength
            if (size < 0 || size > headerEnd - p) return false
            if (id == DOC_TYPE) {
                known = true
                if (r.matches(p, "webm")) h.type("webm", RecKind.VIDEO)
                else if (r.matches(p, "matroska")) h.type("mkv", RecKind.VIDEO)
                else return false
            }
            p += size
        }
        if (!known || p != headerEnd) return false
        while (elementId(p) == VOID) {
            p += r.lastLength
            val size = vint(p)
            if (size !in 0..65536) return false
            p += r.lastLength + size
        }
        if (elementId(p) != SEGMENT) return false
        p += r.lastLength
        val stated = vint(p)
        p += r.lastLength
        if (stated == BAD_VINT) return false
        h.confirmed = true
        val open = stated == OPEN_VINT
        if (!open && stated > Long.MAX_VALUE - p) return false
        val end = if (open) Long.MAX_VALUE else p + stated
        var tracks = false
        var clusters = false
        while (p < end) {
            val at = p
            // Läuft hinter dem Ende der Quelle weiter: abgeschnitten, außer die Länge war offen.
            if (open && p == r.size && clusters) break
            val id = elementId(p)
            if (id !in SEGMENT_PARTS && !(open && clusters && id in CLUSTER_PARTS)) {
                if (open) return if (tracks && clusters) h.unknown(at) else h.partial(at)
                return h.partial(end)
            }
            p += r.lastLength
            val size = vint(p)
            p += r.lastLength
            if (id == TRACKS) tracks = true
            if (id == CLUSTER) clusters = true
            if (size == OPEN_VINT && id == CLUSTER) {
                // Offene Cluster: Ihre Teile werden einfach in derselben Schleife gelesen.
                if (!open) {
                    p = clusterParts(p, end)
                }
                continue
            }
            if (size < 0 || size > end - p) return h.partial(if (open) at else end)
            p += size
        }
        return if (tracks && clusters) (if (open) h.unknown(p) else h.good(end)) else h.partial(minOf(p, r.size))
    }

    private fun clusterParts(from: Long, end: Long): Long {
        var p = from
        while (p < end) {
            if (elementId(p) !in CLUSTER_PARTS) return p
            val body = p + r.lastLength
            val size = vint(body)
            if (size < 0 || size > end - body) return p
            p = body + r.lastLength + size
        }
        return p
    }

    /** Kennung samt Längenbits; -1, wenn ungültig. */
    private fun elementId(p: Long): Long {
        val first = r.u8(p)
        val length = Integer.numberOfLeadingZeros(first) - 23
        r.lastLength = length
        if (length > 4) return -1
        var v = first.toLong()
        for (i in 1 until length) v = (v shl 8) or r.u8(p + i).toLong()
        return v
    }

    private fun vint(p: Long): Long {
        val first = r.u8(p)
        val length = Integer.numberOfLeadingZeros(first) - 23
        r.lastLength = length
        if (length > 8) return BAD_VINT
        var v = (first and (0xFF ushr length)).toLong()
        for (i in 1 until length) v = (v shl 8) or r.u8(p + i).toLong()
        return if (v == (1L shl (7 * length)) - 1) OPEN_VINT else v
    }

    private companion object {
        /** Obergrenze, wenn eine Datei ihre Länge nicht nennt. */
        const val MAX_OPEN = 128L shl 20
        const val OPEN_VINT = -1L
        const val BAD_VINT = -2L

        val WEBP = RecCarveFormats.code("WEBP")
        val WAVE = RecCarveFormats.code("WAVE")
        val AVI = RecCarveFormats.code("AVI ")
        val VP8 = RecCarveFormats.code("VP8 ")
        val VP8L = RecCarveFormats.code("VP8L")
        val VP8X = RecCarveFormats.code("VP8X")
        val ANMF = RecCarveFormats.code("ANMF")
        val LIST = RecCarveFormats.code("LIST")
        val FMT = RecCarveFormats.code("fmt ")
        val DATA = RecCarveFormats.code("data")

        val FTYP = RecCarveFormats.code("ftyp")
        val MOOV = RecCarveFormats.code("moov")
        val MOOF = RecCarveFormats.code("moof")
        val MDAT = RecCarveFormats.code("mdat")
        val META = RecCarveFormats.code("meta")
        val HDLR = RecCarveFormats.code("hdlr")
        val MVHD = RecCarveFormats.code("mvhd")
        val CMOV = RecCarveFormats.code("cmov")
        val AVIF = RecCarveFormats.code("avif")
        val KNOWN_BOXES = listOf(
            "ftyp", "moov", "moof", "mdat", "meta", "free", "skip", "wide", "uuid", "udta", "mfra", "sidx", "ssix",
            "styp", "pnot", "PICT", "pdin", "emsg", "prft", "idat", "mpvd", "sefd",
        ).map { RecCarveFormats.code(it) }.toIntArray()
        val HEIF = setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "hevm", "hevs")

        const val DOC_TYPE = 0x4282L
        const val VOID = 0xECL
        const val SEGMENT = 0x18538067L
        const val TRACKS = 0x1654AE6BL
        const val CLUSTER = 0x1F43B675L
        val SEGMENT_PARTS = longArrayOf(
            0x114D9B74, 0x1549A966, TRACKS, CLUSTER, 0x1C53BB6B, 0x1941A469, 0x1043A770, 0x1254C367, VOID, 0xBF,
        )
        val CLUSTER_PARTS = longArrayOf(0xE7, 0xA3, 0xA0, 0xAB, 0xA7, 0x5854, 0xAF, VOID, 0xBF)
    }
}
