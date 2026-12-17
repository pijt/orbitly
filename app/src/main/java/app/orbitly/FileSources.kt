package app.orbitly

import android.os.Environment
import java.io.File
import java.io.IOException

/** [isLink] = symbolischer Link (bei [isDir] zeigt er auf einen Ordner). */
data class FileItem(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val isLink: Boolean = false,
)

interface FileSource {
    val root: String
    fun list(path: String): Result<List<FileItem>>
    fun delete(path: String): String?
}

/** Normaler Dateizugriff. Braucht die Berechtigung "Zugriff auf alle Dateien". */
object LocalFiles : FileSource {
    override val root: String = Environment.getExternalStorageDirectory().absolutePath

    override fun list(path: String): Result<List<FileItem>> = runCatching {
        val files = File(path).listFiles()
            ?: throw IOException(
                if (StorageLogic.needsShizukuOnDevice(path, android.os.Build.VERSION.SDK_INT)) {
                    "Android/data und Android/obb sind ab Android 11 nur über Shizuku lesbar"
                } else {
                    "Ordner nicht lesbar"
                },
            )
        files.filter { !HideRules.isHiddenPath(it.absolutePath) }.map {
            FileItem(
                it.name, it.absolutePath, it.isDirectory, if (it.isDirectory) 0L else it.length(), it.lastModified(),
                isLink = runCatching { java.nio.file.Files.isSymbolicLink(it.toPath()) }.getOrDefault(false),
            )
        }.sortedWith(compareByDescending<FileItem> { it.isDir }.thenBy { it.name.lowercase() })
    }

    override fun delete(path: String): String? =
        if (deleteNoFollow(File(path))) null else "Löschen fehlgeschlagen"

    /** Löscht rekursiv, folgt aber keinen symbolischen Links (ein Link wird nur selbst entfernt, nie sein Ziel). */
    fun deleteNoFollow(f: File): Boolean {
        val link = runCatching { java.nio.file.Files.isSymbolicLink(f.toPath()) }.getOrDefault(false)
        if (!link && f.isDirectory) {
            var ok = true
            f.listFiles()?.forEach { if (!deleteNoFollow(it)) ok = false }
            if (!ok) return false
        }
        return f.delete()
    }

    fun rename(path: String, newName: String): String? {
        val clean = newName.trim()
        if (clean.isEmpty() || clean.contains('/')) return "Ungültiger Name"
        val src = File(path)
        val dst = File(src.parentFile, clean)
        if (dst.exists()) return "Name existiert schon"
        return if (src.renameTo(dst)) null else "Umbenennen fehlgeschlagen"
    }

    fun mkdir(parent: String, name: String): String? {
        val clean = name.trim()
        if (clean.isEmpty() || clean.contains('/')) return "Ungültiger Name"
        val dir = File(parent, clean)
        if (dir.exists()) return "Name existiert schon"
        return if (dir.mkdirs()) null else "Ordner konnte nicht erstellt werden"
    }

    fun paste(src: String, destDir: String, move: Boolean): String? {
        val from = File(src)
        val target = File(destDir, from.name)
        if (target.exists()) return "Ziel existiert schon: ${from.name}"
        if (from.isDirectory && (destDir == src || destDir.startsWith("$src/"))) {
            return "Ein Ordner kann nicht in sich selbst eingefügt werden"
        }
        return try {
            if (move && from.renameTo(target)) {
                null
            } else if (from.copyRecursively(target, overwrite = false)) {
                if (move) from.deleteRecursively()
                null
            } else {
                "Kopieren fehlgeschlagen"
            }
        } catch (e: Exception) {
            "Fehlgeschlagen: ${e.message}"
        }
    }
}

/**
 * Zugriff über die Shell von Shizuku. Damit sind unter anderem Android/data und Android/obb
 * lesbar. Interne App-Daten (/data/data) bleiben der Shell verschlossen, dafür wäre Root nötig.
 */
object ShizukuFiles : FileSource {
    override val root: String = "/storage/emulated/0"
    const val OUT_DIR = "/storage/emulated/0/Download/Orbitly"

    /**
     * Pro Eintrag eine Zeile `Link|Typ|Größe|Zeit|Pfad`. Erfasst auch Namen mit zwei Punkten am Anfang
     * und defekte Links (dann ohne `-L`).
     */
    internal const val LIST_SCRIPT = "for f in \"\$1\"/* \"\$1\"/.[!.]* \"\$1\"/..?*; do " +
        "if [ -L \"\$f\" ]; then l=1; elif [ -e \"\$f\" ]; then l=0; else continue; fi; " +
        "printf '%s|' \$l; " +
        "stat -L -c '%F|%s|%Y|%n' \"\$f\" 2>/dev/null || stat -c '%F|%s|%Y|%n' \"\$f\"; done; exit 0"

    /** Eine Zeile aus [LIST_SCRIPT]; null, wenn sie nicht passt. */
    fun parseListLine(line: String): FileItem? {
        val parts = line.split("|", limit = 5)
        if (parts.size < 5 || (parts[0] != "0" && parts[0] != "1")) return null
        return FileItem(
            name = parts[4].substringAfterLast('/'),
            path = parts[4],
            isDir = parts[1].startsWith("directory"),
            size = parts[2].toLongOrNull() ?: 0L,
            modified = (parts[3].toLongOrNull() ?: 0L) * 1000,
            isLink = parts[0] == "1",
        )
    }

    override fun list(path: String): Result<List<FileItem>> {
        val script = "[ -r \"\$1\" ] || exit 3; " + LIST_SCRIPT
        val (code, output) = ShizukuBridge.exec(arrayOf("sh", "-c", script, "x", path))
        if (code == 3) return Result.failure(IOException("Ordner nicht lesbar (auch nicht über Shizuku)"))
        if (code != 0) return Result.failure(IOException(output.take(120).ifBlank { "Fehler $code" }))
        val items = output.lines().mapNotNull { parseListLine(it) }
            .filterNot { HideRules.isHiddenPath(it.path) }
            .sortedWith(compareByDescending<FileItem> { it.isDir }.thenBy { it.name.lowercase() })
        return Result.success(items)
    }

    override fun delete(path: String): String? {
        val (code, output) = ShizukuBridge.exec(arrayOf("rm", "-rf", path))
        return if (code == 0) null else "Löschen fehlgeschlagen: " + output.take(80)
    }

    /** Kopiert nach Download/Orbitly, damit die Datei normal erreichbar ist. */
    fun copyOut(path: String): String? {
        val (code, output) = ShizukuBridge.exec(
            arrayOf("sh", "-c", "mkdir -p \"\$1\" && cp -r \"\$2\" \"\$1\"/", "x", OUT_DIR, path),
        )
        return if (code == 0) null else "Kopieren fehlgeschlagen: " + output.take(80)
    }
}

/** Filtert versteckte Einträge (Name beginnt mit "."), wenn [show] false ist. */
fun List<FileItem>.filterHidden(show: Boolean): List<FileItem> =
    if (show) this else filter { !it.name.startsWith(".") }

/** Anzahl der Einträge, die [filterHidden] bei `show=false` ausblendet. */
fun List<FileItem>.hiddenCount(): Int = count { it.name.startsWith(".") }

/** Ordner enthält eine Datei `.nomedia` (Galerie und Medienbibliothek überspringen ihn). */
fun List<FileItem>.hasNomedia(): Boolean = any { !it.isDir && it.name == ".nomedia" }
