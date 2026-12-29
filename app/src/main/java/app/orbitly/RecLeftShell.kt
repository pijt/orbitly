package app.orbitly

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * Zerlegt eine Ausgabe, in der jeder Pfad mit einem NUL-Byte endet; so stören Zeilenumbrüche und Sonderzeichen in Namen nicht.
 * Ein unvollständiger letzter Pfad wird nie gemeldet. [onPath] darf eine Ausnahme werfen, um das Lesen zu beenden.
 */
class RecLeftPathSplitter(private val onPath: (String) -> Unit) : OutputStream() {
    private val part = ByteArrayOutputStream()
    private var tooLong = false

    /** Pfade, die zu lang oder kein gültiges UTF-8 sind; sie ließen sich nicht sicher wieder ansprechen. */
    var dropped = 0
        private set

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        var from = off
        for (i in off until off + len) {
            if (b[i].toInt() != 0) continue
            append(b, from, i - from)
            from = i + 1
            finish()
        }
        append(b, from, off + len - from)
    }

    private fun append(b: ByteArray, off: Int, len: Int) {
        if (tooLong || part.size() + len > MAX_PATH) { tooLong = true; part.reset() } else part.write(b, off, len)
    }

    private fun finish() {
        val bytes = part.toByteArray()
        val bad = tooLong
        part.reset()
        tooLong = false
        if (bytes.isEmpty() && !bad) return
        val path = if (bad) null else try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            null
        }
        if (path == null) dropped++ else onPath(path)
    }

    private companion object { const val MAX_PATH = 8192 }
}

/** Sammelt höchstens [max] Bytes und beendet das Lesen dann mit [RecLeftEnough]. */
class RecLeftHead(private val max: Int) : OutputStream() {
    private val data = ByteArrayOutputStream()
    val bytes: ByteArray get() = data.toByteArray()

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        data.write(b, off, minOf(len, max - data.size()))
        if (data.size() >= max) throw RecLeftEnough()
    }
}

/** Genug gelesen; kein Fehler. */
class RecLeftEnough : IOException()

/** Befehle und Auswertung der Suche über Shizuku. Nur lesende Befehle, Pfade immer als eigenes Argument. Reine Logik. */
object RecLeftShell {
    /** In diesen Ordnern bringt Shizuku etwas; alles andere sieht die normale Suche. */
    fun bases(volumeRoot: String): List<String> = listOf("data", "media").map { volumeRoot.trimEnd('/') + "/Android/$it" }

    /** Alle gewöhnlichen Dateien unter [base]; `find` folgt dabei keinen Verknüpfungen. */
    fun listCommand(base: String): Array<String> = arrayOf("find", base, "-maxdepth", "30", "-type", "f", "-print0")

    /** Gibt von [paths] diejenigen aus, die es gibt. */
    fun existingCommand(paths: List<String>): Array<String> =
        (listOf("find") + paths + listOf("-maxdepth", "0", "-print0")).toTypedArray()

    /** Größe und Änderungszeit, je Pfad eine Zeile ohne Namen, in derselben Reihenfolge. */
    fun statCommand(paths: List<String>): Array<String> = (listOf("stat", "-c", "%s %Y") + paths).toTypedArray()

    /** Größe in Byte und Zeit in Millisekunden; null, wenn nicht genau [count] gültige Zeilen kamen (Zuordnung unsicher). */
    fun parseStat(output: String, count: Int): List<Pair<Long, Long>>? {
        val lines = output.lines().filter { it.isNotBlank() }
        if (lines.size != count) return null
        return lines.map { line ->
            val p = line.trim().split(' ')
            val size = p.getOrNull(0)?.toLongOrNull()?.takeIf { it >= 0 }
            val seconds = p.getOrNull(1)?.toLongOrNull()?.takeIf { it in -MAX_SECONDS..MAX_SECONDS }
            if (p.size != 2 || size == null || seconds == null) return null
            size to seconds * 1000
        }
    }

    private const val MAX_SECONDS = 253_402_300_799L

    /**
     * Ordnet einen Pfad unter [base] nach denselben Regeln ein wie [RecLeftWalk]; null, wenn dort kein Rest liegt. Größe und Zeit fehlen
     * noch. Sammeldateien (`.thumbdata…`) bleiben außen vor: Sie liegen nur im gemeinsamen Bilderordner.
     */
    fun classify(volumeRoot: String, base: String, path: String): RecLeftEntry? {
        if (!path.startsWith("$base/")) return null
        val parts = path.removePrefix("$base/").split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        var trashRoot: String? = null
        var thumbs = false
        var dir = base
        for (part in parts.dropLast(1)) {
            dir += "/$part"
            when (RecLeftLogic.dirKind(part)) {
                RecLeftDirKind.TRASH -> if (trashRoot == null) trashRoot = dir
                RecLeftDirKind.THUMBNAILS -> if (trashRoot != null) return null else thumbs = true
                RecLeftDirKind.NORMAL -> Unit
            }
        }
        val name = parts.last()
        val place = when {
            RecLeftLogic.parseTrashed(name) != null -> RecLeftPlace.SYSTEM_TRASHED
            trashRoot != null ->
                if (RecLeftLogic.isTrashBookkeeping(name, trashRoot.substringAfterLast('/'))) return null else RecLeftPlace.TRASH_FOLDER
            RecLeftLogic.isThumbData(name) -> return null
            thumbs -> RecLeftPlace.THUMBNAIL
            else -> return null
        }
        return RecLeftEntry(place, volumeRoot.trimEnd('/'), path, name, size = 0, modifiedAt = 0, trashRoot = trashRoot, viaShell = true)
    }

    fun isInfoFile(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return name.endsWith(".trashinfo", ignoreCase = true) || name.startsWith("\$I", ignoreCase = true)
    }
}
