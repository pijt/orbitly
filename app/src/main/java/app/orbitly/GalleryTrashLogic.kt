package app.orbitly

/**
 * Ablauf einer Anfrage an den System-Papierkorb (rein, testbar): [trash] = hineinlegen, sonst zurückholen.
 * [open] sind die noch nicht beantworteten Teilanfragen, [done] die bestätigten Uris.
 */
data class GalleryTrashRun(
    val trash: Boolean,
    val open: List<List<String>>,
    val done: List<String> = emptyList(),
    val failed: Int = 0,
    val cancelled: Boolean = false,
)

object GalleryTrashLogic {
    /** Uris je System-Rückfrage: Das System begrenzt die Anfrage (Größe, neuere Versionen auch die Anzahl auf 2000). */
    const val CHUNK = 500

    fun begin(uris: List<String>, trash: Boolean, chunk: Int = CHUNK): GalleryTrashRun =
        GalleryTrashRun(trash = trash, open = uris.distinct().chunked(chunk))

    /** Das System hat die erste offene Teilanfrage ausgeführt; [wrong] sind Uris, bei denen sich trotzdem nichts geändert hat. */
    fun confirmed(run: GalleryTrashRun, wrong: Set<String> = emptySet()): GalleryTrashRun {
        val part = run.open.firstOrNull() ?: return run
        val ok = part.filterNot { it in wrong }
        return run.copy(open = run.open.drop(1), done = run.done + ok, failed = run.failed + part.size - ok.size)
    }

    /** Ende vor der letzten Teilanfrage: abgelehnt ([cancelled]) oder vom System nicht angenommen. Der Rest bleibt, wie er ist. */
    fun stopped(run: GalleryTrashRun, cancelled: Boolean): GalleryTrashRun =
        run.copy(open = emptyList(), failed = run.failed + run.open.sumOf { it.size }, cancelled = cancelled)

    fun resultText(run: GalleryTrashRun): String =
        if (run.trash) GalleryLogic.deleteResult(deleted = run.done.size, failed = run.failed, cancelled = run.cancelled, trash = true)
        else GalleryLogic.restoreResult(restored = run.done.size, failed = run.failed, cancelled = run.cancelled)

    /** Was „Rückgängig“ nach diesem Ablauf noch zurückholen kann; [before] = der Stand davor. */
    fun undoAfter(run: GalleryTrashRun, before: List<String>): List<String> = when {
        !run.trash -> before - run.done.toSet()
        run.done.isEmpty() -> before
        else -> run.done
    }
}

/** Was „Löschen“ im Bildbetrachter mit einer Datei macht. */
sealed interface ViewerDeleteTarget {
    /** Bild aus dem Medienspeicher; [trash] = System-Papierkorb (ab Android 11), sonst endgültig. */
    data class Media(val trash: Boolean) : ViewerDeleteTarget

    /** Datei im Gerätespeicher; [trashDir] = Papierkorb des Dateimanagers, null = endgültig. */
    data class LocalFile(val path: String, val trashDir: String?) : ViewerDeleteTarget
}

/** Welche Uris der Bildbetrachter löschen darf (rein, testbar). */
object ViewerDeleteLogic {
    /** Eintrag des Medienspeichers: content://media/<Datenträger>/images|video/media/<Nummer>. Foto-Auswahl und Interner Bereich zählen nicht. */
    fun isMediaItem(scheme: String?, authority: String?, segments: List<String>): Boolean =
        scheme == "content" && authority == "media" && segments.size == 4 &&
            segments[0] != "internal" && segments[0] != "picker" &&
            segments[1] in setOf("images", "video") && segments[2] == "media" &&
            segments[3].isNotEmpty() && segments[3].all { it in '0'..'9' }

    /**
     * Pfad im gemeinsamen Speicher zu einer file-Uri oder einer Uri des eigenen FileProviders (siehe res/xml/file_paths),
     * sonst null: fremde Anbieter sowie Zwischenspeicher und interne Ordner der App sind nicht löschbar.
     */
    fun sharedPath(
        scheme: String?,
        authority: String?,
        segments: List<String>,
        ownAuthority: String,
        externalRoot: String,
        volumes: List<String>,
    ): String? {
        val raw = when {
            scheme == "file" -> "/" + segments.joinToString("/")
            scheme != "content" || authority != ownAuthority || segments.size < 2 -> return null
            segments[0] == "external" -> externalRoot + "/" + segments.drop(1).joinToString("/")
            segments[0] == "storage_volumes" -> "/storage/" + segments.drop(1).joinToString("/")
            else -> return null
        }
        val path = StorageLogic.canonicalStorage(raw)
        val volume = StorageLogic.volumeFor(path, volumes) ?: return null
        return path.takeIf { it != StorageLogic.normalize(volume) }
    }

    fun title(): String = GalleryLogic.deleteTitle(1)

    fun message(name: String, target: ViewerDeleteTarget): String = when (target) {
        is ViewerDeleteTarget.Media -> GalleryLogic.deleteText(names = listOf(name), trash = target.trash)
        is ViewerDeleteTarget.LocalFile ->
            if (target.trashDir == null) GalleryLogic.deleteText(names = listOf(name), trash = false)
            else "$name kommt in den Papierkorb des Dateimanagers und lässt sich dort wiederherstellen."
    }
}
