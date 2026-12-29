package app.orbitly

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Zerlegter Name einer Datei aus dem System-Papierkorb. [expiresAt] in Millisekunden, null bei unsinniger Zeit. */
data class RecLeftTrashedName(val original: String, val expiresAt: Long?)

/** Früherer Ort einer Datei. [path] ist absolut (für die Sichtbarkeitsprüfung), [folder] der Ordner auf dem Datenträger. */
data class RecLeftOriginal(val name: String, val path: String, val folder: String?)

/** Was ein Name in einem Ordner bedeutet. */
enum class RecLeftDirKind { NORMAL, TRASH, THUMBNAILS }

/** Was sich über das Original eines Vorschaubilds sagen lässt. */
sealed interface RecLeftThumbKey {
    /** Kennung in der Medienliste des Systems. */
    data class MediaId(val id: Long) : RecLeftThumbKey

    /** Die Vorschau heißt wie das Original. */
    data class FileName(val name: String) : RecLeftThumbKey

    /** Kein Rückschluss auf das Original möglich. */
    data object Unknown : RecLeftThumbKey
}

/** Reine Regeln der Restesuche: Namen, Ordner, Hinweistexte. Ohne Android, testbar. */
object RecLeftLogic {
    // Schreibweise wie im Android-Medienspeicher (MediaProvider, PATTERN_EXPIRES_FILE); die Zeit ist das Ablaufdatum in Sekunden.
    private val trashedName = Regex("""^\.trashed-(\d+)-([^/]+)$""", RegexOption.IGNORE_CASE)
    private const val MAX_SECONDS = 253_402_300_799L // Ende des Jahres 9999

    /** „.trashed-1700000000-Bild.jpg“ → „Bild.jpg“ samt Ablaufzeit; null, wenn der Name nicht so aufgebaut ist. */
    fun parseTrashed(fileName: String): RecLeftTrashedName? {
        val m = trashedName.matchEntire(fileName) ?: return null
        val seconds = m.groupValues[1].toLongOrNull()?.takeIf { it in 1..MAX_SECONDS }
        return RecLeftTrashedName(m.groupValues[2], seconds?.let { it * 1000 })
    }

    private val trashNames = setOf("trash", "trashes", "trashbin", "recycle", "recyclebin", "globaltrash")
    private val userTrash = Regex("""^\.trash-\d+$""", RegexOption.IGNORE_CASE)

    /**
     * Ist [name] ein Papierkorb-Ordner? Nur versteckte Namen („.“ oder „$“ am Anfang): Ein sichtbarer Ordner
     * „Trash“ kann alles Mögliche enthalten.
     */
    fun isTrashDir(name: String): Boolean {
        if (name.equals(StorageLogic.TRASH_FOLDER, ignoreCase = true) || userTrash.matches(name)) return true
        if (!name.startsWith(".") && !name.startsWith("$")) return false
        val plain = name.drop(1).lowercase(Locale.ROOT).filter { it != '.' && it != '_' && it != '-' && it != ' ' }
        return plain in trashNames
    }

    fun dirKind(name: String): RecLeftDirKind = when {
        isTrashDir(name) -> RecLeftDirKind.TRASH
        name.equals(".thumbnails", ignoreCase = true) -> RecLeftDirKind.THUMBNAILS
        else -> RecLeftDirKind.NORMAL
    }

    fun isThumbData(name: String): Boolean = name.startsWith(".thumbdata", ignoreCase = true)

    fun isWindowsBin(dirName: String): Boolean = dirName.equals("\$RECYCLE.BIN", ignoreCase = true)

    /** Verwaltungsdateien in Papierkörben, die nie eine gelöschte Datei des Nutzers sind. [trashDirName] = Name des Papierkorbs. */
    fun isTrashBookkeeping(name: String, trashDirName: String): Boolean =
        name.equals(".nomedia", true) || name.equals("desktop.ini", true) || name.equals(".DS_Store", true) ||
            name.endsWith(".trashinfo", true) ||
            isWindowsBin(trashDirName) && name.startsWith("\$I", true)

    // ---- Früherer Ort ----

    /** Pfadteile ohne „.“, „..“, Steuerzeichen; begrenzt, weil die Angaben von fremden Datenträgern stammen können. */
    fun safeParts(path: String): List<String> =
        path.split('/', '\\').map { p -> p.filterNot { it.isISOControl() }.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }.takeLast(64)

    /** Letzter Namensteil für die Anzeige, ohne Pfadanteile und Steuerzeichen. */
    fun safeName(name: String): String? = safeParts(name).lastOrNull()

    private fun original(volumeRoot: String, parts: List<String>): RecLeftOriginal? {
        val name = parts.lastOrNull() ?: return null
        return RecLeftOriginal(
            name = name,
            path = volumeRoot.trimEnd('/') + "/" + parts.joinToString("/"),
            folder = parts.dropLast(1).joinToString("/").ifEmpty { null },
        )
    }

    /**
     * Früherer Ort zu [path] im Papierkorb [trashRoot]. Wertet die Begleitdateien von Orbitly, Linux (`info/….trashinfo`) und
     * Windows (`$I…`) aus; [read] liefert deren Inhalt (begrenzt) oder null. Ohne Begleitdatei: null.
     */
    fun originalOf(volumeRoot: String, trashRoot: String, path: String, read: (String) -> ByteArray?): RecLeftOriginal? {
        val parts = path.removePrefix("$trashRoot/").split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val rootName = trashRoot.substringAfterLast('/')
        if (rootName.equals(StorageLogic.TRASH_FOLDER, ignoreCase = true)) {
            val text = read("$trashRoot/" + TrashInfo.infoName(parts[0])) ?: return null
            val top = TrashInfo.parse(String(text, Charsets.UTF_8))?.first ?: return null
            val vol = volumeRoot.trimEnd('/') + "/"
            if (top.startsWith(vol)) return original(volumeRoot, safeParts(top.removePrefix(vol)) + parts.drop(1))
            // Von einem anderen Datenträger: Pfad so behalten, wie er war.
            return original("", safeParts(top) + parts.drop(1))
        }
        if (isWindowsBin(rootName)) {
            val i = parts.indexOfFirst { it.startsWith("\$R", ignoreCase = true) }
            if (i < 0) return null
            val before = (listOf(trashRoot) + parts.take(i)).joinToString("/")
            val top = read(before + "/\$I" + parts[i].substring(2))?.let(::parseWindowsInfo) ?: return null
            return original(volumeRoot, safeParts(top) + parts.drop(i + 1))
        }
        val f = parts.indexOf("files")
        if (f in 0..1 && f + 1 < parts.size) {
            val before = (listOf(trashRoot) + parts.take(f)).joinToString("/")
            val top = read("$before/info/${parts[f + 1]}.trashinfo")?.let(::parseLinuxInfo) ?: return null
            return original(volumeRoot, safeParts(top) + parts.drop(f + 2))
        }
        return null
    }

    /** `Path=` aus einer Linux-Begleitdatei (freedesktop.org), Prozent-Kodierung aufgelöst. */
    fun parseLinuxInfo(bytes: ByteArray): String? {
        val lines = String(bytes, Charsets.UTF_8).lines()
        if (lines.firstOrNull()?.trim() != "[Trash Info]") return null
        val raw = lines.firstOrNull { it.startsWith("Path=") }?.substring(5)?.trim() ?: return null
        return HideRulesLogic.percentDecode(raw).ifBlank { null }
    }

    /**
     * Früherer Pfad aus einer Windows-Begleitdatei `$I…`, ohne Laufwerksbuchstaben. Aufbau (Little Endian): Fassung (8 Byte),
     * Größe (8), Löschzeit (8); Fassung 1: Pfad mit fester Länge ab 24; Fassung 2: Zeichenzahl (4) und Pfad ab 28.
     */
    fun parseWindowsInfo(bytes: ByteArray): String? {
        if (bytes.size < 28) return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val (start, chars) = when (b.getLong(0)) {
            1L -> 24 to (bytes.size - 24) / 2
            2L -> 28 to b.getInt(24)
            else -> return null
        }
        if (chars <= 0 || chars > (bytes.size - start) / 2) return null
        val text = String(bytes, start, chars * 2, Charsets.UTF_16LE).substringBefore('\u0000')
        val path = if (text.length >= 2 && text[1] == ':') text.substring(2) else text
        return path.ifBlank { null }
    }

    // ---- Vorschaubilder ----

    private val digits = Regex("""\d+""")
    private val hash = Regex("""[0-9a-f]{16,}""", RegexOption.IGNORE_CASE)

    /** Ordner, in denen das System Vorschauen als „<Kennung>.jpg“ ablegt (nur direkt darin). */
    private val systemThumbDirs = setOf("dcim/.thumbnails", "pictures/.thumbnails", "movies/.thumbnails")

    /** Albumcover sind keine Vorschauen gelöschter Fotos. */
    fun isMusicThumbDir(volumeRoot: String, dir: String): Boolean =
        dir.removePrefix(volumeRoot.trimEnd('/')).trim('/').equals("music/.thumbnails", ignoreCase = true)

    fun isVideoThumb(volumeRoot: String, path: String): Boolean =
        path.removePrefix(volumeRoot.trimEnd('/')).trim('/').startsWith("movies/.thumbnails/", ignoreCase = true)

    fun thumbKey(volumeRoot: String, path: String): RecLeftThumbKey {
        val rel = path.removePrefix(volumeRoot.trimEnd('/')).trim('/')
        val name = rel.substringAfterLast('/')
        val stem = name.substringBeforeLast('.', name)
        if (digits.matches(stem)) {
            val inSystemDir = rel.substringBeforeLast('/', "").lowercase(Locale.ROOT) in systemThumbDirs
            // Ältere Android-Fassungen benannten Vorschauen nach der Uhrzeit (13 Stellen): keine Kennung.
            val id = stem.toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE.toLong() }
            return if (inSystemDir && id != null) RecLeftThumbKey.MediaId(id) else RecLeftThumbKey.Unknown
        }
        return if (stem.isEmpty() || hash.matches(stem)) RecLeftThumbKey.Unknown else RecLeftThumbKey.FileName(name)
    }

    /** Namen, unter denen das Original einer gleichnamigen Vorschau liegen kann („Film.mp4.jpg“ → auch „Film.mp4“). */
    fun originalNames(thumbName: String): List<String> {
        val stem = thumbName.substringBeforeLast('.', "")
        return if ('.' in stem.trimStart('.')) listOf(thumbName, stem) else listOf(thumbName)
    }

    // ---- Art und Endung ----

    private val images = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "dng", "tif", "tiff", "svg", "cr2", "nef", "arw")
    private val videos = setOf("mp4", "m4v", "mkv", "webm", "3gp", "3g2", "mov", "avi", "mpg", "mpeg", "ts", "mts", "wmv", "flv")
    private val audio = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav", "amr", "mid", "midi", "wma")
    private val documents = setOf(
        "pdf", "txt", "md", "rtf", "csv", "html", "htm", "xml", "json", "epub",
        "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp",
    )
    private val archives = setOf("zip", "7z", "rar", "tar", "gz", "tgz", "bz2", "xz", "zst")

    /** Endung ohne Punkt, klein; leer bei fehlender oder unbrauchbarer Endung. */
    fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return ""
        return name.substring(dot + 1).lowercase(Locale.ROOT).takeIf { e -> e.length in 1..10 && e.all { it.isLetterOrDigit() } }.orEmpty()
    }

    fun kindOf(extension: String): RecKind = when (extension) {
        in images -> RecKind.IMAGE
        in videos -> RecKind.VIDEO
        in audio -> RecKind.AUDIO
        in documents -> RecKind.DOCUMENT
        in archives -> RecKind.ARCHIVE
        else -> RecKind.OTHER
    }

    /** Endung nach dem Dateianfang, für Dateien ohne Endung; leer, wenn unbekannt. */
    fun sniff(head: ByteArray): String {
        fun at(pos: Int, text: String) = head.size >= pos + text.length && text.indices.all { head[pos + it] == text[it].code.toByte() }
        return when {
            head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte() -> "jpg"
            at(1, "PNG\r\n") -> "png"
            at(0, "GIF87a") || at(0, "GIF89a") -> "gif"
            at(0, "RIFF") && at(8, "WEBP") -> "webp"
            at(0, "%PDF-") -> "pdf"
            at(0, "PK\u0003\u0004") -> "zip"
            at(4, "ftypheic") || at(4, "ftypheix") || at(4, "ftypmif1") -> "heic"
            at(4, "ftypavif") -> "avif"
            at(4, "ftypisom") || at(4, "ftypiso2") || at(4, "ftypmp4") || at(4, "ftypavc1") -> "mp4"
            else -> ""
        }
    }

    // ---- Sichtbarkeit ----

    /**
     * Trifft [hidden] auf [path] oder einen seiner Ordner unterhalb von [volumeRoot] zu? Namensmuster verbergen auch
     * ganze Ordner; deren Inhalt darf hier nicht wieder auftauchen.
     */
    fun hiddenDeep(path: String, volumeRoot: String, hidden: (String) -> Boolean): Boolean {
        val root = volumeRoot.trimEnd('/')
        var p = path.trimEnd('/')
        while (p.isNotEmpty() && p != root) {
            if (hidden(p)) return true
            p = p.substringBeforeLast('/', "")
        }
        return p.isNotEmpty() && hidden(p)
    }

    // ---- Texte ----

    fun systemTrashNote(expiresAt: Long?, now: Long): String = when {
        expiresAt == null -> "Liegt im Papierkorb des Systems."
        expiresAt <= now -> "Liegt im Papierkorb des Systems. Die Frist ist abgelaufen, Android kann die Datei jederzeit endgültig löschen."
        else -> "Liegt im Papierkorb des Systems, voraussichtlich bis " +
            SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY).format(Date(expiresAt)) + "."
    }

    fun trashNote(trashDirName: String): String =
        if (trashDirName.equals(StorageLogic.TRASH_FOLDER, ignoreCase = true)) "Liegt im Papierkorb von Orbitly."
        else "Liegt in einem versteckten Papierkorb („$trashDirName“)."

    /** [verified] = das Fehlen des Originals wurde geprüft. */
    fun thumbNote(video: Boolean, verified: Boolean): String =
        (if (video) "Nur ein kleines Vorschaubild, nicht das Video selbst. " else "Nur eine kleine Vorschau, nicht das Foto in voller Größe. ") +
            if (verified) "Das Original wurde nicht mehr gefunden." else "Ob das Original noch da ist, ließ sich nicht feststellen."
}
