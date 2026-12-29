package app.orbitly

/**
 * Ordner, die von außen an den Dateimanager übergeben werden (ohne Android, getestet in FileOpenFolderTest).
 * Der Starter ist für andere Apps offen, deshalb gilt jede Angabe als nicht vertrauenswürdig, auch das eigene Extra.
 */
object FileOpenFolderLogic {
    /**
     * Pfad aus der Adresse eines Ordner-Intents; null = nicht auflösbar. [segments]: dekodierte Pfadteile.
     * Unterstützt `file://` sowie Ordner aus der Dateiauswahl des Systems (Speicher und Downloads).
     */
    fun pathFromUri(scheme: String?, authority: String?, path: String?, segments: List<String>, primaryRoot: String): String? {
        if (scheme.equals("file", ignoreCase = true)) return path?.takeIf { it.startsWith("/") }
        if (!scheme.equals("content", ignoreCase = true)) return null
        // …/document/<Id>, …/tree/<Id>, …/tree/<Id>/document/<Id> oder …/root/<Datenträger>
        val i = segments.indexOf("document").takeIf { it >= 0 } ?: segments.indexOf("tree")
        val id = if (i >= 0) segments.getOrNull(i + 1) else null
        val rootId = if (segments.firstOrNull() == "root") segments.getOrNull(1) else null
        return when (authority) {
            "com.android.externalstorage.documents" -> when {
                id != null && id.startsWith("home:") -> PrivateLogic.fromTreeDocId("primary:Documents/" + id.removePrefix("home:"), primaryRoot)
                id != null -> PrivateLogic.fromTreeDocId(id, primaryRoot)
                rootId != null -> PrivateLogic.fromTreeDocId("$rootId:", primaryRoot)
                else -> null
            }
            "com.android.providers.downloads.documents" -> when {
                id != null && id.startsWith("raw:/") -> id.removePrefix("raw:")
                id == "downloads" || rootId == "downloads" -> PrivateLogic.norm(primaryRoot) + "/Download"
                else -> null
            }
            else -> null
        }
    }

    /**
     * Prüft [raw] streng und liefert den Ordner in der Schreibweise des Speichers; sonst null, ohne Angabe von Gründen.
     * - nur unterhalb eines Datenträgers aus [volumes], nach Auflösen von „..“ und Verknüpfungen ([canonical])
     * - jeder Teil muss in der Auflistung seines Ordners ([names]) stehen. Der Speicher unterscheidet Groß- und
     *   Kleinschreibung nicht; ohne diesen Abgleich ließe sich eine Sperre mit „dcim/PRIVAT“ umgehen.
     * - im Normalbetrieb keine versteckten Ordner („.“) und nichts, was [hidden] für den Ordner oder einen darüber meldet
     */
    fun resolve(
        raw: String,
        volumes: List<String>,
        privateActive: Boolean,
        canonical: (String) -> String,
        names: (String) -> List<String>?,
        isDir: (String) -> Boolean,
        hidden: (String) -> Boolean,
    ): String? {
        if (!raw.startsWith("/") || raw.any { it.code < 32 }) return null
        val path = StorageLogic.normalize(canonical(StorageLogic.canonicalStorage(raw)))
        val root = StorageLogic.volumeFor(path, volumes) ?: return null
        var cur = root
        for (seg in path.removePrefix(root).split('/').filter { it.isNotEmpty() }) {
            val list = names(cur) ?: return null
            val real = list.firstOrNull { it == seg } ?: list.firstOrNull { it.equals(seg, ignoreCase = true) } ?: return null
            cur = "$cur/$real"
        }
        if (!isDir(cur)) return null
        if (!privateActive && (StorageLogic.isHiddenPath(cur) || FileNavLogic.anyLevel(cur, hidden))) return null
        return cur
    }
}
