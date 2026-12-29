package app.orbitly

/** Ein vollständiges JPEG in einer Sammeldatei. [mediaId] = Kennung des Originals, falls der Block sie eindeutig hergibt. */
class RecLeftJpeg(val offset: Long, val bytes: ByteArray, val mediaId: Long?)

/**
 * Löst JPEGs aus den alten Sammeldateien `.thumbdata…` heraus. Reine Logik.
 *
 * Aufbau nach Android (MiniThumbFile, Fassung 3): Blöcke zu 10000 Byte, die Blocknummer ist die Kennung des Bildes. Kopf je Block:
 * 1 Byte Zustand, 8 Byte Prüfwert, 4 Byte Länge (Big Endian), dann das JPEG. Andere Hersteller weichen ab, deshalb wird am Inhalt
 * gesucht und die Kennung nur übernommen, wenn der Kopf genau passt.
 */
object RecLeftThumbData {
    const val BLOCK = 10_000
    const val HEADER = 13

    /** Größere Bilder sind keine Vorschauen. */
    const val MAX_JPEG = 256 * 1024
    private const val STEP = 1024 * 1024

    /**
     * Ende (ausschließlich) des JPEG, das bei [start] beginnt, oder -1. Geprüft werden Anfang, jeder Abschnitt mit seiner Länge,
     * Bildmaße, Bilddaten und das Endezeichen; alles innerhalb von [limit].
     */
    fun jpegEnd(b: ByteArray, start: Int, limit: Int): Int {
        fun u(i: Int) = b[i].toInt() and 0xFF
        if (start < 0 || limit > b.size || limit - start < 4 || u(start) != 0xFF || u(start + 1) != 0xD8) return -1
        var i = start + 2
        var frame = false
        var scan = false
        while (i + 1 < limit) {
            if (u(i) != 0xFF) return -1
            val marker = u(i + 1)
            when {
                marker == 0xFF -> { i++; continue } // Füllbyte
                marker == 0xD9 -> return if (frame && scan) i + 2 else -1
                marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8 -> return -1
            }
            if (i + 3 >= limit) return -1
            val length = (u(i + 2) shl 8) or u(i + 3)
            if (length < 2 || length > limit - (i + 2)) return -1
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                if (length < 8) return -1
                val height = (u(i + 5) shl 8) or u(i + 6)
                val width = (u(i + 7) shl 8) or u(i + 8)
                if (width == 0 || height == 0) return -1
                frame = true
            }
            i += 2 + length
            if (marker == 0xDA) {
                if (!frame) return -1
                scan = true
                // Bilddaten: bis zum nächsten echten Zeichen (FF 00 und Neustart-Zeichen gehören dazu)
                while (i + 1 < limit && !(u(i) == 0xFF && u(i + 1) != 0x00 && u(i + 1) !in 0xD0..0xD7)) i++
            }
        }
        return -1
    }

    /**
     * Durchsucht [size] Bytes und gibt jedes vollständige JPEG an [found]; `false` von [found] beendet die Suche.
     * [read] liest ab einer Stelle in den Puffer (Puffer, Beginn, Länge) und gibt die Anzahl zurück, kleiner oder gleich 0 am Ende.
     * Gibt `true` zurück, wenn bis zum Ende gesucht wurde. Fester Speicherbedarf.
     */
    fun extract(
        size: Long,
        withIds: Boolean,
        read: (Long, ByteArray, Int, Int) -> Int,
        isCancelled: () -> Boolean,
        found: (RecLeftJpeg) -> Boolean,
    ): Boolean {
        val buf = ByteArray(HEADER + STEP + MAX_JPEG)
        var pos = 0L
        while (pos < size) {
            if (isCancelled()) return false
            val lead = minOf(pos, HEADER.toLong()).toInt() // Blockkopf vor der Stelle mitlesen
            val base = pos - lead
            val want = minOf(buf.size.toLong(), size - base).toInt()
            var have = 0
            while (have < want) {
                val n = read(base + have, buf, have, want - have)
                if (n <= 0) break
                have += n
            }
            if (have <= lead) return false
            // Nur bis hierhin beginnen, damit jedes Bild ganz im Puffer liegt; der Rest folgt im nächsten Fenster.
            val lastWindow = have < want || base + have >= size
            val stop = if (lastWindow) have else lead + STEP
            var i = lead
            var checks = 0
            while (i < stop) {
                if (buf[i] != 0xFF.toByte() || i + 2 >= have || buf[i + 1] != 0xD8.toByte() || buf[i + 2] != 0xFF.toByte()) { i++; continue }
                if (++checks and 0xFF == 0 && isCancelled()) return false
                val end = jpegEnd(buf, i, minOf(have, i + MAX_JPEG))
                if (end < 0) { i += 2; continue }
                val at = base + i
                val id = if (withIds) blockId(buf, i, end - i, at) else null
                if (!found(RecLeftJpeg(at, buf.copyOfRange(i, end), id))) return false
                i = end
            }
            if (lastWindow) return base + have >= size
            pos = base + i
        }
        return true
    }

    private fun blockId(b: ByteArray, at: Int, length: Int, offset: Long): Long? {
        if (at < HEADER || offset < HEADER || (offset - HEADER) % BLOCK != 0L || b[at - HEADER].toInt() != 1) return null
        val stored = (1..4).fold(0) { acc, k -> (acc shl 8) or (b[at - 5 + k].toInt() and 0xFF) }
        return ((offset - HEADER) / BLOCK).takeIf { stored == length && it > 0 }
    }

    /** Nur diese Fassung hat den belegten Aufbau mit Kennungen. */
    fun hasIds(fileName: String): Boolean = fileName.startsWith(".thumbdata3-", ignoreCase = true)
}
