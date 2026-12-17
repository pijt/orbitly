package app.orbitly

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** Ein Untertitel-Eintrag. Zeiten in Millisekunden. */
data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

/** Gefundene Untertiteldatei neben einem Video. */
data class SubtitleCandidate(val name: String, val language: String?)

/** Reine Logik (ohne Android): Parser, Versatz, SRT-Ausgabe, Dateisuche. */
object SubtitleSupport {

    val EXTENSIONS = listOf("srt", "vtt", "ass", "ssa", "sub", "smi")

    /** Format anhand der Endung parsen; unbekannt → leere Liste. */
    fun parse(content: String, extension: String): List<SubtitleCue> {
        val text = content.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n')
        return when (extension.lowercase().removePrefix(".")) {
            "srt" -> parseSrt(text)
            "vtt" -> parseVtt(text)
            "ass", "ssa" -> parseAss(text)
            "smi" -> parseSami(text)
            "sub" -> parseMicroDvd(text)
            else -> emptyList()
        }
    }

    fun parseSrt(text: String): List<SubtitleCue> = parseTimedBlocks(text.replace("\r\n", "\n"))

    fun parseVtt(text: String): List<SubtitleCue> = parseTimedBlocks(text.replace("\r\n", "\n"))

    /** SRT und VTT: Blöcke mit Zeile "start --> ende" und folgendem Text. */
    private fun parseTimedBlocks(text: String): List<SubtitleCue> {
        val out = ArrayList<SubtitleCue>()
        for (block in text.split(Regex("\n\\s*\n"))) {
            val lines = block.lines()
            val idx = lines.indexOfFirst { it.contains("-->") }
            if (idx < 0) continue
            val parts = lines[idx].split("-->")
            if (parts.size < 2) continue
            val start = parseTime(parts[0].trim()) ?: continue
            val end = parseTime(parts[1].trim().substringBefore(' ')) ?: continue
            val body = lines.drop(idx + 1).joinToString("\n") { stripTags(it) }.trim()
            if (body.isNotEmpty()) out.add(SubtitleCue(start, end, body))
        }
        return out
    }

    /** ASS/SSA: Zeilen "Dialogue:" gemäß "Format:"-Zeile des Events-Abschnitts. */
    fun parseAss(text: String): List<SubtitleCue> {
        var iStart = 1
        var iEnd = 2
        var iText = 9
        var fields = 10
        val out = ArrayList<SubtitleCue>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.startsWith("Format:", true)) {
                val cols = line.substringAfter(':').split(',').map { it.trim().lowercase() }
                if ("start" in cols && "end" in cols && "text" in cols) {
                    iStart = cols.indexOf("start"); iEnd = cols.indexOf("end")
                    iText = cols.indexOf("text"); fields = cols.size
                }
            } else if (line.startsWith("Dialogue:", true)) {
                val p = line.substringAfter(':').trimStart().split(',', limit = fields)
                if (p.size <= maxOf(iStart, iEnd, iText)) continue
                val s = parseTime(p[iStart].trim()) ?: continue
                val e = parseTime(p[iEnd].trim()) ?: continue
                val body = assToMarkup(p[iText])
                if (body.isNotEmpty()) out.add(SubtitleCue(s, e, body))
            }
        }
        return out.sortedBy { it.startMs }
    }

    private val ASS_TAG = Regex("\\\\(1c|c|i|b|p)(&H[0-9A-Fa-f]*&?|-?\\d*)(?![A-Za-z])|\\\\r[^\\\\}]*")

    /**
     * ASS-Text nach SRT-Markup: {\i1} → <i>, {\b1} → <b>, {\c&HBBGGRR&} → <font color="#RRGGBB">.
     * Zeichnungen (\p1 … \p0) entfallen, übrige Overrides ebenfalls.
     */
    fun assToMarkup(raw: String): String {
        var italic = false; var bold = false; var color: String? = null; var drawing = false
        val sb = StringBuilder()
        fun emit(t: String) {
            if (t.isEmpty() || drawing) return
            val txt = t.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
            val open = StringBuilder(); val close = StringBuilder()
            if (italic) { open.append("<i>"); close.insert(0, "</i>") }
            if (bold) { open.append("<b>"); close.insert(0, "</b>") }
            color?.let { open.append("<font color=\"$it\">"); close.insert(0, "</font>") }
            sb.append(open).append(txt).append(close)
        }
        var pos = 0
        for (blk in Regex("\\{[^}]*\\}").findAll(raw)) {
            emit(raw.substring(pos, blk.range.first)); pos = blk.range.last + 1
            for (m in ASS_TAG.findAll(blk.value)) {
                val name = m.groupValues[1]; val v = m.groupValues[2]
                if (name.isEmpty()) { italic = false; bold = false; color = null; drawing = false; continue }
                when (name) {
                    "i" -> italic = v.toIntOrNull()?.let { it != 0 } ?: false
                    "b" -> bold = v.toIntOrNull()?.let { it != 0 } ?: false
                    "p" -> drawing = (v.toIntOrNull() ?: 0) > 0
                    else -> color = assColor(v)
                }
            }
        }
        emit(raw.substring(pos))
        return sb.toString().trim()
    }

    /** "&H0000FF&" (BGR) → "#FF0000"; leer/ungültig → null. */
    fun assColor(v: String): String? {
        val hex = v.removePrefix("&H").removeSuffix("&")
        if (hex.isEmpty() || !hex.all { it in "0123456789abcdefABCDEF" }) return null
        val d = hex.padStart(6, '0').takeLast(6).uppercase(Locale.ROOT)
        return "#" + d.substring(4, 6) + d.substring(2, 4) + d.substring(0, 2)
    }

    private fun samiText(raw: String): String =
        raw.replace(Regex("(?i)<br\\s*/?>"), "\n").replace(Regex("<[^>]*>"), "")
            .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            .lines().joinToString("\n") { it.trim() }.trim()

    /** SAMI (.smi): <SYNC Start=ms> mit <P>-Text; leerer Text beendet den Eintrag. */
    fun parseSami(text: String): List<SubtitleCue> {
        val re = Regex("(?i)<SYNC\\s+Start\\s*=\\s*\"?(\\d+)\"?[^>]*>")
        val ms = re.findAll(text).toList()
        val out = ArrayList<SubtitleCue>()
        for ((i, m) in ms.withIndex()) {
            val endIdx = if (i + 1 < ms.size) ms[i + 1].range.first else text.length
            val body = samiText(text.substring(m.range.last + 1, endIdx).substringBefore("</BODY>"))
            if (body.isEmpty()) continue
            val start = m.groupValues[1].toLong()
            val end = if (i + 1 < ms.size) ms[i + 1].groupValues[1].toLong() else start + 3000
            out.add(SubtitleCue(start, end, body))
        }
        return out
    }

    /** MicroDVD (.sub): {start}{ende}Text mit "|" als Zeilenumbruch; Bildrate aus erster Zeile {1}{1}fps, sonst 25. */
    fun parseMicroDvd(text: String): List<SubtitleCue> {
        val re = Regex("^\\{(\\d+)\\}\\{(\\d+)\\}(.*)$")
        var fps = 25.0
        val out = ArrayList<SubtitleCue>()
        var first = true
        for (line in text.lines()) {
            val m = re.find(line.trim()) ?: continue
            val a = m.groupValues[1].toLong(); val b = m.groupValues[2].toLong()
            val t = m.groupValues[3]
            if (first) {
                first = false
                val f = t.trim().replace(',', '.').toDoubleOrNull()
                if (a <= 1 && b <= 1 && f != null && f in 1.0..120.0) { fps = f; continue }
            }
            val body = t.replace(Regex("\\{[^}]*\\}"), "").replace("|", "\n").trim()
            if (body.isEmpty()) continue
            out.add(SubtitleCue(Math.round(a * 1000 / fps), Math.round(b * 1000 / fps), body))
        }
        return out.sortedBy { it.startMs }
    }

    /** "h:mm:ss,mmm", "hh:mm:ss.mmm", "mm:ss.mmm" oder ASS "h:mm:ss.cc" → ms. */
    fun parseTime(s: String): Long? {
        val m = Regex("^(?:(\\d+):)?(\\d{1,2}):(\\d{1,2})(?:[.,](\\d{1,3}))?$").find(s.trim()) ?: return null
        val h = m.groupValues[1].ifEmpty { "0" }.toLong()
        val min = m.groupValues[2].toLong()
        val sec = m.groupValues[3].toLong()
        val frac = m.groupValues[4]
        val ms = if (frac.isEmpty()) 0L else (frac.padEnd(3, '0')).toLong() // "50" (ASS cs) → 500 ms
        return ((h * 60 + min) * 60 + sec) * 1000 + ms
    }

    private fun stripTags(line: String): String =
        line.replace(Regex("<[^>]*>"), "").replace(Regex("\\{\\\\[^}]*\\}"), "")

    /** Alle Zeiten um offsetMs verschieben (negativ = früher). Zeiten nie unter 0; leere Einträge entfallen. */
    fun shift(cues: List<SubtitleCue>, offsetMs: Long): List<SubtitleCue> =
        cues.mapNotNull {
            val e = it.endMs + offsetMs
            if (e <= 0) null else SubtitleCue(maxOf(0L, it.startMs + offsetMs), e, it.text)
        }

    fun formatSrtTime(ms: Long): String {
        val t = maxOf(0L, ms)
        return "%02d:%02d:%02d,%03d".format(Locale.ROOT, t / 3_600_000, t / 60_000 % 60, t / 1000 % 60, t % 1000)
    }

    fun toSrt(cues: List<SubtitleCue>): String =
        cues.mapIndexed { i, c ->
            "${i + 1}\n${formatSrtTime(c.startMs)} --> ${formatSrtTime(c.endMs)}\n${c.text}\n"
        }.joinToString("\n")

    /**
     * Passende Untertitel zum Video: gleicher Dateiname (ohne Endung), optional mit Sprachzusatz
     * ("film.de.srt"). Exakter Name zuerst, dann nach Name sortiert.
     */
    fun matchFor(videoFileName: String, folderFileNames: List<String>): List<SubtitleCandidate> {
        val base = videoFileName.substringBeforeLast('.', videoFileName)
        val found = folderFileNames.mapNotNull { n ->
            val ext = n.substringAfterLast('.', "").lowercase()
            if (ext !in EXTENSIONS) return@mapNotNull null
            val stem = n.substringBeforeLast('.')
            when {
                stem.equals(base, true) -> SubtitleCandidate(n, null)
                stem.startsWith("$base.", true) ->
                    SubtitleCandidate(n, stem.substring(base.length + 1).ifBlank { null })
                else -> null
            }
        }
        return found.sortedWith(compareBy({ it.language != null }, { it.name.lowercase() }))
    }

    // ---- Zeichensatz ----

    /** Wählbare Zeichensätze im Menü; name null = automatisch erkennen. */
    data class CharsetChoice(val label: String, val name: String?)

    val CHARSETS = listOf(
        CharsetChoice("Automatisch", null),
        CharsetChoice("UTF-8", "UTF-8"),
        CharsetChoice("UTF-16", "UTF-16"),
        CharsetChoice("Windows-1252", "windows-1252"),
        CharsetChoice("ISO-8859-1", "ISO-8859-1"),
    )

    private fun isValidUtf8(b: ByteArray): Boolean = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)); true
    } catch (_: CharacterCodingException) { false }

    /** BOM (UTF-8/UTF-16), sonst gültiges UTF-8, sonst Windows-1252. */
    fun detectCharset(b: ByteArray): Charset = when {
        b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() -> Charsets.UTF_8
        b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> Charsets.UTF_16LE
        b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> Charsets.UTF_16BE
        isValidUtf8(b) -> Charsets.UTF_8
        else -> Charset.forName("windows-1252")
    }

    /** Bytes dekodieren; [charsetName] null = automatisch. UTF-16 ohne BOM-Vorgabe wird per BOM (sonst LE) gewählt. BOM wird entfernt. */
    fun decode(b: ByteArray, charsetName: String? = null): String {
        val cs = when {
            charsetName == null -> detectCharset(b)
            charsetName.equals("UTF-16", true) -> {
                if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) Charsets.UTF_16BE else Charsets.UTF_16LE
            }
            else -> try { Charset.forName(charsetName) } catch (_: Exception) { detectCharset(b) }
        }
        return String(b, cs).removePrefix("\uFEFF")
    }

    /** Dateisuche im Ordner des Videos (nur echte Dateipfade). */
    fun findSidecars(video: File): List<File> {
        val dir = video.parentFile ?: return emptyList()
        val names = dir.list()?.toList() ?: return emptyList()
        return matchFor(video.name, names).map { File(dir, it.name) }
    }

    /** MIME-Typ für Media3 anhand der Endung (die bereitgestellte Datei ist immer SRT/VTT/SSA). */
    fun mimeFor(extension: String): String = when (extension.lowercase().removePrefix(".")) {
        "vtt" -> "text/vtt"
        "ass", "ssa" -> "text/x-ssa"
        else -> "application/x-subrip"
    }

    // ---- Menü-Logik (MX-Player-Stil), ohne Android ----

    const val DEFAULT_SIZE = 0.0533f
    const val MIN_SIZE = 0.02f
    const val MAX_SIZE = 0.15f
    const val SIZE_STEP = 0.005f
    const val OFFSET_STEP_MS = 100L
    val OFFSET_STEPS_MS = listOf(50L, 100L, 500L)

    /** Größe um Schritte ändern, begrenzt und gerundet. */
    fun stepSize(current: Float, steps: Int): Float =
        (Math.round((current + steps * SIZE_STEP) * 10000f) / 10000f).coerceIn(MIN_SIZE, MAX_SIZE)

    /** Versatz um Schritte (je OFFSET_STEP_MS) ändern. */
    fun stepOffset(currentMs: Long, steps: Int): Long = currentMs + steps * OFFSET_STEP_MS

    /** Versatz um Schritte der Größe [stepMs] ändern. */
    fun stepOffset(currentMs: Long, steps: Int, stepMs: Long): Long = currentMs + steps * stepMs

    /** "+0,5 s", "−1,25 s", "0 s". */
    fun formatOffset(ms: Long): String {
        if (ms == 0L) return "0 s"
        val a = Math.abs(ms)
        val frac = (a % 1000).toString().padStart(3, '0').trimEnd('0')
        val num = (a / 1000).toString() + if (frac.isEmpty()) "" else ",$frac"
        return (if (ms > 0) "+" else "−") + num + " s"
    }

    data class NamedColor(val name: String, val argb: Int)

    val TEXT_COLORS = listOf(
        NamedColor("Weiß", 0xFFFFFFFF.toInt()),
        NamedColor("Gelb", 0xFFFFEB3B.toInt()),
        NamedColor("Grün", 0xFF4CAF50.toInt()),
        NamedColor("Cyan", 0xFF00E5FF.toInt()),
        NamedColor("Rot", 0xFFF44336.toInt()),
        NamedColor("Schwarz", 0xFF000000.toInt()),
    )

    val BACKGROUNDS = listOf(
        NamedColor("Kein", 0x00000000),
        NamedColor("Halbtransparent", 0x99000000.toInt()),
        NamedColor("Schwarz", 0xFF000000.toInt()),
    )

    /** Anzeigename einer Sprache ("de" → "Deutsch"); null bei unbekannt/undefiniert. */
    fun languageName(code: String?): String? {
        val c = code?.trim()?.takeIf { it.isNotEmpty() && !it.equals("und", true) } ?: return null
        val n = java.util.Locale(c.substringBefore('-')).displayLanguage
        return if (n.isBlank()) c.uppercase() else n.replaceFirstChar { it.uppercase() }
    }

    /** Kurzname des Codecs aus MIME-Typ oder Codec-String; null bei unbekannt. */
    fun codecLabel(mime: String?): String? {
        val m = mime?.lowercase() ?: return null
        return when {
            "eac3-joc" in m -> "E-AC-3 JOC"
            "eac3" in m -> "E-AC-3"
            "ac3" in m -> "AC-3"
            "ac4" in m -> "AC-4"
            "true-hd" in m || "truehd" in m -> "TrueHD"
            "dts" in m || "vnd.dts" in m -> "DTS"
            "mp4a" in m || "aac" in m -> "AAC"
            "opus" in m -> "Opus"
            "vorbis" in m -> "Vorbis"
            "flac" in m -> "FLAC"
            "raw" in m || "pcm" in m -> "PCM"
            "mpeg" in m || "mp3" in m -> "MP3"
            "subrip" in m -> "SRT"
            "vtt" in m -> "VTT"
            "x-ssa" in m || "ssa" in m || "ass" in m -> "ASS"
            "pgs" in m -> "PGS"
            "vobsub" in m || "dvd" in m -> "VobSub"
            "dvb" in m -> "DVB"
            "tx3g" in m || "3gpp" in m -> "TX3G"
            "cea-608" in m -> "CEA-608"
            "cea-708" in m -> "CEA-708"
            else -> null
        }
    }

    /** 1 → Mono, 2 → Stereo, 6 → 5.1, 8 → 7.1, sonst "n Kanäle"; null bei unbekannt. */
    fun channelLabel(channels: Int): String? = when {
        channels <= 0 -> null
        channels == 1 -> "Mono"
        channels == 2 -> "Stereo"
        channels == 6 -> "5.1"
        channels == 8 -> "7.1"
        else -> "$channels Kanäle"
    }

    /** Menüzeile: "Deutsch · AC-3 · 5.1"; Titel der Spur ergänzt, Fallback "Spur n". */
    fun trackLabel(title: String?, language: String?, codec: String?, channels: Int, number: Int): String {
        val lang = languageName(language)
        val head = when {
            !title.isNullOrBlank() && lang != null && !title.contains(lang, true) -> "$lang ($title)"
            !title.isNullOrBlank() -> title
            lang != null -> lang
            else -> "Spur $number"
        }
        return listOfNotNull(head, codec, channelLabel(channels)).joinToString(" · ")
    }
}
