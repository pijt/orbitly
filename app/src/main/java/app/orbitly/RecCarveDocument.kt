package app.orbitly

/** PDF und SQLite. Büro-Dokumente sind ZIP-Archive, siehe [RecCarveArchive]. */
internal class RecCarveDocument(private val r: RecCarveReader) {

    fun pdf(s: Long, h: RecCarveHit): Boolean {
        h.type("pdf", RecKind.DOCUMENT)
        if (r.u8(s + 5) !in '1'.code..'2'.code || r.u8(s + 6) != '.'.code || !isDigit(r.u8(s + 7))) return false
        if (!hasObject(s + 8)) return false
        h.confirmed = true
        val limit = minOf(r.size, s + MAX_PDF)
        var mark = s + 8
        var p = s + 8
        while (true) {
            // Bis zur nächsten Wegmarke; ohne Wegmarke über eine lange Strecke ist die Datei zu Ende.
            val q = r.indexOf('%'.code, 'e'.code, p, minOf(limit, mark + MAX_GAP))
            if (q < 0) return h.partial(if (limit == r.size && limit - mark < MAX_GAP) limit else mark)
            p = q + 1
            if (r.u8(q) == 'e'.code) {
                if (r.matches(q, "endobj")) mark = q + 6 else if (r.matches(q, "endstream")) mark = q + 9
                continue
            }
            if (q % RecCarver.SECTOR == 0L && r.matches(q, "%PDF-")) return h.partial(q)
            if (!r.matches(q, "%%EOF")) continue
            var end = q + 5
            if (r.peek(end) == '\r'.code) end++
            if (r.peek(end) == '\n'.code) end++
            mark = end
            p = end
            // Weitere Fassungen und der zweite Teil „fürs Web optimierter“ Dateien schließen direkt an.
            if (goesOn(end)) continue
            return if (pointsToIndex(s, q)) h.good(end) else h.partial(end)
        }
    }

    private fun hasObject(from: Long): Boolean {
        var p = from
        val limit = from + 4096
        while (true) {
            p = r.indexOf('o'.code, p, limit)
            if (p < 0) return false
            if (r.matches(p, "obj") && r.u8(p - 1) == ' '.code && isDigit(r.u8(p - 2))) return true
            p++
        }
    }

    private fun goesOn(from: Long): Boolean {
        var p = from
        while (p < from + 64 && isSpace(r.peek(p))) p++
        return r.matches(p, "xref") || isObjectStart(p)
    }

    private fun isObjectStart(from: Long): Boolean {
        var p = from
        for (part in 0..1) {
            val start = p
            while (isDigit(r.peek(p)) && p - start < 11) p++
            if (p == start) return false
            val gap = p
            while (isSpace(r.peek(p)) && p - gap < 4) p++
            if (p == gap) return false
        }
        return r.matches(p, "obj")
    }

    /** Vor %%EOF steht, wo das Verzeichnis liegt. Stimmt die Stelle, fehlt dazwischen nichts. */
    private fun pointsToIndex(s: Long, eof: Long): Boolean {
        for (q in eof - 11 downTo maxOf(s, eof - 64)) {
            if (!r.matches(q, "startxref")) continue
            var p = q + 9
            while (p < eof && isSpace(r.u8(p))) p++
            var target = 0L
            val digits = p
            while (p < eof && isDigit(r.u8(p)) && p - digits < 12) target = target * 10 + (r.u8(p++) - '0'.code)
            if (p == digits || target == 0L || target >= eof - s) return false
            var t = s + target
            while (t < s + target + 4 && isSpace(r.peek(t))) t++
            return r.matches(t, "xref") || isObjectStart(t)
        }
        return false
    }

    private fun isDigit(b: Int) = b in 0x30..0x39
    private fun isSpace(b: Int) = b == 0x20 || b == 0x0A || b == 0x0D || b == 0x09

    fun sqlite(s: Long, h: RecCarveHit): Boolean {
        h.type("sqlite", RecKind.OTHER)
        val stated = r.u16be(s + 16)
        val page = if (stated == 1) 65536 else stated
        if (page < 512 || Integer.bitCount(page) != 1) return false
        if (r.u8(s + 18) !in 1..2 || r.u8(s + 19) !in 1..2) return false
        if (r.u8(s + 21) != 64 || r.u8(s + 22) != 32 || r.u8(s + 23) != 32) return false
        // Seite 1 ist immer der Anfang des Tabellenverzeichnisses.
        val root = r.u8(s + 100)
        if (root != 5 && root != 13) return false
        h.confirmed = true
        val pages = r.u32be(s + 28)
        val trusted = pages > 0 && r.i32be(s + 24) == r.i32be(s + 92)
        return if (trusted) h.good(s + pages * page) else h.unknown(minOf(r.size, s + MAX_DATABASE))
    }

    private companion object {
        const val MAX_PDF = 2L shl 30
        const val MAX_GAP = 64L shl 20
        const val MAX_DATABASE = 16L shl 20
    }
}
