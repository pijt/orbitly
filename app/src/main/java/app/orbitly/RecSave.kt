package app.orbitly

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption

data class RecSaveProblem(val name: String, val reason: String)

/** Ergebnis des Speicherns. [abortReason] ist gesetzt, wenn vorzeitig Schluss war; [notTried] zählt den Rest. */
data class RecSaveReport(
    val folder: String,
    val saved: Int,
    val incomplete: List<RecSaveProblem>,
    val failed: List<RecSaveProblem>,
    val notTried: Int = 0,
    val abortReason: String? = null,
) {
    /** Ohne Dateinamen, geeignet für die Benachrichtigung. */
    val summary: String
        get() = "$saved gerettet, ${incomplete.size} unvollständig, ${failed.size} fehlgeschlagen" +
            if (notTried > 0) ", $notTried nicht mehr versucht" else ""
}

/** Liest die Abschnitte eines Fundes der Reihe nach (für Vorschauen), höchstens [maxBytes]. */
class RecExtentStream(
    private val source: RecBlockSource,
    private val extents: List<RecExtent>,
    maxBytes: Long,
) : InputStream() {
    private var left = maxBytes
    private var index = 0
    private var pos = 0L

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) == 1) one[0].toInt() and 0xFF else -1
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (left > 0 && index < extents.size) {
            val e = extents[index]
            if (e.offset < 0 || e.length < 0 || e.offset > Long.MAX_VALUE - e.length) return -1
            if (pos >= e.length) {
                index++
                pos = 0
                continue
            }
            val n = source.read(e.offset + pos, b, off, minOf(len.toLong(), e.length - pos, left).toInt())
            if (n <= 0) return -1
            pos += n
            left -= n
            return n
        }
        return -1
    }
}

/**
 * Kopiert Funde in den Zielordner. Liest nur von der Quelle ([RecBlockSource] kennt kein Schreiben).
 * Jede Datei entsteht als Teildatei und bekommt erst am Ende ihren Namen; Vorhandenes wird nie überschrieben.
 */
class RecSaver(
    private val source: RecBlockSource?,
    private val openExisting: (RecLocation) -> InputStream?,
    /** Liest eine Datei, die nur über Shizuku erreichbar ist, in den Strom (Vertrag von RecShell.copyTo). */
    private val copyShell: (String, OutputStream, () -> Boolean) -> Long = { _, _, _ -> throw IOException("kein Shizuku") },
    private val isCancelled: () -> Boolean = { false },
    private val isSourceLost: () -> Boolean = { false },
    private val freeBytes: (File) -> Long = { it.usableSpace },
) {
    private class WriteFailed(cause: IOException) : IOException(cause.message, cause)
    private class SourceLost : IOException()
    private class Cancelled : IOException()

    private class Copied(var good: Long = 0, var written: Long = 0, var gaps: Boolean = false)

    /** Entstehende Datei: endgültiger Name mit Nummer [number] (1 = ohne Nummer). */
    private class Part(val file: File, val number: Int)

    private var reported = 0L
    private var unchecked = 0L
    private var target = File("")

    /** Je Name die zuletzt vergebene Nummer: Tausende gleichnamige Funde sollen nicht jedes Mal von vorn zählen. */
    private val numbers = HashMap<String, Int>()

    /** [progress]: geschriebene Bytes, alle Bytes, fertige Dateien. */
    fun save(items: List<RecEntry>, dir: File, progress: (Long, Long, Int) -> Unit = { _, _, _ -> }): RecSaveReport {
        val total = RecSpace.needed(items.map { it.found.sizeBytes })
        var saved = 0
        val incomplete = ArrayList<RecSaveProblem>()
        val failed = ArrayList<RecSaveProblem>()
        var tried = 0
        var abort: String? = null
        reported = 0L
        unchecked = 0L
        target = dir
        numbers.clear()
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            return RecSaveReport(dir.path, 0, incomplete, failed, items.size, NO_FOLDER)
        }
        for (entry in items) {
            if (isCancelled()) { abort = CANCELLED; break }
            if (isSourceLost()) { abort = LOST; break }
            val name = RecNames.of(entry)
            try {
                val problem = saveOne(entry, name, dir) { n ->
                    reported += n
                    progress(reported, total, tried)
                }
                if (problem == null) saved++ else incomplete += RecSaveProblem(name, problem)
            } catch (e: Cancelled) {
                abort = CANCELLED
                break
            } catch (e: SourceLost) {
                abort = LOST
                break
            } catch (e: WriteFailed) {
                val full = isFull(e, dir)
                if (full || !dir.isDirectory) {
                    failed += RecSaveProblem(name, if (full) "Der Speicher ist voll." else "Der Zielordner ist nicht mehr erreichbar.")
                    tried++
                    abort = if (full) FULL else NO_FOLDER
                    break
                }
                failed += RecSaveProblem(name, "Die Datei ließ sich im Zielordner nicht anlegen oder schreiben.")
            } catch (e: IOException) {
                failed += RecSaveProblem(name, "Die Daten sind nicht mehr lesbar.")
            } catch (e: SecurityException) {
                failed += RecSaveProblem(name, "Android erlaubt keinen Zugriff auf diese Datei.")
            }
            tried++
            progress(reported, total, tried)
        }
        return RecSaveReport(dir.path, saved, incomplete, failed, items.size - tried, abort)
    }

    /** null = vollständig, sonst der Grund, warum die Datei nur teilweise gerettet ist. */
    private fun saveOne(entry: RecEntry, name: String, dir: File, onBytes: (Long) -> Unit): String? {
        val created = createPart(dir, name)
        val part = created.file
        try {
            val copied = Copied()
            val out = try { FileOutputStream(part) } catch (e: IOException) { throw WriteFailed(e) }
            out.use { o ->
                when (val loc = entry.found.location) {
                    is RecLocation.Extents -> copyExtents(entry.found, loc.list, o, copied, onBytes)
                    is RecLocation.ShellPath -> copyViaShell(entry.found, loc.path, o, copied, onBytes)
                    is RecLocation.ContentUri, is RecLocation.FilePath -> copyExisting(entry.found, loc, o, copied, onBytes)
                }
                try { o.fd.sync() } catch (e: IOException) { throw WriteFailed(e) }
            }
            if (copied.good == 0L) throw IOException("nichts lesbar")
            entry.found.modifiedAt?.takeIf { it > 0 }?.let { part.setLastModified(it) }
            publish(created, dir, name)
            return when {
                copied.gaps -> "Teile waren nicht lesbar oder fehlen."
                entry.found.quality == RecQuality.PARTIAL -> "Gespeichert, aber vermutlich beschädigt."
                else -> null
            }
        } finally {
            // Nach dem Umbenennen gibt es die Teildatei nicht mehr; sonst wird hier aufgeräumt.
            if (part.exists()) part.delete()
        }
    }

    /** Auch eine Verknüpfung ins Leere belegt ihren Namen. */
    private fun taken(file: File): Boolean = Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun numbered(name: String, n: Int): String = if (n == 1) name else FileNaming.numbered(name, n)

    private fun createPart(dir: File, name: String): Part {
        try {
            var n = numbers[name] ?: 1
            var refused = 0
            while (true) {
                if (isCancelled()) throw Cancelled()
                val free = numbered(name, n)
                val part = File(dir, free + PART)
                if (!taken(File(dir, free)) && !taken(part)) {
                    if (part.createNewFile()) {
                        numbers[name] = n
                        return Part(part, n)
                    }
                    if (++refused >= MAX_REFUSED) throw IOException("kein freier Name")
                }
                n++
            }
        } catch (e: Cancelled) {
            throw e
        } catch (e: IOException) {
            throw WriteFailed(e)
        } catch (e: IllegalArgumentException) {
            // Name, den das Zielsystem nicht darstellen kann: nur diese Datei scheitert, nicht das ganze Speichern.
            throw WriteFailed(IOException(e))
        }
    }

    /** Benennt um, ohne je eine vorhandene Datei zu ersetzen. */
    private fun publish(part: Part, dir: File, name: String) {
        var n = part.number
        while (true) {
            if (isCancelled()) throw Cancelled()
            try {
                Files.move(part.file.toPath(), File(dir, numbered(name, n)).toPath())
                numbers[name] = n
                return
            } catch (e: FileAlreadyExistsException) {
                n++
            } catch (e: IOException) {
                throw WriteFailed(e)
            }
        }
    }

    private fun copyExisting(f: RecFound, loc: RecLocation, out: OutputStream, c: Copied, onBytes: (Long) -> Unit) {
        val input = openExisting(loc) ?: throw IOException("nicht vorhanden")
        val buf = ByteArray(CHUNK)
        input.use {
            while (true) {
                if (isCancelled()) throw Cancelled()
                val n = try {
                    it.read(buf)
                } catch (e: IOException) {
                    c.gaps = true
                    -1
                }
                if (n < 0) break
                write(out, buf, n)
                c.good += n
                c.written += n
                onBytes(n.toLong())
            }
        }
        if (f.sizeBytes > 0 && c.written < f.sizeBytes) c.gaps = true
    }

    private fun copyViaShell(f: RecFound, path: String, out: OutputStream, c: Copied, onBytes: (Long) -> Unit) {
        // Schreibfehler merken: Der Kopierweg darf Ausnahmen umverpacken, „Speicher voll“ muss trotzdem erkennbar bleiben.
        var writeError: WriteFailed? = null
        val counting = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                try {
                    out.write(b, off, len)
                    checkRoom(len)
                } catch (e: IOException) {
                    throw WriteFailed(e).also { writeError = it }
                }
                c.good += len
                c.written += len
                onBytes(len.toLong())
            }
        }
        try {
            copyShell(path, counting, isCancelled)
        } catch (e: IOException) {
            writeError?.let { throw it }
            if (isCancelled()) throw Cancelled()
            if (c.good == 0L) throw e
            c.gaps = true
        }
        writeError?.let { throw it }
        if (isCancelled()) throw Cancelled()
        if (f.sizeBytes > 0 && c.written < f.sizeBytes) c.gaps = true
    }

    private fun copyExtents(f: RecFound, extents: List<RecExtent>, out: OutputStream, c: Copied, onBytes: (Long) -> Unit) {
        val src = source ?: throw SourceLost()
        val size = src.sizeBytes
        var left = if (f.sizeBytes > 0) f.sizeBytes else Long.MAX_VALUE
        val buf = ByteArray(CHUNK)
        for (e in extents) {
            if (left <= 0) break
            // Kaputte Angaben: Was danach käme, stünde an der falschen Stelle der Datei. Deshalb hier aufhören.
            if (e.offset < 0 || e.length <= 0 || e.offset >= size) { c.gaps = true; break }
            val wanted = minOf(e.length, left)
            val len = minOf(wanted, size - e.offset)
            var done = 0L
            while (done < len) {
                if (isCancelled()) throw Cancelled()
                val n = minOf(CHUNK.toLong(), len - done).toInt()
                val got = readChunk(src, e.offset + done, buf, n, c)
                if (got <= 0) break
                write(out, buf, got)
                c.written += got
                done += got
                onBytes(got.toLong())
            }
            left -= done
            if (done < wanted) { c.gaps = true; break }
        }
        if (f.sizeBytes > 0 && c.written < f.sizeBytes) c.gaps = true
    }

    /**
     * Füllt [n] Bytes. Unlesbare Sektoren werden zu Nullen, damit der Rest an der richtigen Stelle bleibt.
     * Gibt weniger zurück, wenn die Quelle zu Ende ist.
     */
    private fun readChunk(src: RecBlockSource, offset: Long, buf: ByteArray, n: Int, c: Copied): Int {
        val sector = src.sectorSize.coerceIn(512, CHUNK)
        var done = 0
        var single = false
        var badInRow = 0
        while (done < n) {
            if (isCancelled()) throw Cancelled()
            val pos = offset + done
            val step = if (single) minOf(n - done, (sector - pos % sector).toInt()) else n - done
            val r = try {
                src.read(pos, buf, done, step)
            } catch (e: IOException) {
                if (isSourceLost()) throw SourceLost()
                c.gaps = true
                if (!single) {
                    single = true
                    continue
                }
                // Ein größerer Schaden: nicht jeden Sektor einzeln abwarten.
                badInRow++
                val skip = if (badInRow >= MAX_BAD_IN_ROW) n - done else step
                buf.fill(0, done, done + skip)
                done += skip
                continue
            }
            if (r <= 0) return done
            badInRow = 0
            c.good += r
            done += r
        }
        return done
    }

    private fun write(out: OutputStream, buf: ByteArray, n: Int) {
        try {
            out.write(buf, 0, n)
            checkRoom(n)
        } catch (e: IOException) {
            throw WriteFailed(e)
        }
    }

    /** Die Größe steht vorher nicht immer fest, und auch andere Apps schreiben: Die Reserve bleibt trotzdem frei. */
    private fun checkRoom(written: Int) {
        unchecked += written
        if (unchecked < CHECK_ROOM_EVERY) return
        unchecked = 0L
        if (freeBytes(target) < RecSpace.RESERVE) throw IOException(NO_ROOM)
    }

    private fun isFull(e: IOException, dir: File): Boolean {
        val text = e.message.orEmpty()
        return NO_ROOM in text || "ENOSPC" in text || "No space left" in text || "EDQUOT" in text ||
            (dir.isDirectory && freeBytes(dir) < CHUNK)
    }

    companion object {
        const val PART = ".orbitly-teil"
        private const val CHUNK = 128 * 1024
        private const val MAX_BAD_IN_ROW = 16
        private const val MAX_REFUSED = 100
        private const val CHECK_ROOM_EVERY = 8L * 1024 * 1024
        private const val NO_ROOM = "Reserve erreicht"

        const val CANCELLED = "Das Speichern wurde abgebrochen. Bereits gerettete Dateien bleiben erhalten."
        const val LOST = "Der Datenträger ist nicht mehr erreichbar. Bitte wieder einstecken und die Suche neu starten."
        const val FULL = "Der Speicher ist voll. Bitte Platz schaffen oder einen anderen Ordner wählen und die übrigen Dateien noch einmal speichern."
        const val NO_FOLDER = "In den Zielordner kann nicht geschrieben werden. Bitte einen anderen Ordner wählen."
    }
}
