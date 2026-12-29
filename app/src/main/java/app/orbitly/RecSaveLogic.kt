package app.orbitly

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ein Fund in der Liste. [key] ist über die ganze Suche eindeutig und bleibt auch beim Zusammenführen gleich. */
data class RecEntry(val key: Long, val found: RecFound)

/** Dateinamen vom Datenträger sind fremde Daten: hier werden sie anzeigbar und speicherbar gemacht. */
object RecNames {
    /** Lässt Platz für „ (123)“ und die Endung der Teildatei (Grenze der Dateisysteme: 255 Bytes). */
    const val MAX_BYTES = 180
    private const val FORBIDDEN = "/\\:*?\"<>|"

    /** Name für Liste und Datei; ohne bekannten Namen z. B. „Bild_00012.jpg“. */
    fun of(entry: RecEntry): String = safe(entry.found.name, entry.found.extension, fallback(entry))

    private fun fallback(e: RecEntry): String {
        val word = when (e.found.kind) {
            RecKind.IMAGE -> "Bild"
            RecKind.VIDEO -> "Video"
            RecKind.AUDIO -> "Audio"
            RecKind.DOCUMENT -> "Dokument"
            RecKind.ARCHIVE -> "Archiv"
            RecKind.OTHER -> "Datei"
        }
        return word + "_" + e.key.toString().padStart(5, '0')
    }

    /** Ohne Pfadteile, Steuer- und Umkehrzeichen, führende Punkte; begrenzt lang; mit Endung. */
    fun safe(raw: String?, extension: String, fallback: String): String {
        val ext = safeExtension(extension)
        var name = scrub(raw.orEmpty()).trim().trimStart('.').trimEnd('.', ' ').trim()
        if (name.isEmpty() || name.all { it == '_' || it == '.' || it == ' ' }) name = fallback
        val dot = name.lastIndexOf('.')
        val ownExt = if (dot > 0) name.substring(dot + 1) else ""
        val hasExt = ownExt.length in 1..10 && ownExt.all { it.isLetterOrDigit() }
        val base = if (hasExt) name.substring(0, dot) else name
        val end = if (hasExt) ownExt else ext
        val suffix = if (end.isEmpty()) "" else ".$end"
        val short = cutBytes(base, MAX_BYTES - suffix.toByteArray().size).trimEnd('.', ' ').ifEmpty { fallback }
        return short + suffix
    }

    fun safeExtension(raw: String): String =
        raw.lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }.take(10)

    private fun scrub(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> {
                    out.append(c).append(s[i + 1])
                    i++
                }
                Character.isSurrogate(c) || c in FORBIDDEN -> out.append('_')
                Character.isISOControl(c) || Character.getType(c) == Character.FORMAT.toInt() -> out.append('_')
                else -> out.append(c)
            }
            i++
        }
        return out.toString()
    }

    private fun cutBytes(s: String, max: Int): String {
        var bytes = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            bytes += when {
                cp < 0x80 -> 1
                cp < 0x800 -> 2
                cp < 0x10000 -> 3
                else -> 4
            }
            if (bytes > max) return s.substring(0, i)
            i += Character.charCount(cp)
        }
        return s
    }

    /** Ordnername aus Datum und Uhrzeit, ohne Doppelpunkt (auf FAT nicht erlaubt). */
    fun folder(now: Long): String = SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.ROOT).format(Date(now))
}

/**
 * Sammelt Funde mehrerer Suchschritte und führt doppelte zusammen: Dieselbe Datei wird oft als gelöschter Eintrag
 * (mit Namen) und noch einmal am Inhalt gefunden. Im Zweifel bleiben beide stehen, damit nichts verloren geht.
 */
class RecCollector(private val limit: Int = MAX_ITEMS) {
    private val list = ArrayList<RecEntry>()
    private val ids = HashSet<String>()
    private val byStart = HashMap<Long, MutableList<Int>>()

    val size: Int get() = list.size
    val isFull: Boolean get() = list.size >= limit

    fun snapshot(): List<RecEntry> = ArrayList(list)

    /** [step] trennt die Nummernkreise der Suchschritte. false = nichts Neues oder Liste voll. */
    fun add(step: Int, item: RecFound): Boolean {
        if (isFull || !ids.add("$step|${item.id}")) return false
        val start = startOf(item)
        val same = start?.let { byStart[it] }.orEmpty()
        if (item.origin == RecOrigin.CARVED) {
            for (i in same) {
                val entry = list[i]
                if (entry.found.origin == RecOrigin.DELETED_ENTRY && isSameFile(entry.found, item)) {
                    list[i] = entry.copy(found = merged(entry.found, item))
                    return false
                }
            }
        } else if (item.origin == RecOrigin.DELETED_ENTRY) {
            for (i in same) {
                val old = list[i]
                if (old.found.origin == RecOrigin.CARVED && isSameFile(item, old.found)) {
                    list[i] = old.copy(found = merged(item, old.found))
                    return true
                }
            }
        }
        if (start != null) byStart.getOrPut(start) { ArrayList(1) }.add(list.size)
        list += RecEntry(list.size + 1L, item)
        return true
    }

    companion object {
        /** Obergrenze, damit die Liste nicht den Arbeitsspeicher füllt. */
        const val MAX_ITEMS = 100_000

        private val FAMILIES = listOf(
            setOf("jpg", "jpeg", "jpe", "jfif"),
            setOf("tif", "tiff"),
            setOf("heic", "heif", "hif"),
            setOf("mp4", "m4v", "mov", "m4a", "3gp", "3g2"),
            setOf("mkv", "webm", "mka"),
            setOf("mpg", "mpeg"),
            setOf("ogg", "oga", "ogv", "opus"),
            setOf("zip", "docx", "xlsx", "pptx", "odt", "ods", "odp", "epub", "apk", "jar"),
            setOf("doc", "xls", "ppt"),
            setOf("htm", "html"),
        )

        fun startOf(f: RecFound): Long? = (f.location as? RecLocation.Extents)?.list?.firstOrNull()?.offset

        /**
         * Gleicher Anfang allein genügt nicht: Der Platz eines gelöschten Eintrags kann längst eine andere Datei tragen.
         * Deshalb muss auch die Art passen, und bei abweichender Größe der Eintrag als vollständig gelten.
         */
        fun isSameFile(entry: RecFound, carved: RecFound): Boolean {
            if (startOf(entry) == null || startOf(entry) != startOf(carved)) return false
            val a = entry.extension.lowercase(Locale.ROOT)
            val b = carved.extension.lowercase(Locale.ROOT)
            val sameType = a == b || FAMILIES.any { a in it && b in it }
            return sameType && (entry.sizeBytes == carved.sizeBytes || entry.quality == RecQuality.GOOD)
        }

        /**
         * Name, Ordner und Größe kommen vom Eintrag. Ein am Inhalt bestätigter Fund verbessert eine ungewisse Einschätzung, aber
         * nie „beschädigt“ und nicht, wenn er einen Vorbehalt trägt: Dann ist nur der Aufbau geprüft, nicht der Inhalt.
         */
        fun merged(entry: RecFound, carved: RecFound): RecFound =
            if (entry.quality == RecQuality.UNKNOWN && carved.quality == RecQuality.GOOD && carved.note == null && entry.location == carved.location && entry.sizeBytes == carved.sizeBytes) {
                entry.copy(quality = RecQuality.GOOD)
            } else {
                entry
            }
    }
}

/** Filter der Ergebnisliste; eine leere Auswahl bedeutet „alle“. */
data class RecFilter(val kinds: Set<RecKind> = emptySet(), val qualities: Set<RecQuality> = emptySet()) {
    fun matches(f: RecFound): Boolean =
        (kinds.isEmpty() || f.kind in kinds) && (qualities.isEmpty() || f.quality in qualities)

    fun apply(list: List<RecEntry>): List<RecEntry> =
        if (kinds.isEmpty() && qualities.isEmpty()) list else list.filter { matches(it.found) }
}

/** Schutz privater Ordner in der Suche nach Resten (nicht für USB, Karte und Abbild). */
object RecPrivacy {
    /**
     * Gibt es Ausblend-Regeln oder private Ordner und ist der Privat-Modus aus, bleiben Reste ohne bekannten früheren Ordner weg:
     * Niemand kann sagen, ob sie aus einem privaten Ordner stammen. Bekannte Orte prüft schon [RecLeftovers].
     */
    fun mayShow(item: RecFound, hasRules: Boolean, privateActive: Boolean): Boolean =
        privateActive || !hasRules || originKnown(item)

    /** Ordner für Meldungen; null, wenn er zurzeit verborgen ist und deshalb nicht genannt werden darf. */
    fun folderToName(path: String?, isHidden: (String) -> Boolean): String? = path?.takeUnless(isHidden)

    /** Dateien im System-Papierkorb liegen noch in ihrem alten Ordner, auch wenn das der Stamm des Speichers ist. */
    private fun originKnown(item: RecFound): Boolean {
        if (!item.folder.isNullOrBlank()) return true
        val path = when (val l = item.location) {
            is RecLocation.FilePath -> l.path
            is RecLocation.ShellPath -> l.path
            is RecLocation.ContentUri, is RecLocation.Extents -> return false
        }
        return RecLeftLogic.parseTrashed(path.substringAfterLast('/')) != null
    }
}

/** Platzbedarf am Ziel. */
object RecSpace {
    /** Bleibt frei, damit das Gerät weiter arbeiten kann. */
    const val RESERVE = 50L * 1024 * 1024
    private const val BLOCK = 4096L

    /** Bytes für alle Dateien, je Datei auf ganze Blöcke gerundet; unsinnig große Angaben laufen nicht über. */
    fun needed(sizes: List<Long>): Long {
        var sum = 0L
        for (s in sizes) {
            val n = s.coerceAtLeast(0L)
            val rounded = if (n > Long.MAX_VALUE - BLOCK) Long.MAX_VALUE else (n + BLOCK - 1) / BLOCK * BLOCK
            sum = if (sum > Long.MAX_VALUE - rounded) Long.MAX_VALUE else sum + rounded
        }
        return sum
    }

    /** Fehlende Bytes, 0 = genug Platz. */
    fun missing(needed: Long, free: Long): Long {
        val usable = (free - RESERVE).coerceAtLeast(0L)
        return if (needed <= usable) 0L else needed - usable
    }
}

enum class RecTargetVerdict { OK, SAME_SOURCE, UNKNOWN }

object RecTargetCheck {
    /**
     * Liegt das Ziel auf der durchsuchten Quelle? [targetId] kommt aus RecSources.physicalIdOf.
     * Eine Abbilddatei selbst wird nie beschrieben, und Reste sind noch vorhandene Dateien, die nur kopiert werden:
     * Dort darf das Ziel auf demselben Speicher liegen.
     */
    fun check(source: RecSourceInfo?, targetId: String?): RecTargetVerdict = when {
        source == null || source.type == RecSourceType.IMAGE_FILE -> RecTargetVerdict.OK
        targetId == null -> RecTargetVerdict.UNKNOWN
        targetId == source.id -> RecTargetVerdict.SAME_SOURCE
        else -> RecTargetVerdict.OK
    }
}
