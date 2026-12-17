package app.orbitly

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.io.File
import kotlin.coroutines.coroutineContext

enum class SearchType(val label: String) {
    ALL("Alle"), FOLDER("Ordner"), IMAGE("Bilder"), VIDEO("Videos"), AUDIO("Audio"),
    DOCUMENT("Dokumente"), ARCHIVE("Archive"), APK("APK")
}

/** Suchfilter. Leere/null-Felder filtern nicht. [pattern]: Teilstring, oder Muster mit * und ?. */
data class SearchFilter(
    val pattern: String = "",
    val type: SearchType = SearchType.ALL,
    val minSize: Long? = null,
    val maxSize: Long? = null,
    val modifiedAfter: Long? = null,
    val modifiedBefore: Long? = null,
    val caseSensitive: Boolean = false,
)

object FileSearchLogic {
    private val images = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif")
    private val videos = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "ts", "flv", "wmv")
    private val audios = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma")
    private val docs = setOf("pdf", "txt", "md", "doc", "docx", "odt", "xls", "xlsx", "ods", "ppt", "pptx", "odp", "rtf", "csv", "html", "htm", "epub")
    private val archives = setOf("zip", "tar", "gz", "tgz", "7z", "rar", "bz2", "xz", "jar")

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun typeOf(name: String, isDir: Boolean): SearchType {
        if (isDir) return SearchType.FOLDER
        val e = extension(name)
        return when {
            e == "apk" -> SearchType.APK
            e in images -> SearchType.IMAGE
            e in videos -> SearchType.VIDEO
            e in audios -> SearchType.AUDIO
            e in docs -> SearchType.DOCUMENT
            e in archives -> SearchType.ARCHIVE
            else -> SearchType.ALL
        }
    }

    /** Teilstring-Treffer; enthält das Muster * oder ?, muss der ganze Name passen. */
    fun matchesName(name: String, pattern: String, caseSensitive: Boolean = false): Boolean {
        if (pattern.isEmpty()) return true
        val n = if (caseSensitive) name else name.lowercase()
        val p = if (caseSensitive) pattern else pattern.lowercase()
        if (!p.contains('*') && !p.contains('?')) return n.contains(p)
        return globToRegex(p).matches(n)
    }

    private fun globToRegex(glob: String): Regex {
        val sb = StringBuilder()
        for (c in glob) when (c) {
            '*' -> sb.append(".*")
            '?' -> sb.append('.')
            else -> sb.append(Regex.escape(c.toString()))
        }
        return Regex(sb.toString())
    }

    fun matches(item: FileItem, f: SearchFilter): Boolean {
        if (!matchesName(item.name, f.pattern, f.caseSensitive)) return false
        if (f.type != SearchType.ALL && typeOf(item.name, item.isDir) != f.type) return false
        // Größe gilt nur für Dateien
        if (!item.isDir) {
            if (f.minSize != null && item.size < f.minSize) return false
            if (f.maxSize != null && item.size > f.maxSize) return false
        } else if (f.minSize != null || f.maxSize != null) return false
        if (f.modifiedAfter != null && item.modified < f.modifiedAfter) return false
        if (f.modifiedBefore != null && item.modified > f.modifiedBefore) return false
        return true
    }
}

/** Treffer der Inhaltssuche: Datei, Zeilennummer (ab 1) und die gekürzte Trefferzeile. */
data class ContentMatch(val item: FileItem, val lineNumber: Int, val line: String) {
    /** Ordner der Datei, für die Aktion „Ordner öffnen“. */
    val folder: String get() = FileSearchContent.parentFolder(item.path)
}

/** Reine Logik der Inhaltssuche (ohne Android). */
object FileSearchContent {
    /** Größenlimit je Datei: größere Dateien werden übersprungen. */
    const val MAX_FILE_BYTES = 2L * 1024 * 1024
    private const val MAX_LINE_CHARS = 300
    private const val SNIFF_BYTES = 8192

    private val textExt = setOf(
        "txt", "md", "log", "csv", "json", "xml", "html", "htm", "css", "js", "kt", "java", "py", "sh", "yml", "yaml",
        "ini", "conf", "cfg", "properties", "gradle", "toml", "srt", "vtt", "sql", "tex", "rtf", "c", "h", "cpp", "ts",
    )

    fun parentFolder(path: String): String {
        val t = path.trimEnd('/')
        val i = t.lastIndexOf('/')
        return if (i <= 0) "/" else t.substring(0, i)
    }

    /** Ist die Datei laut Endung/Inhalt Text? Endungslose Dateien nur, wenn der Anfang kein NUL-Byte enthält. */
    fun looksLikeText(name: String, head: ByteArray, headLen: Int = head.size): Boolean {
        for (i in 0 until minOf(headLen, head.size)) if (head[i] == 0.toByte()) return false
        val e = FileSearchLogic.extension(name)
        return e.isEmpty() || e in textExt || e !in binaryExt
    }

    private val binaryExt = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "mp4", "mkv", "mp3", "m4a", "zip", "apk", "pdf", "gz", "tar",
        "7z", "rar", "docx", "xlsx", "pptx", "odt", "so", "dex", "jar", "class", "bin", "iso", "db",
    )

    /** Trefferzeilen (Nummer, gekürzter Text) für [query] in [text]; höchstens [maxMatches]. */
    fun findInText(
        text: String, query: String, caseSensitive: Boolean = false, maxMatches: Int = 50,
        cancelled: () -> Boolean = { false },
    ): List<Pair<Int, String>> {
        if (query.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Int, String>>()
        var n = 0
        for (line in text.lineSequence()) {
            n++
            if (cancelled() || out.size >= maxMatches) break
            if (line.contains(query, ignoreCase = !caseSensitive)) out.add(n to line.trim().take(MAX_LINE_CHARS))
        }
        return out
    }

    /**
     * Sucht in einer lokalen Datei. Leer bei: zu groß (> 2 MB), binär, nicht lesbar.
     * Liest höchstens [MAX_FILE_BYTES] Bytes (UTF-8).
     */
    fun searchFile(
        item: FileItem, query: String, caseSensitive: Boolean = false, maxMatches: Int = 50,
        cancelled: () -> Boolean = { false },
    ): List<ContentMatch> {
        if (item.isDir || item.size > MAX_FILE_BYTES) return emptyList()
        return runCatching {
            val f = File(item.path)
            if (!f.isFile || f.length() > MAX_FILE_BYTES) return@runCatching emptyList<ContentMatch>()
            val bytes = f.inputStream().use { ins ->
                val buf = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(32 * 1024)
                while (buf.size() < MAX_FILE_BYTES) {
                    if (cancelled()) return@runCatching emptyList<ContentMatch>()
                    val r = ins.read(chunk, 0, minOf(chunk.size.toLong(), MAX_FILE_BYTES - buf.size()).toInt())
                    if (r < 0) break
                    buf.write(chunk, 0, r)
                }
                buf.toByteArray()
            }
            if (!looksLikeText(item.name, bytes, minOf(bytes.size, SNIFF_BYTES))) return@runCatching emptyList<ContentMatch>()
            findInText(String(bytes, Charsets.UTF_8), query, caseSensitive, maxMatches, cancelled)
                .map { ContentMatch(item, it.first, it.second) }
        }.getOrDefault(emptyList())
    }
}

object FileSearch {
    /** Lokale Verzeichnis-Symlinks werden nie betreten (Schleifen, Ausbruch aus dem Suchbaum). */
    fun isDirLink(source: FileSource, item: FileItem): Boolean =
        item.isDir && source === LocalFiles &&
            runCatching { java.nio.file.Files.isSymbolicLink(java.io.File(item.path).toPath()) }.getOrDefault(false)

    /** Rekursive Suche; jeder Treffer wird sofort ausgegeben. Abbrechen = Flow-Collector abbrechen. */
    fun search(source: FileSource, startPath: String, filter: SearchFilter): Flow<FileItem> = flow {
        val stack = ArrayDeque<String>()
        stack.addLast(startPath)
        while (stack.isNotEmpty() && coroutineContext.isActive) {
            val dir = stack.removeLast()
            val items = source.list(dir).getOrNull() ?: continue
            for (item in items) {
                if (!coroutineContext.isActive) return@flow
                if (FileSearchLogic.matches(item, filter)) emit(item)
                if (item.isDir && !isDirLink(source, item)) stack.addLast(item.path)
            }
        }
    }.flowOn(Dispatchers.IO)

    /** Synchrone Variante für Tests; [cancelled] wird je Eintrag geprüft. */
    fun searchBlocking(source: FileSource, startPath: String, filter: SearchFilter, cancelled: () -> Boolean = { false }): List<FileItem> {
        val out = ArrayList<FileItem>()
        val stack = ArrayDeque<String>()
        stack.addLast(startPath)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val items = source.list(dir).getOrNull() ?: continue
            for (item in items) {
                if (cancelled()) return out
                if (FileSearchLogic.matches(item, filter)) out.add(item)
                if (item.isDir && !isDirLink(source, item)) stack.addLast(item.path)
            }
        }
        return out
    }

    /**
     * Inhaltssuche in Textdateien (nur lokale Quelle; Dateien > 2 MB und Binärdateien werden übersprungen).
     * Pro Treffer-Zeile ein [ContentMatch]. [filter] begrenzt die Dateien (Name, Typ, Größe, Datum); sein Namensmuster wirkt mit.
     * Abbrechen = Flow-Collector abbrechen.
     */
    fun searchContent(
        source: FileSource, startPath: String, query: String, filter: SearchFilter = SearchFilter(),
    ): Flow<ContentMatch> = flow {
        if (source !== LocalFiles || query.isEmpty()) return@flow
        val ctx = coroutineContext
        val stack = ArrayDeque<String>()
        stack.addLast(startPath)
        while (stack.isNotEmpty() && coroutineContext.isActive) {
            val dir = stack.removeLast()
            val items = source.list(dir).getOrNull() ?: continue
            for (item in items) {
                if (!coroutineContext.isActive) return@flow
                if (item.isDir) {
                    if (!isDirLink(source, item)) stack.addLast(item.path)
                    continue
                }
                if (!FileSearchLogic.matches(item, filter)) continue
                for (m in FileSearchContent.searchFile(item, query, filter.caseSensitive, cancelled = { !ctx.isActive })) emit(m)
            }
        }
    }.flowOn(Dispatchers.IO)

    /** Synchrone Variante für Tests. */
    fun searchContentBlocking(
        source: FileSource, startPath: String, query: String, filter: SearchFilter = SearchFilter(),
        cancelled: () -> Boolean = { false },
    ): List<ContentMatch> {
        val out = ArrayList<ContentMatch>()
        if (source !== LocalFiles || query.isEmpty()) return out
        val stack = ArrayDeque<String>()
        stack.addLast(startPath)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val items = source.list(dir).getOrNull() ?: continue
            for (item in items) {
                if (cancelled()) return out
                if (item.isDir) {
                    if (!isDirLink(source, item)) stack.addLast(item.path)
                    continue
                }
                if (!FileSearchLogic.matches(item, filter)) continue
                out += FileSearchContent.searchFile(item, query, filter.caseSensitive, cancelled = cancelled)
            }
        }
        return out
    }
}
