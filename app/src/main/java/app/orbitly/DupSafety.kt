package app.orbitly

/** Schutz im Duplikatfinder: In jeder Gruppe muss beim Löschen mindestens eine Datei übrig bleiben. Ohne Android. */
object DupSafety {
    /** Positionen (ab 0) der Gruppen, in denen jede Datei markiert ist. */
    fun fullyMarked(groups: List<DupResultGroup>, marked: Set<String>): List<Int> =
        groups.indices.filter { i -> groups[i].candidates.isNotEmpty() && groups[i].candidates.all { it.item.path in marked } }

    /**
     * Positionen der Gruppen mit Markierung, in denen nach dem Löschen nichts übrig bliebe.
     * [survives] prüft eine nicht markierte Datei (noch vorhanden, keine bloße Verknüpfung).
     */
    fun withoutSurvivor(groups: List<DupResultGroup>, marked: Set<String>, survives: (String) -> Boolean): List<Int> =
        groups.indices.filter { i ->
            val paths = groups[i].candidates.map { it.item.path }
            paths.any { it in marked } && paths.none { it !in marked && survives(it) }
        }

    /** Zustand einer Datei als Text; null, solange in ihrer Gruppe nichts markiert ist. */
    fun stateText(group: DupResultGroup, marked: Set<String>, path: String): String? = when {
        path in marked -> "Markiert"
        group.candidates.any { it.item.path in marked } -> "Bleibt erhalten"
        else -> null
    }

    /** Erklärung, warum gerade nicht gelöscht wird; [indices] ab 0, null bei leerer Liste. */
    fun blockedText(indices: List<Int>): String? = when (indices.size) {
        0 -> null
        1 -> "In Gruppe ${indices[0] + 1} bliebe keine Datei übrig. Zum Löschen bitte mindestens eine Markierung entfernen."
        else -> "In ${indices.size} Gruppen (zuerst Gruppe ${indices[0] + 1}) bliebe keine Datei übrig. " +
            "Zum Löschen bitte in jeder mindestens eine Markierung entfernen."
    }

    /** Hinweis, wenn der Inhalt nicht verglichen wurde; null bei Prüfsummen-Vergleich. */
    fun certaintyText(mode: DupMode, checksum: Boolean): String? = when {
        mode != DupMode.EXACT -> "Diese Dateien sind ähnlich, aber nicht unbedingt gleich. Bitte vor dem Löschen ansehen."
        !checksum -> "Der Inhalt wurde nicht verglichen. Sicher gleich sind Dateien nur mit „Inhalt genau gleich“."
        else -> null
    }

    fun countText(groups: Int, files: Int): String =
        "$groups ${if (groups == 1) "Gruppe" else "Gruppen"}, $files Dateien"
}
