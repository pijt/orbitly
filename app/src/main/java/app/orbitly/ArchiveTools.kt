package app.orbitly

import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Fehler bei Archivoperationen (z. B. unsicherer Pfad, kaputtes Archiv). */
class ArchiveException(message: String) : IOException(message)

/** Eintrag eines Archivs (Anzeige ohne Entpacken). */
data class ArchiveEntry(
    val name: String,
    val size: Long,
    val isDirectory: Boolean,
    val modified: Long,
)

/** Fortschritt: bisher verarbeitete Bytes, Gesamt-Bytes (-1 = unbekannt), aktueller Name. */
typealias ArchiveProgress = (done: Long, total: Long, name: String) -> Unit

/** Grenzen gegen Zip-Bomben. Standard: 64 GB entpackt, 1 000 000 Einträge (große, echte Archive sollen durchgehen). */
data class ExtractLimits(
    val maxBytes: Long = 64L * 1024 * 1024 * 1024,
    val maxEntries: Int = 1_000_000,
)

/** Umgang mit einer bereits vorhandenen Zieldatei. */
enum class ConflictAction { SKIP, REPLACE, RENAME }

/** Abbruch durch den Benutzer ([ExtractOptions.isCancelled]). */
class ArchiveCancelledException : IOException("Entpacken abgebrochen")

/**
 * Optionen für das Entpacken. [onConflict] wird mit der vorhandenen Zieldatei aufgerufen (Standard: ersetzen),
 * [isCancelled] wird je Block geprüft.
 */
class ExtractOptions(
    val limits: ExtractLimits = ExtractLimits(),
    val onConflict: (File) -> ConflictAction = { ConflictAction.REPLACE },
    val isCancelled: () -> Boolean = { false },
)

/** Zustand eines Entpackvorgangs: zählt, löst Konflikte, schreibt atomar je Datei und räumt bei Fehler auf. */
internal class ExtractSession(private val opts: ExtractOptions) {
    var bytes = 0L
        private set
    private var entries = 0

    /** Eine angelegte Datei; [backup] = beiseitegelegte vorherige Fassung, null = vorher gab es keine. */
    private class Written(val file: File, val backup: File?)

    private val written = ArrayList<Written>()
    private val createdDirs = ArrayList<File>()

    fun tooManyEntries(): Nothing =
        throw ArchiveException("Das Archiv hat zu viele Einträge (Grenze: ${opts.limits.maxEntries}).")

    fun tooBig(): Nothing =
        throw ArchiveException("Das Archiv wäre entpackt zu groß (Grenze: ${ArchiveErrors.formatBytes(opts.limits.maxBytes)}).")

    private fun checkCancel() {
        if (opts.isCancelled()) throw ArchiveCancelledException()
    }

    fun countEntry() {
        checkCancel()
        if (++entries > opts.limits.maxEntries) tooManyEntries()
    }

    fun addBytes(n: Int) {
        bytes += n
        if (bytes > opts.limits.maxBytes) tooBig()
        checkCancel()
    }

    fun mkdirs(dir: File) {
        if (dir.exists() && !dir.isDirectory) throw ArchiveException("Der Ordner „${dir.name}“ konnte nicht angelegt werden, weil es dort schon eine Datei mit diesem Namen gibt.")
        val missing = ArrayList<File>()
        var d: File? = dir
        while (d != null && !d.exists()) { missing.add(d); d = d.parentFile }
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory) throw ArchiveException("Der Ordner „${dir.name}“ konnte nicht angelegt werden.")
        // zuerst die äußersten Ordner merken, Rollback löscht rückwärts (innen zuerst)
        createdDirs.addAll(missing.reversed())
    }

    /**
     * Schreibt in eine Zwischendatei und benennt erst nach Erfolg um. Gibt null zurück, wenn übersprungen.
     * Eine ersetzte Datei wird nur beiseitegelegt, bis der ganze Vorgang gelungen ist ([commit]).
     */
    fun writeFile(target: File, copy: (OutputStream) -> Unit): File? {
        var t = target
        var replace = false
        if (t.exists()) {
            if (t.isDirectory) throw ArchiveException("Ziel ist ein Ordner, die Datei „${t.name}“ kann nicht angelegt werden.")
            when (opts.onConflict(t)) {
                ConflictAction.SKIP -> return null
                ConflictAction.REPLACE -> replace = true
                ConflictAction.RENAME -> t = ArchiveTools.uniqueName(t)
            }
        }
        t.parentFile?.let { mkdirs(it) }
        val tmp = FopSide.file(t, FopSide.PART)
        try {
            tmp.outputStream().buffered().use(copy)
            if (!replace && lexists(t)) t = ArchiveTools.uniqueName(t) // inzwischen belegt: nicht ungefragt ersetzen
            val backup = if (replace && lexists(t)) FopSide.file(t, FopSide.OLD) else null
            if (backup != null && !t.renameTo(backup)) throw ArchiveException("Die vorhandene Datei „${t.name}“ lässt sich nicht ersetzen.")
            if (!tmp.renameTo(t)) {
                if (backup != null && !backup.renameTo(t)) throw ArchiveException(leftText(listOf(backup)))
                throw ArchiveException("Die Datei „${t.name}“ konnte nicht angelegt werden.")
            }
            written.add(Written(t, backup))
        } finally {
            if (tmp.exists()) tmp.delete()
        }
        return t
    }

    /** Alles gelungen: die beiseitegelegten Fassungen ersetzter Dateien werden nicht mehr gebraucht. */
    fun commit() {
        written.forEach { it.backup?.delete() }
        written.clear()
    }

    private fun leftText(files: List<File>) =
        "Entpacken fehlgeschlagen. Vorherige Dateien liegen noch unter diesem Namen im selben Ordner: " + files.joinToString(", ") { "„${it.name}“" }

    /** Macht den Vorgang rückgängig: Neues weg, Ersetztes wieder an seinen Platz. Liefert den Fehler zum Weiterwerfen. */
    fun fail(t: Throwable, archiveName: String): Throwable {
        val left = ArrayList<File>()
        for (w in written.asReversed()) {
            if (w.backup == null) w.file.delete()
            else if (!w.backup.renameTo(w.file)) left.add(w.backup) // Umbenennen ersetzt die neue Fassung
        }
        written.clear()
        createdDirs.asReversed().forEach { it.delete() } // nur leere Ordner
        return if (left.isEmpty()) ArchiveErrors.wrap(t, archiveName) else ArchiveException(leftText(left)).also { it.initCause(t) }
    }
}

/** ZIP erstellen/entpacken, TAR/TAR.GZ/GZ lesen/entpacken. Nur java.util.zip + eigener TAR-Leser. */
object ArchiveTools {

    private const val BUF = 64 * 1024

    enum class Kind { ZIP, TAR, TAR_GZ, GZ, UNKNOWN }

    /** Erkennt die Art am Inhalt (Magic-Bytes), Dateiname nur für .tar.gz/.gz-Unterscheidung. */
    fun detect(file: File): Kind {
        val head = ByteArray(4)
        val n = file.inputStream().use { it.read(head) }
        if (n >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) return Kind.ZIP
        if (n >= 2 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte()) {
            val l = file.name.lowercase()
            return if (l.endsWith(".tar.gz") || l.endsWith(".tgz") || gzContainsTar(file)) Kind.TAR_GZ else Kind.GZ
        }
        val l = file.name.lowercase()
        if (l.endsWith(".tar") || looksLikeTar(file)) return Kind.TAR
        if (l.endsWith(".zip")) return Kind.ZIP
        return Kind.UNKNOWN
    }

    private fun looksLikeTar(file: File): Boolean = try {
        file.inputStream().use { ins ->
            val b = ByteArray(512)
            readFully(ins, b) && String(b, 257, 5, Charsets.US_ASCII) == "ustar"
        }
    } catch (e: IOException) { false }

    private fun gzContainsTar(file: File): Boolean = try {
        GZIPInputStream(file.inputStream()).use { ins ->
            val b = ByteArray(512)
            readFully(ins, b) && String(b, 257, 5, Charsets.US_ASCII) == "ustar"
        }
    } catch (e: IOException) { false }

    // ---------------------------------------------------------------- Anzeigen

    /** Inhalt anzeigen, ohne zu entpacken. */
    fun list(file: File): List<ArchiveEntry> = try {
        when (detect(file)) {
            Kind.ZIP -> listZip(file)
            Kind.TAR, Kind.TAR_GZ -> listTar(file)
            Kind.GZ -> listOf(ArchiveEntry(gzOutputName(file), gzUncompressedSizeHint(file), false, file.lastModified()))
            Kind.UNKNOWN -> throw ArchiveException("„${file.name}“ ist kein unterstütztes Archiv. Möglich sind ZIP, TAR, TAR.GZ und GZ.")
        }
    } catch (t: Throwable) {
        throw ArchiveErrors.wrap(t, file.name)
    }

    fun listZip(file: File): List<ArchiveEntry> = try {
        ArchiveCharset.openZip(file).use { zf ->
            zf.entries().asSequence().map {
                ArchiveEntry(it.name, it.size, it.isDirectory, it.time)
            }.toList()
        }
    } catch (t: Throwable) {
        throw ArchiveErrors.wrap(t, file.name)
    }

    fun listTar(file: File): List<ArchiveEntry> = openTar(file).use { reader ->
        val out = ArrayList<ArchiveEntry>()
        while (true) {
            val e = reader.next() ?: break
            out.add(ArchiveEntry(e.name, e.size, e.isDirectory, e.modified))
        }
        out
    }

    // ---------------------------------------------------------------- ZIP erstellen

    /**
     * Packt Dateien/Ordner (rekursiv) in [target]. Einträge heißen relativ zum Elternordner der Quelle.
     * Die Zieldatei selbst wird nie mit eingepackt.
     */
    fun createZip(
        sources: List<File>, target: File, progress: ArchiveProgress? = null,
        isCancelled: () -> Boolean = { false },
    ) {
        val targetAbs = target.absoluteFile
        val tmp = FopSide.file(targetAbs, FopSide.PART)
        try {
            val skip = setOf(targetAbs.canonicalFile, tmp.canonicalFile)
            val files = ArrayList<Pair<File, String>>() // Datei, Eintragsname
            for (src in sources) {
                collect(src, src.name, skip, files)
            }
            val total = files.sumOf { if (it.first.isDirectory) 0L else it.first.length() }
            var done = 0L
            // Erst in eine .part-Datei schreiben: bei Abbruch/Fehler bleibt kein halbes Archiv zurück.
            ZipOutputStream(tmp.outputStream().buffered()).use { zos ->
                val buf = ByteArray(BUF)
                for ((f, name) in files) {
                    if (isCancelled()) throw ArchiveCancelledException()
                    if (f.isDirectory) {
                        val e = ZipEntry("$name/")
                        e.time = f.lastModified()
                        zos.putNextEntry(e)
                        zos.closeEntry()
                    } else {
                        val e = ZipEntry(name)
                        e.time = f.lastModified()
                        zos.putNextEntry(e)
                        f.inputStream().use { ins ->
                            while (true) {
                                val n = ins.read(buf)
                                if (n < 0) break
                                if (isCancelled()) throw ArchiveCancelledException()
                                zos.write(buf, 0, n)
                                done += n
                                progress?.invoke(done, total, name)
                            }
                        }
                        zos.closeEntry()
                    }
                }
            }
            // Umbenennen ersetzt eine vorhandene ZIP-Datei in einem Schritt; scheitert es, bleibt sie erhalten.
            if (!tmp.renameTo(targetAbs)) throw ArchiveException("Die ZIP-Datei „${targetAbs.name}“ konnte nicht angelegt werden.")
            progress?.invoke(done, total, "")
        } catch (t: Throwable) {
            throw ArchiveErrors.wrap(t, target.name)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun collect(f: File, name: String, skip: Set<File>, out: MutableList<Pair<File, String>>) {
        if (f.canonicalFile in skip) return
        if (!lexists(f)) throw ArchiveException("„${f.name}“ wurde nicht gefunden. Es wurde kein Archiv angelegt.")
        if (f.isDirectory) {
            out.add(f to name)
            // Nicht still auslassen: Sonst fehlt im Archiv etwas, und das Original wird vielleicht gelöscht.
            val kids = f.listFiles() ?: throw ArchiveException("Der Ordner „${f.name}“ ist nicht lesbar. Es wurde kein Archiv angelegt.")
            kids.sortedBy { it.name }.forEach { collect(it, "$name/${it.name}", skip, out) }
        } else if (f.isFile) {
            out.add(f to name)
        }
    }

    // ---------------------------------------------------------------- Entpacken

    /** Entpackt je nach Art. Gibt die entstandenen Dateien/Ordner zurück. */
    fun extract(file: File, destDir: File, progress: ArchiveProgress? = null): List<File> =
        extract(file, destDir, ExtractOptions(), progress)

    fun extract(file: File, destDir: File, options: ExtractOptions, progress: ArchiveProgress? = null): List<File> =
        when (detect(file)) {
            Kind.ZIP -> extractZip(file, destDir, options, progress)
            Kind.TAR, Kind.TAR_GZ -> extractTar(file, destDir, options, progress)
            Kind.GZ -> listOf(extractGz(file, destDir, options, progress))
            Kind.UNKNOWN -> throw ArchiveException("„${file.name}“ ist kein unterstütztes Archiv. Möglich sind ZIP, TAR, TAR.GZ und GZ.")
        }

    /**
     * Teil-Entpacken (zip/tar/tar.gz): nur die Einträge in [names] (Ordnername wählt alles darunter mit).
     * Pfade bleiben erhalten, alle Sicherheitsprüfungen und Limits gelten wie beim vollständigen Entpacken.
     * Ein einzelnes .gz hat nur einen Eintrag; dafür [extract] nutzen.
     */
    fun extractSelected(
        file: File, destDir: File, names: Set<String>,
        options: ExtractOptions = ExtractOptions(), progress: ArchiveProgress? = null,
    ): List<File> {
        val filter = { n: String -> entrySelected(n, names) }
        return when (detect(file)) {
            Kind.ZIP -> extractZipFiltered(file, destDir, options, progress, filter)
            Kind.TAR, Kind.TAR_GZ -> extractTarFiltered(file, destDir, options, progress, filter)
            Kind.GZ -> throw ArchiveException("Eine .gz-Datei enthält nur eine Datei und lässt sich nur ganz entpacken.")
            Kind.UNKNOWN -> throw ArchiveException("„${file.name}“ ist kein unterstütztes Archiv. Möglich sind ZIP, TAR, TAR.GZ und GZ.")
        }
    }

    /** Gehört der Eintrag [entry] zur Auswahl [names]? Ein Ordnername (mit/ohne '/') wählt alles darunter. */
    fun entrySelected(entry: String, names: Set<String>): Boolean {
        val e = entry.removePrefix("./")
        return names.any { raw ->
            val n = raw.removePrefix("./").trimEnd('/')
            n.isNotEmpty() && (e.trimEnd('/') == n || e.startsWith("$n/"))
        }
    }

    fun extractZip(zip: File, destDir: File, progress: ArchiveProgress? = null): List<File> =
        extractZip(zip, destDir, ExtractOptions(), progress)

    fun extractZip(zip: File, destDir: File, options: ExtractOptions, progress: ArchiveProgress? = null): List<File> =
        extractZipFiltered(zip, destDir, options, progress, null)

    private fun extractZipFiltered(
        zip: File, destDir: File, options: ExtractOptions, progress: ArchiveProgress?, filter: ((String) -> Boolean)?,
    ): List<File> {
        val s = ExtractSession(options)
        try {
            s.mkdirs(destDir)
            val result = ArrayList<File>()
            ArchiveCharset.openZip(zip).use { zf ->
                val entries = zf.entries().asSequence().filter { filter == null || filter(it.name) }.take(minOf(options.limits.maxEntries, Int.MAX_VALUE - 1) + 1).toList()
                if (entries.size > options.limits.maxEntries) s.tooManyEntries()
                val total = entries.sumOf { if (it.isDirectory || it.size < 0) 0L else it.size }
                if (total > options.limits.maxBytes) s.tooBig()
                val buf = ByteArray(BUF)
                for (e in entries) {
                    s.countEntry()
                    val target = safeResolve(destDir, e.name)
                    if (e.isDirectory) {
                        s.mkdirs(target)
                        result.add(target)
                    } else {
                        val written = s.writeFile(target) { os ->
                            val crc = CRC32()
                            zf.getInputStream(e).use { ins ->
                                while (true) {
                                    val n = ins.read(buf)
                                    if (n < 0) break
                                    os.write(buf, 0, n)
                                    crc.update(buf, 0, n)
                                    s.addBytes(n)
                                    progress?.invoke(s.bytes, total, e.name)
                                }
                            }
                            // ZipFile prüft den Inhalt nicht selbst; Beschädigtes darf nichts Gutes ersetzen.
                            if (e.crc != -1L && e.crc != crc.value) throw ArchiveException("Das Archiv ist beschädigt (Datei „${e.name}“).")
                        }
                        if (written != null) result.add(written)
                    }
                }
                progress?.invoke(s.bytes, total, "")
            }
            s.commit()
            return result
        } catch (t: Throwable) {
            throw s.fail(t, zip.name)
        }
    }

    fun extractTar(tar: File, destDir: File, progress: ArchiveProgress? = null): List<File> =
        extractTar(tar, destDir, ExtractOptions(), progress)

    fun extractTar(tar: File, destDir: File, options: ExtractOptions, progress: ArchiveProgress? = null): List<File> =
        extractTarFiltered(tar, destDir, options, progress, null)

    private fun extractTarFiltered(
        tar: File, destDir: File, options: ExtractOptions, progress: ArchiveProgress?, filter: ((String) -> Boolean)?,
    ): List<File> {
        val s = ExtractSession(options)
        try {
            s.mkdirs(destDir)
            val total = listTar(tar).filter { filter == null || filter(it.name) }.let { l ->
                if (l.size > options.limits.maxEntries) s.tooManyEntries()
                l.sumOf { if (it.isDirectory) 0L else it.size }
            }
            if (total > options.limits.maxBytes) s.tooBig()
            val result = ArrayList<File>()
            openTar(tar).use { reader ->
                while (true) {
                    val e = reader.next() ?: break
                    if (!e.isDirectory && !e.isRegular) continue // Links/Geräte werden nicht angelegt
                    if (filter != null && !filter(e.name)) continue
                    s.countEntry()
                    val target = safeResolve(destDir, e.name)
                    if (e.isDirectory) {
                        s.mkdirs(target)
                        result.add(target)
                    } else {
                        val written = s.writeFile(target) { os ->
                            reader.copyEntryTo(os) { n ->
                                s.addBytes(n)
                                progress?.invoke(s.bytes, total, e.name)
                            }
                        }
                        if (written != null) result.add(written)
                    }
                }
            }
            progress?.invoke(s.bytes, total, "")
            s.commit()
            return result
        } catch (t: Throwable) {
            throw s.fail(t, tar.name)
        }
    }

    /** Entpackt eine einzelne .gz-Datei nach [destDir]; Name ohne .gz. */
    fun extractGz(gz: File, destDir: File, progress: ArchiveProgress? = null): File =
        extractGz(gz, destDir, ExtractOptions(), progress)

    /** Bei übersprungenem Konflikt (SKIP) wird die vorhandene Zieldatei zurückgegeben. */
    fun extractGz(gz: File, destDir: File, options: ExtractOptions, progress: ArchiveProgress? = null): File {
        val s = ExtractSession(options)
        try {
            s.mkdirs(destDir)
            val name = gzOutputName(gz)
            val target = safeResolve(destDir, name)
            val total = gz.length()
            s.countEntry()
            val counting = CountingInputStream(gz.inputStream())
            val written = s.writeFile(target) { os ->
                GZIPInputStream(counting, BUF).use { ins ->
                    val buf = ByteArray(BUF)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        os.write(buf, 0, n)
                        s.addBytes(n)
                        progress?.invoke(counting.count, total, name)
                    }
                }
            }
            progress?.invoke(total, total, "")
            s.commit()
            return written ?: target
        } catch (t: Throwable) {
            throw s.fail(t, gz.name)
        }
    }

    private fun gzOutputName(gz: File): String {
        val n = gz.name
        val l = n.lowercase()
        return when {
            l.endsWith(".gz") && n.length > 3 -> n.dropLast(3)
            l.endsWith(".gzip") && n.length > 5 -> n.dropLast(5)
            else -> "$n.out"
        }
    }

    /** Letzte 4 Bytes eines GZIP = unkomprimierte Größe mod 2^32 (nur Anhaltswert). */
    private fun gzUncompressedSizeHint(gz: File): Long = try {
        java.io.RandomAccessFile(gz, "r").use { raf ->
            if (raf.length() < 4) -1L else {
                raf.seek(raf.length() - 4)
                val b = ByteArray(4)
                raf.readFully(b)
                (b[0].toLong() and 0xff) or ((b[1].toLong() and 0xff) shl 8) or
                    ((b[2].toLong() and 0xff) shl 16) or ((b[3].toLong() and 0xff) shl 24)
            }
        }
    } catch (e: IOException) { -1L }

    // ---------------------------------------------------------------- Sicherheit

    /** "name (1).ext", "name (2).ext" … bis der Name frei ist. */
    fun uniqueName(f: File): File {
        val dot = f.name.lastIndexOf('.')
        val base = if (dot > 0) f.name.substring(0, dot) else f.name
        val ext = if (dot > 0) f.name.substring(dot) else ""
        var i = 1
        while (true) {
            val c = File(f.parentFile, "$base ($i)$ext")
            if (!c.exists()) return c
            i++
        }
    }

    /** Zip-Slip-Schutz: Ergebnis muss unterhalb von [destDir] liegen, sonst [ArchiveException]. */
    fun safeResolve(destDir: File, entryName: String): File {
        val base = destDir.canonicalFile
        val target = File(base, entryName.replace('\\', '/')).canonicalFile
        if (target != base && !target.path.startsWith(base.path + File.separator)) {
            throw ArchiveException("Unsicherer Pfad im Archiv: $entryName")
        }
        return target
    }

    // ---------------------------------------------------------------- TAR-Leser

    internal class TarEntry(
        val name: String,
        val size: Long,
        val type: Char,
        val modified: Long,
    ) {
        val isDirectory: Boolean get() = type == '5' || name.endsWith("/")
        val isRegular: Boolean get() = type == '0' || type == '\u0000' || type == '7'
    }

    private fun openTar(file: File): TarReader {
        val raw = BufferedInputStream(file.inputStream(), BUF)
        raw.mark(2)
        val b0 = raw.read()
        val b1 = raw.read()
        raw.reset()
        val ins: InputStream = if (b0 == 0x1f && b1 == 0x8b) GZIPInputStream(raw, BUF) else raw
        return TarReader(ins)
    }

    /** Minimaler TAR-Leser: ustar, GNU-Langnamen (L), PAX (path/size). */
    internal class TarReader(private val ins: InputStream) : java.io.Closeable {
        private var remaining = 0L
        private var padding = 0L

        fun next(): TarEntry? {
            skipFully(remaining + padding)
            remaining = 0; padding = 0
            var longName: String? = null
            var paxPath: String? = null
            var paxSize: Long? = null
            val block = ByteArray(512)
            while (true) {
                if (!readFully(ins, block)) return null
                if (block.all { it == 0.toByte() }) return null
                val type = (block[156].toInt() and 0xff).toChar()
                var size = parseNum(block, 124, 12)
                if (size < 0) throw ArchiveException("Das Archiv ist beschädigt.")
                when (type) {
                    'L' -> {
                        longName = readString(size)
                        continue
                    }
                    'x' -> {
                        val pax = readString(size)
                        for ((k, v) in parsePax(pax)) {
                            if (k == "path") paxPath = v
                            if (k == "size") paxSize = v.toLongOrNull()
                        }
                        continue
                    }
                    'g', 'K' -> {
                        skipFully(size + padFor(size))
                        continue
                    }
                }
                var name = str(block, 0, 100)
                if (String(block, 257, 5, Charsets.US_ASCII) == "ustar") {
                    val prefix = str(block, 345, 155)
                    if (prefix.isNotEmpty()) name = "$prefix/$name"
                }
                longName?.let { name = it }
                paxPath?.let { name = it }
                paxSize?.let { size = it }
                if (size < 0) throw ArchiveException("Das Archiv ist beschädigt.")
                val e = TarEntry(name, size, type, parseNum(block, 136, 12) * 1000)
                remaining = size
                padding = padFor(size)
                return e
            }
        }

        /** Liest die Daten des aktuellen Eintrags und meldet die Bytes je Block. */
        fun copyEntryTo(out: OutputStream, onBytes: (Int) -> Unit) {
            val buf = ByteArray(BUF)
            while (remaining > 0) {
                val n = ins.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n < 0) throw ArchiveException("Das Archiv ist unvollständig (abgeschnitten).")
                out.write(buf, 0, n)
                remaining -= n
                onBytes(n)
            }
        }

        private fun readString(size: Long): String {
            if (size > 1_000_000) throw ArchiveException("Das Archiv ist beschädigt.")
            val b = ByteArray(size.toInt())
            if (!readFully(ins, b)) throw ArchiveException("Das Archiv ist unvollständig (abgeschnitten).")
            skipFully(padFor(size))
            val end = b.indexOf(0.toByte()).let { if (it < 0) b.size else it }
            return String(b, 0, end, Charsets.UTF_8)
        }

        private fun parsePax(s: String): List<Pair<String, String>> {
            val out = ArrayList<Pair<String, String>>()
            val bytes = s.toByteArray(Charsets.UTF_8)
            var pos = 0
            while (pos < bytes.size) {
                val sp = bytes.indexOf(' '.code.toByte(), pos)
                if (sp < 0) break
                val len = String(bytes, pos, sp - pos, Charsets.US_ASCII).toIntOrNull() ?: break
                if (len <= 0 || pos + len > bytes.size) break
                val rec = String(bytes, sp + 1, pos + len - sp - 2, Charsets.UTF_8) // ohne '\n'
                val eq = rec.indexOf('=')
                if (eq > 0) out.add(rec.substring(0, eq) to rec.substring(eq + 1))
                pos += len
            }
            return out
        }

        private fun ByteArray.indexOf(b: Byte, from: Int): Int {
            for (i in from until size) if (this[i] == b) return i
            return -1
        }

        private fun padFor(size: Long): Long = (512 - size % 512) % 512

        private fun skipFully(count: Long) {
            var left = count
            val buf = ByteArray(8192)
            while (left > 0) {
                val n = ins.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) return
                left -= n
            }
        }

        override fun close() = ins.close()

        companion object {
            private fun str(b: ByteArray, off: Int, len: Int): String {
                var end = off
                while (end < off + len && b[end] != 0.toByte()) end++
                return String(b, off, end - off, Charsets.UTF_8)
            }

            private fun parseNum(b: ByteArray, off: Int, len: Int): Long {
                if (b[off].toInt() and 0x80 != 0) { // Base-256 (GNU)
                    var v = (b[off].toInt() and 0x7f).toLong()
                    for (i in 1 until len) v = (v shl 8) or (b[off + i].toLong() and 0xff)
                    return v
                }
                val s = String(b, off, len, Charsets.US_ASCII).trim { it == ' ' || it == '\u0000' }
                return if (s.isEmpty()) 0L else s.toLongOrNull(8) ?: throw ArchiveException("Das Archiv ist beschädigt.")
            }
        }
    }

    private fun readFully(ins: InputStream, b: ByteArray): Boolean {
        var off = 0
        while (off < b.size) {
            val n = ins.read(b, off, b.size - off)
            if (n < 0) return false
            off += n
        }
        return true
    }

    private class CountingInputStream(ins: InputStream) : FilterInputStream(ins) {
        var count = 0L
        override fun read(): Int = super.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            super.read(b, off, len).also { if (it > 0) count += it }
    }
}
