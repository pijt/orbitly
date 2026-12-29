package app.orbitly

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Dateioperationen als [JobWork] für [Jobs.submit] / [JobRunner.submit] (Art [JobKind.FILE]).
 * Alle laufen im IO-Pool, melden Fortschritt und lassen sich abbrechen.
 * Das fachliche Ergebnis steht in [JobOutcome.payload] ([OpResult] bzw. Zielpfade).
 */
object FileJobs {
    /**
     * Kopieren oder Verschieben. [resolve] wird je Namenskonflikt gefragt; im Hintergrund meist eine feste
     * Entscheidung, siehe [fixedChoice]. Verschieben liefert die Rückgängig-Einträge im [OpResult].
     */
    fun copyMove(
        sources: List<String>,
        destDir: String,
        move: Boolean,
        resolve: suspend (FileConflict) -> ConflictChoice = fixedChoice(ConflictChoice.RENAME),
    ): JobWork = { ctx ->
        val r = withContext(Dispatchers.IO) {
            FileOps.paste(sources, destDir, move, resolve) { p -> ctx.report(p) }
        }
        JobOutcome.fromOpResult(r, if (move) "Verschoben" else "Kopiert")
    }

    /** Löschen über den Papierkorb (rückgängig möglich). */
    fun trash(paths: List<String>, trashDir: String): JobWork = { ctx ->
        val r = withContext(Dispatchers.IO) { FileOps.trash(paths, trashDir) { p -> ctx.report(p) } }
        JobOutcome.fromOpResult(r, "In den Papierkorb")
    }

    /** Endgültig löschen über die [FileSource] (auch Shizuku), mit Fortschritt je Eintrag und Abbruch dazwischen. */
    fun deletePermanently(source: FileSource, paths: List<String>): JobWork = { ctx ->
        val r = withContext(Dispatchers.IO) { deleteEach(paths, ctx) { source.delete(it) } }
        JobOutcome.fromOpResult(r, "Gelöscht")
    }

    /** Schleife von [deletePermanently]; [delete] liefert null bei Erfolg, sonst den Fehlertext. */
    internal fun deleteEach(paths: List<String>, ctx: JobContext, delete: (String) -> String?): OpResult {
        val errors = ArrayList<String>()
        var done = 0
        for ((i, p) in paths.withIndex()) {
            ctx.throwIfCancelled()
            ctx.items(i, paths.size, File(p).name)
            val err = delete(p)
            if (err == null) done++ else errors += "${File(p).name}: ${JobErrorText.text(err)}"
        }
        return OpResult(done, 0, errors, emptyList())
    }

    /**
     * ZIP erstellen. Eine halbe Zieldatei bleibt bei Abbruch oder Fehler nicht zurück ([ArchiveTools.createZip]
     * schreibt erst in eine Zwischendatei). Payload: Pfad der ZIP-Datei.
     */
    fun zip(sources: List<File>, target: File): JobWork = { ctx ->
        withContext(Dispatchers.IO) {
            try {
                ArchiveTools.createZip(
                    sources, target,
                    progress = { done, total, name -> ctx.bytes(done, total, name) },
                    isCancelled = { ctx.isCancelled },
                )
            } catch (e: ArchiveCancelledException) {
                throw CancellationException("Abgebrochen")
            }
        }
        JobOutcome("ZIP erstellt: ${target.name}", payload = target.absolutePath)
    }

    /**
     * Entpacken nach [destDir]. Mit [names] nur diese Einträge (Teil-Entpacken; nicht für einzelne .gz).
     * [onConflict] entscheidet bei vorhandenen Dateien (Standard: nummerieren statt überschreiben).
     * Bei Abbruch räumt [ArchiveTools] die bis dahin angelegten Dateien auf und stellt ersetzte wieder her. Payload: entstandene Pfade.
     */
    fun extract(
        archive: File,
        destDir: File,
        names: Set<String>? = null,
        onConflict: (File) -> ConflictAction = { ConflictAction.RENAME },
    ): JobWork = { ctx ->
        val created = withContext(Dispatchers.IO) {
            val opts = ExtractOptions(onConflict = onConflict, isCancelled = { ctx.isCancelled })
            val progress: ArchiveProgress = { done, total, name -> ctx.bytes(done, total, name) }
            try {
                if (names == null) ArchiveTools.extract(archive, destDir, opts, progress)
                else ArchiveTools.extractSelected(archive, destDir, names, opts, progress)
            } catch (e: ArchiveCancelledException) {
                throw CancellationException("Abgebrochen")
            } catch (e: java.io.IOException) {
                throw ArchiveErrors.wrap(e, archive.name)
            }
        }
        JobOutcome("Entpackt: ${archive.name} (${created.size} ${if (created.size == 1) "Eintrag" else "Einträge"})", payload = created.map { it.absolutePath })
    }

    /** Konfliktentscheidung ohne Rückfrage. */
    fun fixedChoice(choice: ConflictChoice): suspend (FileConflict) -> ConflictChoice = { choice }
}
