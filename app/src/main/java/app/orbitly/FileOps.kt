package app.orbitly

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.io.StringWriter
import java.nio.file.Files
import java.util.Properties

/** Was bei einem schon vorhandenen Ziel passieren soll. */
enum class ConflictChoice { SKIP, REPLACE, RENAME }

/** Ein Namenskonflikt: Quelle -> Ziel existiert schon. */
data class FileConflict(val source: String, val target: String, val isDir: Boolean)

/** Fortschritt einer laufenden Operation. */
data class OpProgress(
    val doneBytes: Long,
    val totalBytes: Long,
    val current: String,
    val doneItems: Int,
    val totalItems: Int,
    /** Geschwindigkeit in Bytes/s; 0 = (noch) unbekannt. */
    val bytesPerSec: Long = 0L,
    /** Geschätzte Restzeit in Sekunden; -1 = unbekannt. */
    val etaSeconds: Long = -1L,
) {
    /** Bei unbekannter Gesamtgröße (0 Bytes) zählt der Fortschritt nach Elementen. */
    val fraction: Float
        get() = when {
            totalBytes > 0L -> (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
            totalItems > 0 -> (doneItems.toFloat() / totalItems).coerceIn(0f, 1f)
            else -> 0f
        }

    /** z. B. "12,3 MB/s · noch 1 min 5 s"; leer, solange nichts bekannt ist. */
    val detailLabel: String
        get() = listOf(ProgressFormat.speed(bytesPerSec), ProgressFormat.eta(etaSeconds)).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** Reine Textformate für Fortschritt, ohne Android. */
object ProgressFormat {
    fun bytes(n: Long): String {
        if (n < 1024) return "$n B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = n.toDouble()
        var i = -1
        while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
        val tenths = Math.round(v * 10)
        return "${tenths / 10},${tenths % 10} ${units[i]}"
    }

    fun speed(bytesPerSec: Long): String = if (bytesPerSec <= 0) "" else bytes(bytesPerSec) + "/s"

    fun eta(seconds: Long): String = when {
        seconds < 0 -> ""
        seconds < 60 -> "noch $seconds s"
        seconds < 3600 -> "noch ${seconds / 60} min ${seconds % 60} s"
        else -> "noch ${seconds / 3600} h ${seconds % 3600 / 60} min"
    }
}

/**
 * Misst die Geschwindigkeit über ein Zeitfenster (letzte [WINDOW_MS] ms) und schätzt die Restzeit.
 * [clock] liefert Millisekunden (für Tests austauschbar).
 */
class SpeedMeter(private val clock: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private val samples = ArrayDeque<Pair<Long, Long>>()

    /** Meldet den aktuellen Byte-Stand, liefert Bytes/s (0, solange zu wenig Zeit vergangen ist). */
    fun update(bytes: Long): Long {
        val now = clock()
        samples.addLast(now to bytes)
        while (samples.size > 2 && samples[1].first <= now - WINDOW_MS) samples.removeFirst()
        val first = samples.first()
        val dt = now - first.first
        if (dt < MIN_MS || bytes <= first.second) return 0L
        return (bytes - first.second) * 1000L / dt
    }

    fun eta(remainingBytes: Long, bytesPerSec: Long): Long =
        if (bytesPerSec <= 0L || remainingBytes < 0L) -1L else (remainingBytes + bytesPerSec - 1) / bytesPerSec

    companion object {
        const val WINDOW_MS = 5000L
        const val MIN_MS = 250L
    }
}

/** Rückgängig-Eintrag: [to] wieder nach [from] verschieben. */
data class UndoEntry(val from: String, val to: String)

data class OpResult(val done: Int, val skipped: Int, val errors: List<String>, val undo: List<UndoEntry>)

/** Reine Namenslogik, ohne Android. */
object FileNaming {
    /** "a.txt" -> "a (2).txt"; bei Ordnern/Dateien ohne Endung "a (2)". Startet bei 2. */
    fun numbered(name: String, n: Int): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0) "$name ($n)" else name.substring(0, dot) + " ($n)" + name.substring(dot)
    }

    /** Erster freier Name; [exists] prüft, ob ein Name im Zielordner belegt ist. */
    fun unique(name: String, exists: (String) -> Boolean): String {
        if (!exists(name)) return name
        var n = 2
        while (exists(numbered(name, n))) n++
        return numbered(name, n)
    }

    /** Fehlertext oder null, wenn der Name gültig ist. */
    fun validate(name: String): String? {
        val clean = name.trim()
        return when {
            clean.isEmpty() -> "Ungültiger Name"
            clean == "." || clean == ".." -> "Ungültiger Name"
            clean.contains('/') -> "Ungültiger Name"
            else -> null
        }
    }

    /** Ziel liegt im Quellordner selbst oder darunter. */
    fun isInside(parent: String, child: String): Boolean {
        val p = parent.trimEnd('/')
        val c = child.trimEnd('/')
        return c == p || c.startsWith("$p/")
    }
}

/** Eintrag im Papierkorb. [originalPath] ist null, wenn keine .trashinfo vorhanden ist. */
data class TrashEntry(
    val name: String,
    val trashPath: String,
    val originalPath: String?,
    val deletedAt: Long,
    val isDir: Boolean,
    val size: Long,
)

/** Format der .trashinfo (Properties: Path, DeletionDate in ms). Reine Logik. */
object TrashInfo {
    fun infoName(entryName: String): String = ".$entryName.trashinfo"

    fun isInfoName(name: String): Boolean = name.startsWith(".") && name.endsWith(".trashinfo")

    fun format(original: String, deletedAt: Long): String {
        val p = Properties()
        p.setProperty("Path", original)
        p.setProperty("DeletionDate", deletedAt.toString())
        val w = StringWriter()
        p.store(w, "Orbitly Papierkorb")
        return w.toString()
    }

    /** Pfad und Zeit, oder null bei unlesbarem/leerem Inhalt. */
    fun parse(text: String): Pair<String, Long>? = try {
        val p = Properties()
        p.load(StringReader(text))
        val path = p.getProperty("Path")
        if (path.isNullOrBlank()) null else path to (p.getProperty("DeletionDate")?.toLongOrNull() ?: 0L)
    } catch (e: Exception) {
        null
    }
}

/** Datei ist ein symbolischer Link (auch kaputt). */
internal fun isSymlink(f: File): Boolean = try { Files.isSymbolicLink(f.toPath()) } catch (e: Exception) { false }

/** Existiert, ohne Links aufzulösen (kaputte Links zählen). */
internal fun lexists(f: File): Boolean = f.exists() || isSymlink(f)

/** Löscht rekursiv, ohne in Verzeichnis-Links abzusteigen (nur der Link selbst fällt weg). */
internal fun deleteTree(f: File): Boolean {
    if (!isSymlink(f) && f.isDirectory) f.listFiles()?.forEach { deleteTree(it) }
    return f.delete() || !lexists(f)
}

/** Quelle ist nach dem Kopieren komplett, aber das Löschen des Originals schlug fehl. */
class SourceLeftoverException(msg: String) : IOException(msg)

/**
 * Dateioperationen auf lokalen Pfaden (java.io.File) mit Fortschritt und Abbruch.
 * Abbruch: den aufrufenden Coroutine-Job abbrechen. Shizuku-Pfade sind hier nicht abgedeckt.
 * Löschen geht über den Papierkorb-Ordner [trashDir] (verschieben, damit rückgängig möglich).
 */
object FileOps {
    private const val BUF = 64 * 1024

    /** Konflikte, die beim Einfügen von [sources] nach [destDir] entstünden. */
    fun findConflicts(sources: List<String>, destDir: String): List<FileConflict> =
        sources.mapNotNull {
            val f = File(it)
            val t = File(destDir, f.name)
            if (t.exists()) FileConflict(it, t.absolutePath, f.isDirectory) else null
        }

    fun totalSize(paths: List<String>): Long = paths.sumOf { sizeOf(File(it)) }

    private fun sizeOf(f: File): Long = when {
        isSymlink(f) -> if (f.isDirectory) 0L else f.length() // Verzeichnis-Links nicht verfolgen
        f.isDirectory -> f.listFiles()?.sumOf { sizeOf(it) } ?: 0L
        else -> f.length()
    }

    /**
     * Kopiert oder verschiebt [sources] nach [destDir].
     * [resolve] wird je Konflikt gefragt (z. B. Dialog); [onProgress] meldet den Stand.
     * Verschieben ersetzt Rückgängig-Einträge (Ziel -> Quelle), Kopieren liefert keine.
     */
    suspend fun paste(
        sources: List<String>,
        destDir: String,
        move: Boolean,
        resolve: suspend (FileConflict) -> ConflictChoice,
        onProgress: (OpProgress) -> Unit = {},
    ): OpResult {
        val errors = mutableListOf<String>()
        val undo = mutableListOf<UndoEntry>()
        var skipped = 0
        var done = 0
        val total = totalSize(sources)
        val state = Counter(total, sources.size, onProgress)
        for (src in sources) {
            currentCoroutineContext().ensureActive()
            val from = File(src)
            if (!lexists(from)) { errors += "Nicht gefunden: ${from.name}"; continue }
            if (from.isDirectory && FileNaming.isInside(src, destDir)) {
                errors += "Ein Ordner kann nicht in sich selbst eingefügt werden: ${from.name}"; continue
            }
            var target = File(destDir, from.name)
            var backup: File? = null
            if (target.absolutePath == from.absolutePath) {
                if (move) { skipped++; continue }
                target = File(destDir, FileNaming.unique(from.name) { File(destDir, it).exists() })
            } else if (lexists(target)) {
                when (resolve(FileConflict(src, target.absolutePath, from.isDirectory))) {
                    ConflictChoice.SKIP -> { skipped++; state.skipBytes(sizeOf(from)); continue }
                    ConflictChoice.RENAME ->
                        target = File(destDir, FileNaming.unique(from.name) { File(destDir, it).exists() })
                    ConflictChoice.REPLACE -> {
                        // Ziel nur beiseite schieben; erst nach Erfolg wird es gelöscht.
                        val b = File(destDir, FileNaming.unique(".${target.name}.ersetzt") { lexists(File(destDir, it)) })
                        if (!target.renameTo(b)) { errors += "Ersetzen fehlgeschlagen: ${from.name}"; continue }
                        backup = b
                    }
                }
            }
            try {
                state.current = from.name
                if (move) moveOne(from, target, state) else copyTree(from, target, state)
                backup?.let { deleteTree(it) }
                done++
                if (move) undo += UndoEntry(from = src, to = target.absolutePath)
                state.itemDone()
            } catch (e: SourceLeftoverException) {
                // Ziel ist vollständig; Original teils noch da. Ziel behalten.
                backup?.let { deleteTree(it) }
                errors += "${from.name}: ${e.message}"
            } catch (e: CancellationException) {
                rollback(target, backup)
                throw e
            } catch (e: Exception) {
                rollback(target, backup)
                errors += "${from.name}: ${JobErrorText.describe(e)}"
            }
        }
        return OpResult(done, skipped, errors, undo)
    }

    private class Counter(val total: Long, val items: Int, val cb: (OpProgress) -> Unit) {
        var bytes = 0L
        var doneItems = 0
        var current = ""
        private val meter = SpeedMeter()
        fun add(n: Long) { bytes += n; emit() }
        fun skipBytes(n: Long) = add(n)
        fun itemDone() { doneItems++; emit() }
        fun emit() {
            val sp = meter.update(bytes)
            cb(OpProgress(bytes, total, current, doneItems, items, sp, meter.eta(total - bytes, sp)))
        }
    }

    /** Entfernt Halbfertiges am Ziel und stellt das beiseite geschobene Original wieder her. */
    private fun rollback(target: File, backup: File?) {
        deleteTree(target)
        if (backup != null && !backup.renameTo(target)) {
            // Notfall: Sicherung bleibt unter ihrem Namen erhalten.
        }
    }

    private suspend fun moveOne(from: File, to: File, st: Counter) {
        val size = sizeOf(from)
        if (from.renameTo(to)) { st.add(size); return }
        try {
            copyTree(from, to, st)
            if (sizeOf(to) != size) throw IOException("Die Kopie war unvollständig, das Original bleibt erhalten")
        } catch (e: Throwable) {
            deleteTree(to)
            throw e
        }
        if (!deleteTree(from)) throw SourceLeftoverException("Kopiert, aber das Original ließ sich nicht vollständig löschen und ist noch da")
    }

    private suspend fun copyTree(from: File, to: File, st: Counter) {
        if (isSymlink(from) && (from.isDirectory || !from.exists())) {
            // Verzeichnis-Link (oder kaputter Link): Link selbst nachbilden, nicht hineinsteigen.
            try {
                Files.createSymbolicLink(to.toPath(), Files.readSymbolicLink(from.toPath()))
            } catch (e: Exception) {
                throw IOException("Die Verknüpfung „${from.name}“ lässt sich hier nicht anlegen")
            }
            return
        }
        if (from.isDirectory) {
            if (!to.exists() && !to.mkdirs()) throw IOException("Der Ordner konnte nicht angelegt werden")
            for (c in from.listFiles() ?: throw IOException("Ordner nicht lesbar")) {
                copyTree(c, File(to, c.name), st)
            }
            return
        }
        val tmp = File(to.parentFile, to.name + ".part")
        try {
            from.inputStream().use { i ->
                tmp.outputStream().use { o ->
                    val buf = ByteArray(BUF)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = i.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        st.add(n.toLong())
                    }
                }
            }
            if (!tmp.renameTo(to)) throw IOException("Im Zielordner lässt sich nicht speichern")
            to.setLastModified(from.lastModified())
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /** Verschiebt [paths] in [trashDir]. Rückgängig-Einträge: Papierkorb -> Original. */
    suspend fun trash(paths: List<String>, trashDir: String, onProgress: (OpProgress) -> Unit = {}): OpResult {
        val dir = File(trashDir)
        if (!dir.exists() && !dir.mkdirs()) return OpResult(0, 0, listOf("Der Papierkorb konnte nicht angelegt werden, es wurde nichts gelöscht"), emptyList())
        val errors = mutableListOf<String>()
        val undo = mutableListOf<UndoEntry>()
        var done = 0
        val st = Counter(0, paths.size, onProgress)
        for (p in paths) {
            currentCoroutineContext().ensureActive()
            val from = File(p)
            if (!lexists(from)) { errors += "Nicht gefunden: ${from.name}"; continue }
            if (FileNaming.isInside(trashDir, p) || FileNaming.isInside(p, trashDir)) {
                errors += "Der Papierkorb selbst lässt sich nicht löschen: ${from.name}"; continue
            }
            val target = File(dir, FileNaming.unique(from.name) { File(dir, it).exists() })
            try {
                st.current = from.name
                moveOne(from, target, st)
                writeInfo(dir, target.name, from.absolutePath)
                done++
                undo += UndoEntry(from = p, to = target.absolutePath)
                st.itemDone()
            } catch (e: SourceLeftoverException) {
                writeInfo(dir, target.name, from.absolutePath)
                errors += "${from.name}: ${e.message}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errors += "${from.name}: ${JobErrorText.describe(e)}"
            }
        }
        return OpResult(done, 0, errors, undo)
    }

    private fun writeInfo(trashDir: File, entryName: String, original: String) {
        runCatching { File(trashDir, TrashInfo.infoName(entryName)).writeText(TrashInfo.format(original, System.currentTimeMillis()), Charsets.UTF_8) }
    }

    /** Inhalt des Papierkorbs, neueste zuerst. Berechnet Größen: nicht auf dem Hauptthread aufrufen. */
    fun listTrash(trashDir: String): List<TrashEntry> {
        val dir = File(trashDir)
        val kids = dir.listFiles() ?: return emptyList()
        return kids.filter { !TrashInfo.isInfoName(it.name) }.map { f ->
            val info = File(dir, TrashInfo.infoName(f.name))
            val parsed = runCatching { TrashInfo.parse(info.readText(Charsets.UTF_8)) }.getOrNull()
            TrashEntry(
                name = f.name, trashPath = f.absolutePath,
                originalPath = parsed?.first,
                deletedAt = parsed?.second?.takeIf { it > 0 } ?: f.lastModified(),
                isDir = f.isDirectory && !isSymlink(f), size = sizeOf(f),
            )
        }.sortedByDescending { it.deletedAt }
    }

    /** Stellt Einträge am Originalort wieder her. Überschreibt nie: belegter Name wird nummeriert. */
    fun restore(entries: List<TrashEntry>): OpResult {
        val errors = mutableListOf<String>()
        val redo = mutableListOf<UndoEntry>()
        var done = 0
        for (e in entries) {
            val item = File(e.trashPath)
            if (!lexists(item)) { errors += "Nicht mehr vorhanden: ${e.name}"; continue }
            val orig = e.originalPath?.let { File(it) }
            if (orig == null) { errors += "Ursprungsort unbekannt: ${e.name}"; continue }
            val parent = orig.parentFile
            if (parent == null || (!parent.exists() && !parent.mkdirs())) { errors += "Ordner fehlt: ${orig.name}"; continue }
            val target = if (lexists(orig)) File(parent, FileNaming.unique(orig.name) { lexists(File(parent, it)) }) else orig
            if (item.renameTo(target)) {
                done++
                redo += UndoEntry(e.trashPath, target.absolutePath)
                File(item.parentFile, TrashInfo.infoName(item.name)).delete()
            } else errors += "Wiederherstellen fehlgeschlagen: ${e.name}"
        }
        return OpResult(done, 0, errors, redo)
    }

    /** Löscht einzelne Papierkorb-Einträge endgültig (mit ihren .trashinfo). */
    fun purge(entries: List<TrashEntry>): OpResult {
        val errors = mutableListOf<String>()
        var done = 0
        for (e in entries) {
            val item = File(e.trashPath)
            if (deleteTree(item)) {
                done++
                File(item.parentFile, TrashInfo.infoName(item.name)).delete()
            } else errors += "Löschen fehlgeschlagen: ${e.name}"
        }
        return OpResult(done, 0, errors, emptyList())
    }

    /** Leert den Papierkorb endgültig, auch verwaiste .trashinfo. */
    fun emptyTrash(trashDir: String): OpResult {
        val dir = File(trashDir)
        if (dir.name.isEmpty() || isSymlink(dir) || !dir.isDirectory) return OpResult(0, 0, emptyList(), emptyList())
        val errors = mutableListOf<String>()
        var done = 0
        for (f in dir.listFiles() ?: emptyArray()) {
            if (deleteTree(f)) { if (!TrashInfo.isInfoName(f.name)) done++ }
            else errors += "Löschen fehlgeschlagen: ${f.name}"
        }
        return OpResult(done, 0, errors, emptyList())
    }

    /** Endgültig löschen über die [FileSource] (auch Shizuku). */
    fun deletePermanently(source: FileSource, paths: List<String>): OpResult {
        val errors = paths.mapNotNull { p -> source.delete(p)?.let { "${File(p).name}: ${JobErrorText.text(it)}" } }
        return OpResult(paths.size - errors.size, 0, errors, emptyList())
    }

    /** Macht Verschieben/Löschen rückgängig. Existiert der Originalname wieder, wird nummeriert. */
    fun undo(entries: List<UndoEntry>): OpResult {
        val errors = mutableListOf<String>()
        val redo = mutableListOf<UndoEntry>()
        var done = 0
        for (e in entries.asReversed()) {
            val moved = File(e.to)
            val orig = File(e.from)
            if (!lexists(moved)) { errors += "Nicht mehr vorhanden: ${moved.name}"; continue }
            val parent = orig.parentFile
            if (parent == null || (!parent.exists() && !parent.mkdirs())) {
                errors += "Ordner fehlt: ${orig.name}"; continue
            }
            val target = if (lexists(orig)) File(parent, FileNaming.unique(orig.name) { lexists(File(parent, it)) }) else orig
            if (moved.renameTo(target)) {
                done++; redo += UndoEntry(e.to, target.absolutePath)
                File(moved.parentFile, TrashInfo.infoName(moved.name)).delete()
            }
            else errors += "Rückgängig fehlgeschlagen: ${orig.name}"
        }
        return OpResult(done, 0, errors, redo)
    }

    /** Befehlsausführung für Shizuku-Pfade (austauschbar für Tests). */
    private val shizukuExec: (Array<String>) -> Pair<Int, String> = { ShizukuBridge.exec(it) }

    private fun ok(exec: (Array<String>) -> Pair<Int, String>, vararg cmd: String) = exec(arrayOf(*cmd)).first == 0

    /**
     * Wie [paste], aber per Shell (Shizuku). Pfade gehen als einzelne Argumente ohne Shell-Auswertung
     * an cp/mv, daher kein Quoting-Problem. Fortschritt zählt Elemente, nicht Bytes.
     */
    suspend fun pasteShell(
        sources: List<String>,
        destDir: String,
        move: Boolean,
        resolve: suspend (FileConflict) -> ConflictChoice,
        onProgress: (OpProgress) -> Unit = {},
        exec: (Array<String>) -> Pair<Int, String> = shizukuExec,
    ): OpResult {
        val errors = mutableListOf<String>()
        val undo = mutableListOf<UndoEntry>()
        var skipped = 0
        var done = 0
        val dest = destDir.trimEnd('/')
        // Bytes zählen (je Eintrag per du); ist die Größe unbekannt, zählt der Fortschritt Einträge.
        val sizes = LongArray(sources.size)
        for ((i, src) in sources.withIndex()) {
            currentCoroutineContext().ensureActive()
            sizes[i] = shellSize(exec, src)
        }
        val totalBytes = sizes.sum()
        val meter = SpeedMeter()
        var doneBytes = 0L
        fun emit(cur: String, n: Int) {
            val sp = meter.update(doneBytes)
            onProgress(OpProgress(doneBytes, totalBytes, cur, n, sources.size, sp, meter.eta(totalBytes - doneBytes, sp)))
        }
        for ((i, src) in sources.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (i > 0) doneBytes += sizes[i - 1]
            val name = src.trimEnd('/').substringAfterLast('/')
            emit(name, i)
            if (!ok(exec, "test", "-e", src)) { errors += "Nicht gefunden: $name"; continue }
            val isDir = ok(exec, "test", "-d", src)
            if (isDir && FileNaming.isInside(src, dest)) {
                errors += "Ein Ordner kann nicht in sich selbst eingefügt werden: $name"; continue
            }
            var targetName = name
            val same = src.trimEnd('/') == "$dest/$name"
            if (same) {
                if (move) { skipped++; continue }
                targetName = FileNaming.unique(name) { !ok(exec, "test", "!", "-e", "$dest/$it") }
            } else if (ok(exec, "test", "-e", "$dest/$name")) {
                when (resolve(FileConflict(src, "$dest/$name", isDir))) {
                    ConflictChoice.SKIP -> { skipped++; continue }
                    ConflictChoice.RENAME ->
                        targetName = FileNaming.unique(name) { !ok(exec, "test", "!", "-e", "$dest/$it") }
                    ConflictChoice.REPLACE -> if (!ok(exec, "rm", "-rf", "$dest/$name")) {
                        errors += "Ersetzen fehlgeschlagen: $name"; continue
                    }
                }
            }
            val target = "$dest/$targetName"
            val r = if (move) exec(arrayOf("mv", "--", src, target)) else exec(arrayOf("cp", "-a", "--", src, target))
            if (r.first == 0) {
                done++
                if (move) undo += UndoEntry(from = src, to = target)
            } else {
                errors += "$name: ${JobErrorText.text(r.second.take(200))}"
            }
        }
        if (sources.isNotEmpty()) doneBytes += sizes.last()
        emit("", sources.size)
        return OpResult(done, skipped, errors, undo)
    }

    /** Größe in Bytes per `du -sk` (Kilobyte-genau); 0, wenn nicht ermittelbar. */
    private fun shellSize(exec: (Array<String>) -> Pair<Int, String>, path: String): Long {
        val r = exec(arrayOf("du", "-sk", "--", path))
        if (r.first != 0) return 0L
        val kb = r.second.trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull() ?: return 0L
        return kb * 1024L
    }

    /** Papierkorb per Shell (Shizuku): verschiebt nach [trashDir], Rückgängig-Einträge wie bei [trash]. */
    suspend fun trashShell(
        paths: List<String>,
        trashDir: String,
        onProgress: (OpProgress) -> Unit = {},
        exec: (Array<String>) -> Pair<Int, String> = shizukuExec,
    ): OpResult {
        val dir = trashDir.trimEnd('/')
        if (!ok(exec, "mkdir", "-p", dir)) return OpResult(0, 0, listOf("Der Papierkorb konnte nicht angelegt werden, es wurde nichts gelöscht"), emptyList())
        val errors = mutableListOf<String>()
        val undo = mutableListOf<UndoEntry>()
        var done = 0
        for ((i, p) in paths.withIndex()) {
            currentCoroutineContext().ensureActive()
            val name = p.trimEnd('/').substringAfterLast('/')
            onProgress(OpProgress(i.toLong(), paths.size.toLong(), name, i, paths.size))
            if (!ok(exec, "test", "-e", p)) { errors += "Nicht gefunden: $name"; continue }
            if (FileNaming.isInside(dir, p) || FileNaming.isInside(p, dir)) {
                errors += "Der Papierkorb selbst lässt sich nicht löschen: $name"; continue
            }
            val target = "$dir/" + FileNaming.unique(name) { !ok(exec, "test", "!", "-e", "$dir/$it") }
            val r = exec(arrayOf("mv", "--", p, target))
            if (r.first == 0) {
                done++; undo += UndoEntry(p, target)
                // Best effort: .trashinfo per Shell schreiben (Inhalt als Argument, ohne Shell-Auswertung)
                exec(arrayOf("sh", "-c", "printf '%s' \"\$1\" > \"\$2\"", "sh",
                    TrashInfo.format(p, System.currentTimeMillis()), "$dir/" + TrashInfo.infoName(target.substringAfterLast('/'))))
            }
            else errors += "$name: ${JobErrorText.text(r.second.take(200))}"
        }
        return OpResult(done, 0, errors, undo)
    }

    /** Rückgängig für Shell-Verschiebungen (Shizuku). Nummeriert, wenn der Originalname belegt ist. */
    fun undoShell(entries: List<UndoEntry>, exec: (Array<String>) -> Pair<Int, String> = shizukuExec): OpResult {
        val errors = mutableListOf<String>()
        val redo = mutableListOf<UndoEntry>()
        var done = 0
        for (e in entries.asReversed()) {
            val name = e.from.trimEnd('/').substringAfterLast('/')
            if (!ok(exec, "test", "-e", e.to)) { errors += "Nicht mehr vorhanden: $name"; continue }
            val parent = e.from.trimEnd('/').substringBeforeLast('/', "")
            if (parent.isEmpty() || !ok(exec, "mkdir", "-p", parent)) { errors += "Ordner fehlt: $name"; continue }
            val target = if (ok(exec, "test", "-e", e.from)) "$parent/" + FileNaming.unique(name) { !ok(exec, "test", "!", "-e", "$parent/$it") } else e.from
            if (ok(exec, "mv", "--", e.to, target)) { done++; redo += UndoEntry(e.to, target) }
            else errors += "Rückgängig fehlgeschlagen: $name"
        }
        return OpResult(done, 0, errors, redo)
    }

    /**
     * Fügt den Inhalt der [FileClipboard] in [destDir] ein. [shell] = Shizuku-Pfade.
     * Ausschneiden leert die Zwischenablage nach vollständigem Erfolg; Kopieren behält sie.
     */
    suspend fun pasteClipboard(
        destDir: String,
        shell: Boolean,
        resolve: suspend (FileConflict) -> ConflictChoice,
        onProgress: (OpProgress) -> Unit = {},
    ): OpResult {
        val src = FileClipboard.items
        val move = FileClipboard.cut
        val r = if (shell) pasteShell(src, destDir, move, resolve, onProgress)
        else paste(src, destDir, move, resolve, onProgress)
        if (move && r.errors.isEmpty()) FileClipboard.clear()
        return r
    }

    /** Neuer Ordner; [LocalFiles.mkdir] liefert Fehlertext oder null. */
    fun newFolder(parent: String, name: String): String? =
        FileNaming.validate(name)?.let { return it } ?: LocalFiles.mkdir(parent, name)

    /** Neue leere Datei. */
    fun newFile(parent: String, name: String): String? {
        FileNaming.validate(name)?.let { return it }
        val f = File(parent, name.trim())
        if (f.exists()) return "Name existiert schon"
        return try { if (f.createNewFile()) null else "Datei konnte nicht erstellt werden" }
        catch (e: IOException) { "Datei konnte nicht erstellt werden" }
    }

    fun rename(path: String, newName: String): String? =
        FileNaming.validate(newName)?.let { return it } ?: LocalFiles.rename(path, newName)
}
