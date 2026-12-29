package app.orbitly

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.io.StringWriter
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.FileTime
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

/** Namen für Zwischendateien neben dem Ziel. Reine Logik. */
object FopSide {
    /** Längste Namen, die Android-Dateisysteme annehmen (Bytes, nicht Zeichen). */
    private const val MAX_BYTES = 255

    /** Platz für eine Nummer wie " (12)". */
    private const val NUMBER_ROOM = 8

    const val NEW = ".neu"
    const val OLD = ".ersetzt"
    const val PART = ".part"

    /** Kürzt [name] auf [maxBytes] Bytes; die Endung bleibt, wenn sie kurz ist. */
    fun fit(name: String, maxBytes: Int): String {
        if (name.toByteArray().size <= maxBytes) return name
        val dot = name.lastIndexOf('.')
        val ext = if (dot > 0 && name.substring(dot).toByteArray().size <= 16) name.substring(dot) else ""
        var base = name.removeSuffix(ext)
        while (base.isNotEmpty() && (base + ext).toByteArray().size > maxBytes) {
            base = base.dropLast(if (base.last().isLowSurrogate()) 2 else 1)
        }
        return base + ext
    }

    /** Freier, versteckter Name neben [name], z. B. ".a.txt.neu". Überschreibt nie etwas Vorhandenes. */
    fun name(name: String, suffix: String, taken: (String) -> Boolean): String =
        FileNaming.unique("." + fit(name, MAX_BYTES - 1 - suffix.length - NUMBER_ROOM) + suffix, taken)

    fun file(target: File, suffix: String): File =
        File(target.parentFile, name(target.name, suffix) { lexists(File(target.parentFile, it)) })

    /** Name im Papierkorb: so kurz, dass auch die zugehörige .trashinfo noch angelegt werden kann. */
    fun trashName(name: String, taken: (String) -> Boolean): String =
        FileNaming.unique(fit(name, MAX_BYTES - TrashInfo.infoName("").length - NUMBER_ROOM), taken)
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
        val realDest = File(destDir).canonicalPath
        val made = HashSet<String>()
        for (src in sources) {
            currentCoroutineContext().ensureActive()
            val from = File(src)
            if (!lexists(from)) { errors += "Nicht gefunden: ${from.name}"; continue }
            val realFrom = realPath(from)
            if (from.isDirectory && !isSymlink(from) && FileNaming.isInside(realFrom, realDest)) {
                errors += "Ein Ordner kann nicht in sich selbst eingefügt werden: ${from.name}"; continue
            }
            var target = File(destDir, from.name)
            var replace = false
            val free = { File(destDir, FileNaming.unique(from.name) { lexists(File(destDir, it)) }) }
            if (realPath(target) == realFrom) {
                if (move) { skipped++; continue }
                target = free()
            } else if (target.path in made) {
                target = free() // gleicher Name aus einem anderen Ordner: das eben Eingefügte nie ersetzen
            } else if (lexists(target)) {
                when (resolve(FileConflict(src, target.absolutePath, from.isDirectory))) {
                    ConflictChoice.SKIP -> { skipped++; state.skipBytes(sizeOf(from)); continue }
                    ConflictChoice.RENAME -> target = free()
                    ConflictChoice.REPLACE -> {
                        if (FileNaming.isInside(realPath(target), realFrom)) {
                            errors += "${from.name}: $REPLACE_PARENT"; continue
                        }
                        replace = true
                    }
                }
            }
            try {
                state.current = from.name
                place(from, target, replace, move, state)
                made += target.path
                done++
                if (move) undo += UndoEntry(from = src, to = target.absolutePath)
                state.itemDone()
            } catch (e: SourceLeftoverException) {
                made += target.path // Ziel ist vollständig; Original teils noch da. Ziel behalten.
                errors += "${from.name}: ${e.message}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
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

    private const val REPLACE_PARENT = "Liegt selbst in dem Ordner, der ersetzt würde. Es wurde nichts geändert."

    /** Pfad mit aufgelösten Links im Ordner; der Eintrag selbst wird nicht aufgelöst. */
    private fun realPath(f: File): String {
        val a = f.absoluteFile
        val parent = a.parentFile ?: return a.path
        return File(parent.canonicalFile, a.name).path
    }

    /**
     * Bringt [from] nach [target]. Bei [replace] entsteht das Neue erst vollständig neben dem Ziel, dann wird getauscht.
     * Beim Verschieben verschwindet die Quelle erst, wenn das Ziel vollständig ist. Nach einem Fehler oder Abbruch
     * sind Quelle und bisheriges Ziel unverändert.
     */
    private suspend fun place(from: File, target: File, replace: Boolean, move: Boolean, st: Counter) {
        val stage = if (replace) FopSide.file(target, FopSide.NEW) else target
        if (lexists(stage)) throw IOException("Name existiert schon")
        if (move) {
            val size = sizeOf(from)
            if (from.renameTo(stage)) {
                if (replace) try {
                    swapIn(stage, target)
                } catch (e: IOException) {
                    if (!stage.renameTo(from)) throw IOException("${e.message} Die zu verschiebende Datei liegt jetzt als „${stage.name}“ im Zielordner.")
                    throw e
                }
                st.add(size)
                return
            }
        }
        val seen = if (move) HashMap<String, Stamp>() else null
        try {
            copyTree(from, stage, st, seen)
            if (replace) swapIn(stage, target)
        } catch (e: Throwable) {
            // Eine einzelne Datei räumt copyTree selbst auf; hier nur, was sicher von diesem Vorgang stammt.
            if (replace || from.isDirectory) deleteTree(stage)
            throw e
        }
        if (seen != null && !deleteCopied(from, seen)) {
            throw SourceLeftoverException("Kopiert, aber das Original ließ sich nicht vollständig löschen und ist noch da")
        }
    }

    /** Tauscht das fertige [stage] gegen [target]; scheitert das, liegt das Bisherige wieder an seinem Platz. */
    private fun swapIn(stage: File, target: File) {
        val backup = FopSide.file(target, FopSide.OLD)
        if (!target.renameTo(backup)) throw IOException("Das Vorhandene lässt sich nicht ersetzen und bleibt unverändert.")
        if (!stage.renameTo(target)) {
            if (!backup.renameTo(target)) throw IOException("Ersetzen fehlgeschlagen. Das Bisherige liegt jetzt als „${backup.name}“ im selben Ordner.")
            throw IOException("Ersetzen fehlgeschlagen. Das Vorhandene bleibt unverändert.")
        }
        deleteTree(backup)
    }

    /** Stand einer Datei beim Kopieren; Ordner und Links haben keinen. */
    private data class Stamp(val length: Long, val modified: Long)

    private val NO_STAMP = Stamp(-1L, -1L)

    private fun isTreeLink(f: File): Boolean = isSymlink(f) && (f.isDirectory || !f.exists())

    private fun stampOf(f: File): Stamp = if (f.isDirectory || isTreeLink(f)) NO_STAMP else Stamp(f.length(), f.lastModified())

    /** Löscht nur, was laut [seen] kopiert wurde und seitdem unverändert ist. false, wenn etwas übrig bleibt. */
    private fun deleteCopied(f: File, seen: Map<String, Stamp>): Boolean {
        if (seen[f.path] != stampOf(f)) return false
        var ok = true
        if (f.isDirectory && !isSymlink(f)) f.listFiles()?.forEach { if (!deleteCopied(it, seen)) ok = false }
        return ok && f.delete()
    }

    /** [seen] (nur beim Verschieben) merkt sich, was kopiert wurde; dann wird auch bis auf den Datenträger geschrieben. */
    private suspend fun copyTree(from: File, to: File, st: Counter, seen: MutableMap<String, Stamp>? = null) {
        val stamp = stampOf(from)
        if (isTreeLink(from)) {
            // Verzeichnis-Link (oder kaputter Link): Link selbst nachbilden, nicht hineinsteigen.
            try {
                Files.createSymbolicLink(to.toPath(), Files.readSymbolicLink(from.toPath()))
            } catch (e: Exception) {
                throw IOException("Die Verknüpfung „${from.name}“ lässt sich hier nicht anlegen")
            }
            seen?.put(from.path, stamp)
            return
        }
        if (from.isDirectory) {
            if (!to.exists() && !to.mkdirs()) throw IOException("Der Ordner konnte nicht angelegt werden")
            for (c in from.listFiles() ?: throw IOException("Ordner nicht lesbar")) {
                copyTree(c, File(to, c.name), st, seen)
            }
            seen?.put(from.path, stamp)
            return
        }
        val tmp = FopSide.file(to, FopSide.PART)
        try {
            var written = 0L
            from.inputStream().use { i ->
                tmp.outputStream().use { o ->
                    val buf = ByteArray(BUF)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = i.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        written += n
                        st.add(n.toLong())
                    }
                    if (seen != null) o.fd.sync()
                }
            }
            if (tmp.length() != written) throw IOException("Die Kopie war unvollständig, das Original bleibt erhalten")
            // Speicher ohne Unterschied zwischen Groß- und Kleinschreibung: „A.txt“ darf „a.txt“ nicht überschreiben.
            if (lexists(to)) throw IOException("„${to.name}“ gibt es im Ziel schon (Groß- und Kleinschreibung zählt dort nicht)")
            if (!tmp.renameTo(to)) throw IOException("Im Zielordner lässt sich nicht speichern")
            to.setLastModified(from.lastModified())
            seen?.put(from.path, stamp)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /** Zurückverschieben, auch auf einen anderen Speicher. null bei Erfolg, sonst Fehlertext. Nicht auf dem Hauptthread. */
    private fun moveBack(from: File, target: File): String? = try {
        runBlocking { place(from, target, replace = false, move = true, st = Counter(0L, 1) {}) }
        null
    } catch (e: Exception) {
        if (e is SourceLeftoverException) e.message else JobErrorText.describe(e)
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
            val target = File(dir, FopSide.trashName(from.name) { lexists(File(dir, it)) })
            try {
                st.current = from.name
                place(from, target, replace = false, move = true, st = st)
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
                deletedAt = parsed?.second?.takeIf { it > 0 } ?: movedAt(f),
                isDir = f.isDirectory && !isSymlink(f), size = sizeOf(f),
            )
        }.sortedByDescending { it.deletedAt }
    }

    /**
     * Ersatz für ein unbekanntes Löschdatum: wann der Eintrag zuletzt verschoben wurde. Das Änderungsdatum des Inhalts
     * taugt nicht: Eine alte Datei gälte sofort als abgelaufen und würde endgültig gelöscht.
     */
    private fun movedAt(f: File): Long = try {
        (Files.getAttribute(f.toPath(), "unix:ctime", LinkOption.NOFOLLOW_LINKS) as FileTime).toMillis()
    } catch (e: Exception) {
        System.currentTimeMillis()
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
            val problem = moveBack(item, target)
            if (problem == null) {
                done++
                redo += UndoEntry(e.trashPath, target.absolutePath)
                File(item.parentFile, TrashInfo.infoName(item.name)).delete()
            } else errors += "Wiederherstellen fehlgeschlagen: ${e.name}. $problem"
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
        val (infos, items) = (dir.listFiles() ?: emptyArray()).partition { TrashInfo.isInfoName(it.name) }
        val kept = HashSet<String>()
        for (f in items) {
            if (deleteTree(f)) done++
            else { errors += "Löschen fehlgeschlagen: ${f.name}"; kept += TrashInfo.infoName(f.name) }
        }
        // Was liegen bleibt, behält seine Angaben zum Ursprungsort.
        for (f in infos) if (f.name !in kept) deleteTree(f)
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
            val problem = moveBack(moved, target)
            if (problem == null) {
                done++; redo += UndoEntry(e.to, target.absolutePath)
                File(moved.parentFile, TrashInfo.infoName(moved.name)).delete()
            }
            else errors += "Rückgängig fehlgeschlagen: ${orig.name}. $problem"
        }
        return OpResult(done, 0, errors, redo)
    }

    /** Befehlsausführung für Shizuku-Pfade (austauschbar für Tests). */
    private val shizukuExec: (Array<String>) -> Pair<Int, String> = { ShizukuBridge.exec(it) }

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
        val sh = FopShell(exec)
        val made = HashSet<String>()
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
            try {
                if (!sh.exists(src)) { errors += "Nicht gefunden: $name"; continue }
                val isDir = sh.ok("test", "-d", src)
                val realFrom = sh.real(src)
                if (isDir && FileNaming.isInside(realFrom, sh.real("$dest/x").substringBeforeLast('/'))) {
                    errors += "Ein Ordner kann nicht in sich selbst eingefügt werden: $name"; continue
                }
                var target = "$dest/$name"
                var replace = false
                val free = { "$dest/" + FileNaming.unique(name) { sh.exists("$dest/$it") } }
                if (sh.real(target) == realFrom) {
                    if (move) { skipped++; continue }
                    target = free()
                } else if (target in made) {
                    target = free() // gleicher Name aus einem anderen Ordner: das eben Eingefügte nie ersetzen
                } else if (sh.exists(target)) {
                    when (resolve(FileConflict(src, target, isDir))) {
                        ConflictChoice.SKIP -> { skipped++; continue }
                        ConflictChoice.RENAME -> target = free()
                        ConflictChoice.REPLACE -> {
                            if (FileNaming.isInside(sh.real(target), realFrom)) { errors += "$name: $REPLACE_PARENT"; continue }
                            replace = true
                        }
                    }
                }
                made += target
                when {
                    replace -> sh.replace(src, target, move)
                    move -> sh.moveTo(src, target)
                    else -> sh.copyTo(src, target, verify = false)
                }
                done++
                if (move) undo += UndoEntry(from = src, to = target)
            } catch (e: IOException) {
                errors += "$name: ${JobErrorText.describe(e)}"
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
        val sh = FopShell(exec)
        if (!sh.ok("mkdir", "-p", dir)) return OpResult(0, 0, listOf("Der Papierkorb konnte nicht angelegt werden, es wurde nichts gelöscht"), emptyList())
        val errors = mutableListOf<String>()
        val undo = mutableListOf<UndoEntry>()
        var done = 0
        for ((i, p) in paths.withIndex()) {
            currentCoroutineContext().ensureActive()
            val name = p.trimEnd('/').substringAfterLast('/')
            onProgress(OpProgress(i.toLong(), paths.size.toLong(), name, i, paths.size))
            try {
                if (!sh.exists(p)) { errors += "Nicht gefunden: $name"; continue }
                if (FileNaming.isInside(dir, p) || FileNaming.isInside(p, dir)) {
                    errors += "Der Papierkorb selbst lässt sich nicht löschen: $name"; continue
                }
                val entry = FopSide.trashName(name) { sh.exists("$dir/$it") }
                // Best effort: .trashinfo per Shell schreiben (Inhalt als Argument, ohne Shell-Auswertung)
                fun info() = exec(arrayOf("sh", "-c", "printf '%s' \"\$1\" > \"\$2\"", "sh",
                    TrashInfo.format(p, System.currentTimeMillis()), "$dir/" + TrashInfo.infoName(entry)))
                try {
                    sh.moveTo(p, "$dir/$entry")
                } catch (e: SourceLeftoverException) {
                    info()
                    throw e
                }
                done++; undo += UndoEntry(p, "$dir/$entry")
                info()
            } catch (e: IOException) {
                errors += "$name: ${JobErrorText.describe(e)}"
            }
        }
        return OpResult(done, 0, errors, undo)
    }

    /** Rückgängig für Shell-Verschiebungen (Shizuku). Nummeriert, wenn der Originalname belegt ist. */
    fun undoShell(entries: List<UndoEntry>, exec: (Array<String>) -> Pair<Int, String> = shizukuExec): OpResult {
        val errors = mutableListOf<String>()
        val redo = mutableListOf<UndoEntry>()
        var done = 0
        val sh = FopShell(exec)
        for (e in entries.asReversed()) {
            val name = e.from.trimEnd('/').substringAfterLast('/')
            try {
                if (!sh.exists(e.to)) { errors += "Nicht mehr vorhanden: $name"; continue }
                val parent = e.from.trimEnd('/').substringBeforeLast('/', "")
                if (parent.isEmpty() || !sh.ok("mkdir", "-p", parent)) { errors += "Ordner fehlt: $name"; continue }
                val target = "$parent/" + FileNaming.unique(name) { sh.exists("$parent/$it") }
                sh.moveTo(e.to, target)
                done++; redo += UndoEntry(e.to, target)
            } catch (x: IOException) {
                errors += "Rückgängig fehlgeschlagen: $name. ${JobErrorText.describe(x)}"
            }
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

/** Welcher Einhängepunkt gehört zu einem Pfad? Reine Logik über den Text von /proc/self/mountinfo. */
internal object FopMounts {
    private val octal = Regex("\\\\([0-7]{3})")

    fun points(mountinfo: String): List<String> = mountinfo.lines().mapNotNull { l ->
        l.split(' ').getOrNull(4)?.takeIf { it.startsWith("/") }
            ?.let { p -> octal.replace(p) { it.groupValues[1].toInt(8).toChar().toString() } }
    }

    fun of(points: List<String>, path: String): String? =
        points.filter { it == "/" || FileNaming.isInside(it, path) }.maxByOrNull { it.length }
}

/**
 * Sichere Bausteine für Shell-Dateioperationen (Shizuku). Jeder Pfad ist ein eigenes Argument, nie Teil eines Befehlstexts.
 * Fehler kommen als [IOException] mit verständlichem Text; danach sind Quelle und bisheriges Ziel erhalten.
 */
internal class FopShell(private val exec: (Array<String>) -> Pair<Int, String>) {
    private val parents = HashMap<String, String>()
    private val mounts: List<String> by lazy {
        val r = exec(arrayOf("cat", "/proc/self/mountinfo"))
        if (r.first == 0) FopMounts.points(r.second) else emptyList()
    }

    fun ok(vararg cmd: String): Boolean = exec(arrayOf(*cmd)).first == 0

    private fun run(vararg cmd: String) {
        val r = exec(arrayOf(*cmd))
        if (r.first != 0) throw IOException(JobErrorText.shell(r.second))
    }

    /** Auch kaputte Links zählen. Antwortet die Shell nicht, ist das ein Fehler und kein „gibt es nicht“. */
    fun exists(path: String): Boolean {
        for (flag in arrayOf("-e", "-L")) {
            when (exec(arrayOf("test", flag, path)).first) {
                0 -> return true
                1 -> Unit
                else -> throw IOException("Shizuku antwortet nicht. Bitte prüfen, ob es noch läuft.")
            }
        }
        return false
    }

    /** Pfad mit aufgelösten Links im Ordner (z. B. /sdcard); der Eintrag selbst wird nicht aufgelöst. */
    fun real(path: String): String {
        val p = path.trimEnd('/')
        val parent = p.substringBeforeLast('/').ifEmpty { "/" }
        val dir = parents.getOrPut(parent) {
            val r = exec(arrayOf("readlink", "-f", parent))
            r.second.removeSuffix("\n").takeIf { r.first == 0 && it.startsWith("/") } ?: parent
        }
        return dir.trimEnd('/') + "/" + p.substringAfterLast('/')
    }

    /** Nur dann ist „mv“ ein reines Umbenennen; sonst kopiert es und löscht dabei Stück für Stück die Quelle. */
    private fun sameMount(a: String, b: String): Boolean {
        val m = FopMounts.of(mounts, real(a).substringBeforeLast('/').ifEmpty { "/" })
        return m != null && m == FopMounts.of(mounts, real(b).substringBeforeLast('/').ifEmpty { "/" })
    }

    /** Fingerabdruck aus allen Namen und Dateigrößen; null, wenn nicht ermittelbar. */
    private fun fingerprint(path: String): String? {
        val r = exec(arrayOf("sh", "-c", FINGERPRINT, "sh", path))
        return r.second.trim().takeIf { r.first == 0 && it.isNotEmpty() }
    }

    /** Kopiert nach [to] (noch frei). Halbes wird entfernt. [verify] vergleicht danach Namen und Größen. */
    fun copyTo(src: String, to: String, verify: Boolean) {
        try {
            run("cp", "-a", "--", src, to)
            if (verify) {
                val copy = fingerprint(to)
                if (copy == null || copy != fingerprint(src)) throw IOException("Die Kopie war unvollständig, das Original bleibt erhalten")
            }
        } catch (e: IOException) {
            exec(arrayOf("rm", "-rf", to))
            throw e
        }
    }

    private fun dropSource(src: String) {
        exec(arrayOf("sync"))
        if (!ok("rm", "-rf", src)) throw SourceLeftoverException("Kopiert, aber das Original ließ sich nicht vollständig löschen und ist noch da")
    }

    /** Verschiebt nach [to] (noch frei). Über Speichergrenzen: kopieren, prüfen, erst dann die Quelle löschen. */
    fun moveTo(src: String, to: String) {
        if (sameMount(src, to)) { run("mv", "--", src, to); return }
        copyTo(src, to, verify = true)
        dropSource(src)
    }

    /** Ersetzt [target]: Neues vollständig daneben anlegen, prüfen, tauschen. Bei Fehlern bleibt alles, wie es war. */
    fun replace(src: String, target: String, move: Boolean) {
        val dir = target.substringBeforeLast('/')
        val name = target.substringAfterLast('/')
        val stage = "$dir/" + FopSide.name(name, FopSide.NEW) { exists("$dir/$it") }
        val backup = "$dir/" + FopSide.name(name, FopSide.OLD) { exists("$dir/$it") }
        val direct = move && sameMount(src, target)
        if (direct) run("mv", "--", src, stage) else copyTo(src, stage, verify = true)
        try {
            swap(stage, target, backup)
        } catch (e: IOException) {
            if (!direct) exec(arrayOf("rm", "-rf", stage))
            else if (!ok("mv", "--", stage, src)) throw IOException("${e.message} Die zu verschiebende Datei liegt jetzt als „${stage.substringAfterLast('/')}“ im Zielordner.")
            throw e
        }
        exec(arrayOf("rm", "-rf", backup))
        if (move && !direct) dropSource(src)
    }

    private fun swap(stage: String, target: String, backup: String) {
        if (!ok("mv", "--", target, backup)) throw IOException("Das Vorhandene lässt sich nicht ersetzen und bleibt unverändert.")
        if (!ok("mv", "--", stage, target)) {
            if (!ok("mv", "--", backup, target)) throw IOException("Ersetzen fehlgeschlagen. Das Bisherige liegt jetzt als „${backup.substringAfterLast('/')}“ im selben Ordner.")
            throw IOException("Ersetzen fehlgeschlagen. Das Vorhandene bleibt unverändert.")
        }
    }

    private companion object {
        /** Scheitert ein Teilschritt, steht der Pfad im Ergebnis: Quelle und Kopie gelten dann nie als gleich. */
        const val FINGERPRINT = "if [ -d \"\$1\" ] && [ ! -L \"\$1\" ]; then " +
            "{ cd \"\$1\" && find . -type f -exec stat -c '%s %n' {} + && find . ! -type f || echo \"Fehler \$1\"; } | sort | cksum; " +
            "else stat -c '%s' \"\$1\"; fi"
    }
}
