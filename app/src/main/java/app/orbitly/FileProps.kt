package app.orbitly

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Eigenschaften einer Datei oder eines Ordners (wie MiXplorer „Eigenschaften“). */
data class FileDetails(
    val name: String,
    val path: String,
    val isDir: Boolean,
    /** Bei Ordnern die Summe aller enthaltenen Dateien (rekursiv). */
    val size: Long,
    val fileCount: Int,
    val dirCount: Int,
    val modified: Long,
    val type: String,
    val canRead: Boolean,
    val canWrite: Boolean,
    val canExecute: Boolean,
    val hidden: Boolean,
    /** Rechte als Text (z. B. `drwxr-x---`), falls bekannt (Shizuku); sonst [FileProps.permissionText]. */
    val permsText: String? = null,
    val owner: String? = null,
    val group: String? = null,
    /** Ziel, wenn der Eintrag ein symbolischer Link ist (nur lokal ermittelt). */
    val linkTarget: String? = null,
)

enum class HashAlgo(val label: String, val javaName: String) {
    MD5("MD5", "MD5"),
    SHA1("SHA-1", "SHA-1"),
    SHA256("SHA-256", "SHA-256"),
}

object FileProps {
    private val types = mapOf(
        "jpg" to "Bild (JPEG)", "jpeg" to "Bild (JPEG)", "png" to "Bild (PNG)", "gif" to "Bild (GIF)",
        "webp" to "Bild (WebP)", "bmp" to "Bild (BMP)",
        "mp4" to "Video (MP4)", "mkv" to "Video (MKV)", "avi" to "Video (AVI)", "webm" to "Video (WebM)",
        "mov" to "Video (MOV)", "m3u8" to "Wiedergabeliste (HLS)",
        "mp3" to "Audio (MP3)", "flac" to "Audio (FLAC)", "wav" to "Audio (WAV)", "ogg" to "Audio (OGG)",
        "m4a" to "Audio (M4A)", "aac" to "Audio (AAC)",
        "txt" to "Textdatei", "md" to "Markdown", "log" to "Protokoll", "json" to "JSON", "xml" to "XML",
        "html" to "HTML", "htm" to "HTML", "csv" to "CSV", "srt" to "Untertitel (SRT)",
        "ass" to "Untertitel (ASS)", "vtt" to "Untertitel (VTT)",
        "pdf" to "PDF-Dokument", "zip" to "ZIP-Archiv", "tar" to "TAR-Archiv", "gz" to "GZ-Archiv",
        "7z" to "7z-Archiv", "rar" to "RAR-Archiv", "apk" to "Android-App (APK)",
    )

    fun typeOf(name: String, isDir: Boolean): String {
        if (isDir) return "Ordner"
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isEmpty() || !name.contains('.')) return "Datei"
        return types[ext] ?: "${ext.uppercase(Locale.ROOT)}-Datei"
    }

    /** Liest die Eigenschaften. Symbolische Links in Ordnern werden nicht verfolgt. */
    fun details(file: File): FileDetails {
        var size = 0L
        var files = 0
        var dirs = 0
        if (file.isDirectory) {
            val stack = ArrayDeque<File>()
            stack.add(file)
            while (stack.isNotEmpty()) {
                val d = stack.removeLast()
                val children = d.listFiles() ?: continue
                for (c in children) {
                    if (isSymlink(c)) { files++; continue }
                    if (c.isDirectory) { dirs++; stack.add(c) } else { files++; size += c.length() }
                }
            }
        } else {
            size = file.length()
            files = if (file.exists()) 1 else 0
        }
        return FileDetails(
            name = file.name, path = file.path, isDir = file.isDirectory,
            size = size, fileCount = files, dirCount = dirs, modified = file.lastModified(),
            type = typeOf(file.name, file.isDirectory),
            canRead = file.canRead(), canWrite = file.canWrite(), canExecute = file.canExecute(),
            hidden = file.name.startsWith("."),
            owner = runCatching { java.nio.file.Files.getOwner(file.toPath()).name }.getOrNull(),
            linkTarget = runCatching {
                val pth = file.toPath()
                if (java.nio.file.Files.isSymbolicLink(pth)) java.nio.file.Files.readSymbolicLink(pth).toString() else null
            }.getOrNull(),
        )
    }

    /** Eigenschaften eines Shizuku-Pfads über `stat`. Blockierend, nicht auf dem Hauptthread. Fehler → null. */
    fun detailsShell(path: String): FileDetails? {
        val (code, out) = ShizukuBridge.exec(statCommand(path))
        if (code != 0) return null
        val st = parseStat(out) ?: return null
        val name = path.trimEnd('/').substringAfterLast('/').ifEmpty { "/" }
        var size = st.size
        var files = if (st.isDir) 0 else 1
        var dirs = 0
        if (st.isDir) {
            val (c2, o2) = ShizukuBridge.exec(arrayOf("du", "-sk", path))
            if (c2 == 0) o2.trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull()?.let { size = it * 1024 }
            val (c3, o3) = ShizukuBridge.exec(arrayOf("sh", "-c", "find \"\$1\" -type f | wc -l", "x", path))
            if (c3 == 0) files = o3.trim().toIntOrNull() ?: 0
            val (c4, o4) = ShizukuBridge.exec(arrayOf("sh", "-c", "find \"\$1\" -mindepth 1 -type d | wc -l", "x", path))
            if (c4 == 0) dirs = o4.trim().toIntOrNull() ?: 0
        }
        return FileDetails(
            name = name, path = path, isDir = st.isDir, size = size,
            fileCount = files, dirCount = dirs, modified = st.modified,
            type = typeOf(name, st.isDir),
            canRead = st.perms.getOrNull(1) == 'r', canWrite = st.perms.getOrNull(2) == 'w',
            canExecute = st.perms.getOrNull(3) == 'x',
            hidden = name.startsWith("."),
            permsText = st.perms, owner = st.owner, group = st.group,
        )
    }

    /** Prüfsumme einer Shizuku-Datei über die Shell; Fehler → null. Blockierend. */
    fun checksumShell(algo: HashAlgo, path: String): String? {
        val (code, out) = ShizukuBridge.exec(hashCommand(algo, path))
        return if (code == 0) parseHashOutput(algo, out) else null
    }

    private fun isSymlink(f: File): Boolean = try {
        val parent = f.parentFile
        val canon = if (parent == null) f else File(parent.canonicalFile, f.name)
        canon.canonicalFile != canon.absoluteFile
    } catch (e: Exception) { false }

    /** „rwx“-Darstellung für den aktuellen Benutzer, nicht Vorhandenes als „-“. */
    fun permissionText(d: FileDetails): String = d.permsText ?: (if (d.canRead) "r" else "-") + (if (d.canWrite) "w" else "-") + (if (d.canExecute) "x" else "-")

    /** Zugriff in Worten; bei Shizuku-Pfaden die Rechte des Systems, weil sie nicht für diese App gelten. */
    fun accessText(d: FileDetails): String = d.permsText ?: when {
        d.canRead && d.canWrite -> "Lesen und ändern"
        d.canRead -> "Nur lesen"
        d.canWrite -> "Nur ändern"
        else -> "Kein Zugriff"
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var i = -1
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        return String.format(Locale.GERMANY, "%.1f %s", v, units[i])
    }

    fun formatDate(millis: Long, pattern: String = "dd.MM.yyyy HH:mm:ss"): String =
        SimpleDateFormat(pattern, Locale.GERMANY).format(Date(millis))

    // ---------- Shizuku-Pfade (Shell-Ausgabe, reine Logik) ----------

    /** Rechte, Besitzer und Gruppe aus `stat` (z. B. `drwxrwx--x`, `u0_a123`, `ext_data_rw`). */
    data class ShellStat(
        val perms: String, val owner: String, val group: String,
        val size: Long, val modified: Long, val isDir: Boolean,
    )

    /** Befehl für [parseStat]; folgt Links wie [ShizukuFiles.list]. Pfad als Argument, nie im Skript. */
    fun statCommand(path: String): Array<String> =
        arrayOf("stat", "-L", "-c", "%A|%U|%G|%s|%Y|%F", path)

    /** Liest eine `statCommand`-Zeile; unlesbare Zeile → null. */
    fun parseStat(output: String): ShellStat? {
        val line = output.lines().firstOrNull { it.count { c -> c == '|' } >= 5 } ?: return null
        val p = line.split("|", limit = 6)
        if (p[0].isBlank()) return null
        return ShellStat(
            perms = p[0].trim(), owner = p[1].trim(), group = p[2].trim(),
            size = p[3].trim().toLongOrNull() ?: 0L,
            modified = (p[4].trim().toLongOrNull() ?: 0L) * 1000,
            isDir = p[5].trim().startsWith("directory"),
        )
    }

    /** Befehl der Shell-Prüfsumme (toybox: md5sum, sha1sum, sha256sum). */
    fun hashCommand(algo: HashAlgo, path: String): Array<String> = arrayOf(
        when (algo) { HashAlgo.MD5 -> "md5sum"; HashAlgo.SHA1 -> "sha1sum"; HashAlgo.SHA256 -> "sha256sum" },
        path,
    )

    /** Hex-Wert aus der Ausgabe von `sha256sum` & Co. (erste Spalte); falsche Länge/Zeichen → null. */
    fun parseHashOutput(algo: HashAlgo, output: String): String? {
        val token = output.trim().lineSequence().firstOrNull()?.trim()?.split(Regex("\\s+"))?.firstOrNull()
            ?.lowercase(Locale.ROOT) ?: return null
        val len = when (algo) { HashAlgo.MD5 -> 32; HashAlgo.SHA1 -> 40; HashAlgo.SHA256 -> 64 }
        return token.takeIf { it.length == len && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    /**
     * Berechnet mehrere Prüfsummen in einem Lesedurchgang.
     * [onProgress] erhält (gelesene Bytes, Gesamtgröße). [isCancelled] bricht ab → null.
     * Ergebnis: Kleinbuchstaben-Hex je Algorithmus.
     */
    fun checksums(
        file: File,
        algos: Collection<HashAlgo> = HashAlgo.values().toList(),
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): Map<HashAlgo, String>? {
        val digests = algos.associateWith { MessageDigest.getInstance(it.javaName) }
        val total = file.length()
        var done = 0L
        val buf = ByteArray(64 * 1024)
        onProgress(0, total)
        FileInputStream(file).use { input ->
            while (true) {
                if (isCancelled()) return null
                val n = input.read(buf)
                if (n < 0) break
                for (m in digests.values) m.update(buf, 0, n)
                done += n
                onProgress(done, total)
            }
        }
        return digests.mapValues { (_, m) -> m.digest().joinToString("") { "%02x".format(it) } }
    }
}
