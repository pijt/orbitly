package app.orbitly

/** Eine Stufe der Pfadleiste; [path] null = Speicher-Übersicht. */
data class BrowseCrumb(val label: String, val path: String?)

/** Ordneransicht der Medienbibliothek: Inhalt eines Ordners, Unterordner und Mediendateien. */
data class BrowseListing(val folders: List<FileItem>, val media: List<FileItem>)

/**
 * Reine Logik zum Durchsuchen von Ordnern in der Medienbibliothek. Es wird nichts gespeichert
 * und nichts in die Bibliothek aufgenommen. Versteckte Ordner/Dateien (Punkt) nach der Einstellung „versteckte zeigen“.
 */
object MediaBrowse {
    fun isMedia(item: FileItem): Boolean =
        !item.isDir && OpenType.classify(null, item.name).let { it == OpenType.Kind.VIDEO || it == OpenType.Kind.AUDIO }

    /** Unterordner und Mediendateien, jeweils nach Name (ohne Groß-/Kleinschreibung) sortiert. */
    fun listing(items: List<FileItem>): BrowseListing = listing(items, showHidden = true)

    /** Wie [listing]; mit [showHidden] = false entfallen Ordner und Dateien mit Punkt am Namensanfang. */
    fun listing(items: List<FileItem>, showHidden: Boolean): BrowseListing {
        val shown = if (showHidden) items else items.filter { !it.name.startsWith(".") }
        return BrowseListing(
            folders = shown.filter { it.isDir }.sortedBy { it.name.lowercase() },
            media = shown.filter { isMedia(it) }.sortedBy { it.name.lowercase() },
        )
    }

    /** Pfadleiste von der Speicher-Übersicht (nur bei mehreren Speichern) über den Speicher bis [path]. */
    fun breadcrumbs(path: String?, volumes: List<StorageRoot>): List<BrowseCrumb> {
        val overview = if (volumes.size > 1) listOf(BrowseCrumb("Speicher", null)) else emptyList()
        if (path == null) return overview
        val p = StorageLogic.normalize(path)
        val vol = volumes.filter { p == StorageLogic.normalize(it.path) || p.startsWith(StorageLogic.normalize(it.path) + "/") }
            .maxByOrNull { it.path.length } ?: return overview
        val vp = StorageLogic.normalize(vol.path)
        val result = overview.toMutableList()
        result += BrowseCrumb(vol.label, vp)
        var cur = vp
        for (part in p.removePrefix(vp).split('/').filter { it.isNotEmpty() }) {
            cur = "$cur/$part"
            result += BrowseCrumb(part, cur)
        }
        return result
    }

    /** Eine Ebene hoch; null, wenn es oberhalb nichts mehr gibt (Stamm des einzigen Speichers bzw. Übersicht). */
    fun parent(path: String?, volumes: List<StorageRoot>): String? {
        val crumbs = breadcrumbs(path, volumes)
        if (crumbs.size < 2) return null
        return crumbs[crumbs.size - 2].path
    }

    /** Ist [path] die oberste Ebene (Zurück beendet die Ansicht)? */
    fun isTop(path: String?, volumes: List<StorageRoot>): Boolean = breadcrumbs(path, volumes).size < 2

    /** Startpfad: einziger Speicher direkt, sonst null (Übersicht). */
    fun startPath(volumes: List<StorageRoot>): String? =
        if (volumes.size == 1) StorageLogic.normalize(volumes[0].path) else null

    /** Playlist = alle Medien des Ordners; Index der angetippten Datei (0, falls nicht enthalten). */
    fun playlist(media: List<FileItem>, tapped: FileItem): Pair<List<FileItem>, Int> =
        media to media.indexOfFirst { it.path == tapped.path }.coerceAtLeast(0)
}
