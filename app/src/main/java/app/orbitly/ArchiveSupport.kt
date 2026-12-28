package app.orbitly

import java.io.EOFException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.DataFormatException
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** Zeichensatz-Wahl für ZIP-Dateinamen ohne UTF-8-Kennzeichen (z. B. alte Windows-Archive in CP850). */
object ArchiveCharset {
    private const val REPLACEMENT = '�'

    /** Dekodierte Namen enthalten Ersatzzeichen -> UTF-8 war falsch (Android ersetzt, statt zu werfen). */
    fun hasBrokenNames(names: Iterable<String>): Boolean = names.any { REPLACEMENT in it }

    /** Meldet die ZipException/IllegalArgumentException einen ungültigen UTF-8-Namen (JDK: "bad entry name", "MALFORMED")? */
    fun isNameError(e: Exception): Boolean {
        val m = e.message.orEmpty()
        return e is IllegalArgumentException || m.contains("bad entry name", true) ||
            m.contains("MALFORMED", true) || m.contains("unmappable", true)
    }

    /**
     * Wahl für Namen, die mit ISO-8859-1 (verlustfrei, 1 Byte = 1 Zeichen) gelesen wurden:
     * Bytes 0x80–0x9F kommen in Latin-1-Namen nie vor, in DOS-Namen aber für ä ö ü Ä Ö Ü é … -> CP850.
     * Sonst ISO-8859-1.
     */
    fun legacy(isoNames: Iterable<String>): Charset {
        val dos = isoNames.any { n -> n.any { it in '\u0080'..'\u009F' } }
        if (!dos) return Charsets.ISO_8859_1
        for (cs in listOf("IBM850", "Cp850", "IBM437", "Cp437")) {
            val found = runCatching { Charset.forName(cs) }.getOrNull()
            if (found != null) return found
        }
        return Charsets.ISO_8859_1
    }

    /** Öffnet ein ZIP; bei Namen, die kein gültiges UTF-8 sind, mit CP850 bzw. ISO-8859-1 statt mit kaputten Namen. */
    fun openZip(file: File): ZipFile {
        try {
            val zf = ZipFile(file)
            if (!hasBrokenNames(zf.entries().asSequence().map { it.name }.asIterable())) return zf
            zf.close()
        } catch (e: IllegalArgumentException) {
            // JDK 8: MALFORMED -> unten mit anderem Zeichensatz
        } catch (e: ZipException) {
            // Passwortschutz bleibt ein eigener Fehler; alles andere noch einmal mit altem Zeichensatz versuchen.
            val m = e.message.orEmpty().lowercase()
            if ("general purpose bit flag" in m || "encrypted" in m || "password" in m) throw e
        }
        val names = ZipFile(file, Charsets.ISO_8859_1).use { z -> z.entries().asSequence().map { it.name }.toList() }
        val cs = legacy(names)
        return ZipFile(file, cs)
    }
}

/** Fehlertexte für Archivoperationen: immer Deutsch, mit Grund. */
object ArchiveErrors {
    fun formatBytes(n: Long): String = when {
        n >= 1L shl 30 -> "%.1f GB".format(java.util.Locale.GERMANY, n / (1L shl 30).toDouble())
        n >= 1L shl 20 -> "%.1f MB".format(java.util.Locale.GERMANY, n / (1L shl 20).toDouble())
        n >= 1L shl 10 -> "%.1f KB".format(java.util.Locale.GERMANY, n / (1L shl 10).toDouble())
        else -> "$n Bytes"
    }

    /** Reicht Abbruch und bereits deutsche Fehler durch, übersetzt alle anderen E/A-Fehler. */
    fun wrap(t: Throwable, archiveName: String): Throwable = when (t) {
        is ArchiveException, is ArchiveCancelledException -> t
        is IOException, is IllegalArgumentException, is SecurityException ->
            ArchiveException(describe(t, archiveName)).also { it.initCause(t) }
        else -> t
    }

    /** Deutscher Text mit Grund zu [t]; [archiveName] steht vorn. */
    fun describe(t: Throwable, archiveName: String): String {
        val m = t.message.orEmpty().lowercase()
        val reason = when {
            "general purpose bit flag" in m || "encrypted" in m || "password" in m ->
                "Das Archiv ist passwortgeschützt. Passwortgeschützte Archive werden nicht unterstützt."
            "no space left" in m || "enospc" in m || "disk quota" in m ->
                "Nicht genug freier Speicherplatz."
            "name too long" in m || "enametoolong" in m ->
                "Ein Dateiname im Archiv ist für das Dateisystem zu lang."
            t is SecurityException || "permission denied" in m || "eacces" in m || "eperm" in m ||
                "read-only file system" in m || "erofs" in m ->
                "Keine Berechtigung für diese Datei oder diesen Ordner. Bitte in den App-Einstellungen den Zugriff auf alle Dateien prüfen."
            "not in gzip format" in m -> "Die Datei ist kein gültiges GZIP-Archiv."
            "end header not found" in m || "zip file is empty" in m || "not a zip" in m ->
                "Die Datei ist kein gültiges ZIP-Archiv oder unvollständig."
            "compression method" in m || "unsupported" in m ->
                "Diese Art der Komprimierung wird nicht unterstützt."
            t is EOFException || "unexpected end" in m || "premature end" in m ->
                "Das Archiv ist unvollständig (abgeschnitten). Bitte noch einmal herunterladen oder kopieren."
            t is DataFormatException || t is ZipException || "invalid" in m || "crc" in m ->
                "Das Archiv ist beschädigt."
            t is FileNotFoundException || "no such file" in m || "enoent" in m ->
                "Datei oder Ordner nicht gefunden."
            else -> "Das Archiv konnte nicht verarbeitet werden. Vielleicht ist es beschädigt."
        }
        return "$archiveName: $reason"
    }
}
