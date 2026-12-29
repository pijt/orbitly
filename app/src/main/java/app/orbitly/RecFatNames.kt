package app.orbitly

import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Namen, Datum und Dateiarten aus FAT- und exFAT-Einträgen. */
internal object RecFatNames {
    /** Zeichen 0x80 bis 0xFF der in Westeuropa üblichen Kurznamen-Tabelle (Codepage 850). */
    private const val CP850 =
        "ÇüéâäàåçêëèïîìÄÅÉæÆôöòûùÿÖÜø£Ø×ƒáíóúñÑªº¿®¬½¼¡«»░▒▓│┤ÁÂÀ©╣║╗╝¢¥┐└┴┬├─┼ãÃ╚╔╩╦╠═╬¤" +
            "ðÐÊËÈıÍÎÏ┘┌█▄¦Ì▀ÓßÔÒõÕµþÞÚÛÙýÝ¯´\u00AD±‗¾¶§÷¸°¨·¹³²■\u00A0"

    private const val FORBIDDEN = "\"*/:<>?\\|"

    fun oem(value: Int): Char = if (value < 0x80) value.toChar() else CP850[value - 0x80]

    fun shortCharOk(value: Int): Boolean =
        value == 0x05 || (value >= 0x20 && value != 0x7F && value.toChar() !in FORBIDDEN && value.toChar() !in 'a'..'z')

    /** Prüfsumme über die elf Bytes des Kurznamens; [first] ersetzt das beim Löschen überschriebene erste Byte. */
    fun shortChecksum(entry: ByteArray, first: Int = entry.recU8(0)): Int {
        var sum = first
        for (i in 1 until 11) sum = (((sum and 1) shl 7) + (sum ushr 1) + entry.recU8(i)) and 0xFF
        return sum
    }

    /** Zu jeder Prüfsumme gibt es genau ein passendes erstes Byte. */
    fun firstByteFor(entry: ByteArray, checksum: Int): Int = (0..255).first { shortChecksum(entry, it) == checksum }

    /** Passt das errechnete erste Zeichen des Kurznamens zum langen Namen? */
    fun firstFits(first: Int, longName: String): Boolean {
        if (first == 0x20 || !shortCharOk(first)) return false
        val c = longName.firstOrNull { it != '.' && it != ' ' } ?: return false
        return if (c.code < 0x80 && c.isLetterOrDigit()) c.uppercaseChar().code == first else true
    }

    /** Lesbarer Kurzname. [first] = null: unbekannt, erscheint als „_“. */
    fun shortName(entry: ByteArray, first: Int?): String {
        val flags = entry.recU8(12)
        fun part(from: Int, to: Int, lower: Boolean): String {
            val text = StringBuilder()
            for (i in from until to) {
                val value = if (i == 0) first ?: '_'.code else entry.recU8(i)
                text.append(oem(if (i == 0 && value == 0x05) 0xE5 else value))
            }
            return text.toString().trimEnd(' ').let { if (lower) it.lowercase() else it }
        }
        val base = part(0, 8, flags and 0x08 != 0)
        val extension = part(8, 11, flags and 0x10 != 0)
        return if (extension.isEmpty()) base else "$base.$extension"
    }

    fun longCharsOk(name: String): Boolean = name.isNotEmpty() && name.none { it < ' ' || it in FORBIDDEN }

    /** Macht aus fremden Bytes einen harmlosen Namen: keine Pfade, Steuerzeichen oder Schreibrichtungs-Tricks. */
    fun clean(name: String): String {
        val text = StringBuilder(name.length)
        var i = 0
        while (i < name.length) {
            val c = name[i]
            when {
                c.isHighSurrogate() && i + 1 < name.length && name[i + 1].isLowSurrogate() -> {
                    text.append(c).append(name[i + 1])
                    i++
                }
                c.isSurrogate() || c.isISOControl() || c == '/' || c == '\\' ||
                    c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069' -> text.append('_')
                else -> text.append(c)
            }
            i++
        }
        val result = text.toString().trim()
        return if (result.isEmpty() || result.all { it == '.' }) "_" else result
    }

    fun extension(name: String): String {
        val value = name.substringAfterLast('.', "").lowercase()
        return if (value.length in 1..10 && value.all { it.isLetterOrDigit() }) value else ""
    }

    /**
     * Ortszeit aus Datum (oberes Wort) und Uhrzeit (unteres Wort). [utcOffset] ist das exFAT-Feld für die Zeitzone;
     * fehlt es, gilt die Zeitzone des Geräts.
     */
    fun time(stamp: Long, hundredths: Int = 0, utcOffset: Int = 0): Long? {
        val date = (stamp ushr 16).toInt() and 0xFFFF
        val time = stamp.toInt() and 0xFFFF
        if (date == 0) return null
        return try {
            val local = LocalDateTime.of(
                1980 + (date ushr 9), (date ushr 5) and 15, date and 31,
                time ushr 11, (time ushr 5) and 63, (time and 31) * 2,
            )
            val zone: ZoneId = if (utcOffset and 0x80 != 0) {
                val quarters = (utcOffset and 0x7F).let { if (it >= 64) it - 128 else it }
                ZoneOffset.ofTotalSeconds(quarters * 15 * 60)
            } else {
                ZoneId.systemDefault()
            }
            local.atZone(zone).toInstant().toEpochMilli() + if (hundredths in 0..199) hundredths * 10L else 0L
        } catch (_: DateTimeException) {
            null
        }
    }

    private val kinds: Map<String, RecKind> = buildMap {
        fun add(kind: RecKind, list: String) = list.split(' ').forEach { put(it, kind) }
        add(RecKind.IMAGE, "jpg jpeg jpe jfif png gif bmp webp heic heif avif tif tiff dng nef cr2 cr3 arw orf rw2 raf svg psd ico")
        add(RecKind.VIDEO, "mp4 m4v mov 3gp 3g2 mkv webm avi mpg mpeg mts m2ts ts wmv flv vob")
        add(RecKind.AUDIO, "mp3 m4a m4b aac wav flac ogg oga opus amr wma mid midi aif aiff")
        add(
            RecKind.DOCUMENT,
            "pdf doc docx xls xlsx ppt pptx odt ods odp rtf txt csv md log html htm xml json epub vcf ics tex",
        )
        add(RecKind.ARCHIVE, "zip rar 7z tar gz tgz bz2 xz apk jar iso")
    }

    fun kind(extension: String): RecKind = kinds[extension] ?: RecKind.OTHER
}

/** Vergleicht den Dateianfang mit dem, was die Endung erwarten lässt. */
internal object RecFatSignature {
    enum class Result { MATCH, MISMATCH, UNKNOWN }

    const val HEAD = 1024

    private val text = "txt csv md log html htm xml json vcf ics ini srt tex svg".split(' ').toSet()
    private val iso = "mp4 m4v m4a m4b 3gp 3g2 heic heif avif cr3".split(' ').toSet()
    private val tiff = "tif tiff dng nef cr2 arw".split(' ').toSet()
    private val zip = "zip docx xlsx pptx odt ods odp epub apk jar".split(' ').toSet()
    private val office = "doc xls ppt".split(' ').toSet()
    private val matroska = setOf("mkv", "webm")
    private val jpeg = setOf("jpg", "jpeg", "jpe", "jfif")
    private val ogg = setOf("ogg", "oga", "opus")
    private val single = setOf(
        "png", "gif", "bmp", "webp", "mov", "avi", "wav", "mp3", "aac", "flac", "amr",
        "pdf", "rtf", "rar", "7z", "gz", "tgz", "bz2", "xz", "psd",
    )
    private val strong = iso + tiff + zip + office + matroska + jpeg + ogg + single

    /** Nur bei diesen Endungen taugt der Dateianfang als Beweis für die richtige Stelle. */
    fun isStrong(extension: String): Boolean = extension in strong

    fun check(extension: String, head: ByteArray, sizeBytes: Long): Result {
        val n = minOf(head.size.toLong(), sizeBytes).toInt()
        if (extension in text) return result(looksLikeText(head, n))
        if (extension !in strong || n < 12) return Result.UNKNOWN
        fun at(offset: Int, value: String): Boolean =
            offset + value.length <= n && value.indices.all { head.recU8(offset + it) == value[it].code }
        val riff = at(0, "RIFF") || at(0, "RF64")
        val sync = head.recU8(0) == 0xFF && head.recU8(1) and 0xE0 == 0xE0
        return result(
            when (extension) {
                in jpeg -> at(0, "\u00FF\u00D8\u00FF")
                in iso -> at(4, "ftyp")
                in tiff -> at(0, "II*\u0000") || at(0, "MM\u0000*")
                in zip -> at(0, "PK\u0003\u0004") || at(0, "PK\u0005\u0006")
                in office -> at(0, "\u00D0\u00CF\u0011\u00E0") || at(0, "{\\rtf")
                in matroska -> at(0, "\u001A\u0045\u00DF\u00A3")
                in ogg -> at(0, "OggS")
                "png" -> at(0, "\u0089PNG\r\n\u001A\n")
                "gif" -> at(0, "GIF8")
                "bmp" -> at(0, "BM")
                "psd" -> at(0, "8BPS")
                "webp" -> riff && at(8, "WEBP")
                "avi" -> riff && at(8, "AVI ")
                "wav" -> riff && at(8, "WAVE")
                "mov" -> listOf("ftyp", "moov", "mdat", "wide", "free", "skip", "pnot").any { at(4, it) }
                "mp3" -> at(0, "ID3") || sync
                "aac" -> at(0, "ID3") || at(0, "ADIF") || sync
                "flac" -> at(0, "fLaC") || at(0, "ID3")
                "amr" -> at(0, "#!AMR")
                "pdf" -> (0..n - 5).any { at(it, "%PDF-") }
                "rtf" -> at(0, "{\\rtf")
                "rar" -> at(0, "Rar!")
                "7z" -> at(0, "7z\u00BC\u00AF")
                "gz", "tgz" -> at(0, "\u001F\u008B")
                "bz2" -> at(0, "BZh")
                "xz" -> at(0, "\u00FD7zXZ")
                else -> return Result.UNKNOWN
            },
        )
    }

    private fun result(ok: Boolean) = if (ok) Result.MATCH else Result.MISMATCH

    private fun looksLikeText(head: ByteArray, n: Int): Boolean {
        if (n >= 2) {
            val mark = head.recU16(0)
            if (mark == 0xFEFF || mark == 0xFFFE) return true
        }
        return (0 until n).none { head[it] in 0..8 || head[it] in 14..26 }
    }
}
