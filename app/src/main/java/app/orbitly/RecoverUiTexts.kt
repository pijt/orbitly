package app.orbitly

/** Texte der Wiederherstellung, ohne Android. Keine Zusagen, sondern Einschätzungen. */
object RecTexts {
    const val STOP_USING =
        "Benutze den Datenträger ab jetzt nicht mehr und speichere nichts darauf. Jede neue Datei kann gelöschte endgültig überschreiben."
    const val EXTERNAL =
        "USB-Stick und SD-Karte im USB-Kartenleser: Hier stehen die Chancen gut, solange nichts überschrieben wurde. " +
            "Eine SD-Karte im Gerät lässt sich nur mit Root-Rechten durchsuchen. Ohne Root: Karte in einen USB-Kartenleser stecken."
    const val INTERNAL =
        "Interner Speicher: Android verschlüsselt jede Datei einzeln und wirft beim Löschen den Schlüssel weg. " +
            "Was noch da ist, ist unlesbar, auch mit Root. Finden lassen sich nur Reste: Papierkörbe und kleine Vorschaubilder."
    const val NO_PROMISE = "Eine Garantie gibt es nicht. Ob eine Datei heil ist, zeigt erst das Öffnen nach dem Speichern."
    const val CHECK_FIRST =
        "Öffne die geretteten Dateien und prüfe sie, bevor du den Datenträger wieder benutzt. " +
            "Auch „Vermutlich vollständig“ ist nur eine Einschätzung."
    const val READ_ONLY = "Auf den durchsuchten Datenträger schreibt Orbitly nie."

    const val SHELL_USE =
        "Mit Shizuku schaut die Suche auch in die Ordner anderer Apps unter Android/data, also in deren Papierkörbe und Vorschaubilder. " +
            "Endgültig gelöschte Dateien im internen Speicher macht auch Shizuku nicht wieder lesbar."

    fun shellState(s: RecShellState): String = when (s) {
        RecShellState.NOT_INSTALLED -> "Shizuku ist nicht installiert. Die Suche geht auch ohne."
        RecShellState.NOT_RUNNING -> "Shizuku ist installiert, läuft aber nicht. Bitte in der Shizuku-App starten. Die Suche geht auch ohne."
        RecShellState.NOT_ALLOWED ->
            "Shizuku läuft, aber Orbitly darf es noch nicht nutzen. Erscheint keine Abfrage, erlaube Orbitly in der Shizuku-App. Die Suche geht auch ohne."
        RecShellState.READY -> "Shizuku ist bereit."
    }

    /** Knopf für den nächsten Schritt; null, wenn nichts zu tun ist. */
    fun shellAction(s: RecShellState): String? = when (s) {
        RecShellState.NOT_INSTALLED -> "Shizuku holen"
        RecShellState.NOT_RUNNING -> "Shizuku öffnen"
        RecShellState.NOT_ALLOWED -> "Shizuku erlauben"
        RecShellState.READY -> null
    }

    const val QUICK = "Schnelle Suche"
    const val QUICK_HELP = "Sucht gelöschte Einträge im Inhaltsverzeichnis des Datenträgers. Namen und Ordner bleiben meist erhalten."
    const val THOROUGH = "Gründliche Suche"
    const val THOROUGH_HELP =
        "Liest zusätzlich den ganzen Datenträger und erkennt Dateien am Inhalt, dann ohne Namen und Ordner. " +
            "Auch Dateien, die gar nicht gelöscht sind, erscheinen dabei. " +
            "Die Dauer hängt von der Größe ab; bei großen Datenträgern können es Stunden sein."
    const val UNKNOWN_SYSTEM =
        "Das Inhaltsverzeichnis dieses Datenträgers ist unbekannt oder beschädigt. Die gründliche Suche kann trotzdem Dateien am Inhalt erkennen."

    const val SAME_SOURCE =
        "Dieser Ordner liegt auf dem durchsuchten Datenträger. Speichern würde gelöschte Dateien überschreiben. Bitte einen anderen Ordner wählen."
    const val UNKNOWN_TARGET =
        "Orbitly kann nicht feststellen, ob dieser Ordner auf dem durchsuchten Datenträger liegt. Falls ja, würde das Speichern gelöschte Dateien überschreiben."

    fun noSpace(t: RecTargetInfo): String =
        "Nicht genug Platz: Es fehlen ${ProgressFormat.bytes(t.missingBytes)}. Bitte weniger Dateien auswählen, Platz schaffen oder einen anderen Ordner wählen."

    /** [folder] null: unbekannt oder zurzeit verborgen, dann wird er nicht genannt. */
    fun saveInterrupted(folder: String?): String =
        "Das letzte Speichern wurde unterbrochen, weil die App beendet wurde. Bereits gerettete Dateien liegen " +
            (if (folder == null) "im gewählten Zielordner" else "in „$folder“") + ". Für die übrigen bitte neu suchen."

    fun phaseTitle(s: RecSearchState): String = when (s.phase) {
        RecPhase.RUNNING -> "Suche läuft"
        RecPhase.DONE -> "Suche beendet"
        RecPhase.CANCELLED -> "Suche abgebrochen"
        RecPhase.FAILED -> "Suche fehlgeschlagen"
        RecPhase.LOST -> "Datenträger nicht mehr erreichbar"
        RecPhase.LIMIT -> "Suche angehalten"
    }

    /** Was der Zustand bedeutet und was man tun kann; null, wenn nichts zu sagen ist. */
    fun phaseHelp(s: RecSearchState): String? = when (s.phase) {
        RecPhase.RUNNING -> "Die Suche läuft weiter, auch wenn du diese Seite verlässt."
        RecPhase.DONE -> if (s.items.isEmpty()) "Nichts gefunden. Wahrscheinlich sind die Dateien überschrieben oder waren nicht hier gespeichert." else null
        RecPhase.CANCELLED -> if (s.items.isEmpty()) "Bis zum Abbruch wurde nichts gefunden." else "Die Funde bis zum Abbruch kannst du speichern."
        RecPhase.FAILED -> "Die Daten ließen sich nicht auswerten. Bitte Datenträger prüfen und noch einmal versuchen."
        RecPhase.LOST -> "Die Suche ist nicht vollständig. Wurde der Datenträger abgezogen? Bitte wieder einstecken, diese Suche schließen und neu starten. Speichern geht erst danach."
        RecPhase.LIMIT -> "Mehr als ${RecCollector.MAX_ITEMS / 1000}.000 Funde passen nicht in die Liste. Für den Rest bitte mit weniger Dateiarten neu suchen."
    }

    fun progressLine(s: RecSearchState): String = listOfNotNull(
        if (s.steps > 1) "Schritt ${s.step.coerceAtLeast(1)} von ${s.steps}: ${s.stepLabel}" else s.stepLabel.ifEmpty { null },
        s.percent?.let { "$it %" },
        ProgressFormat.eta(s.etaSeconds).ifEmpty { null },
    ).joinToString(" · ")

    /** Zweite Zeile eines Funds. */
    fun details(f: RecFound): String = listOfNotNull(
        if (f.sizeBytes > 0) ProgressFormat.bytes(f.sizeBytes) else null,
        f.origin.label,
        f.folder?.takeIf { it.isNotBlank() }?.let { if (it == "/") "früher im Hauptordner" else "früher in: ${it.take(200)}" },
    ).joinToString(" · ")

    /** Art und Dateisystem eines Bereichs in einem Satz. */
    fun volume(v: RecVolume): String =
        "${v.label.take(60).ifBlank { "Ohne Namen" }}: ${v.fileSystem}, ${ProgressFormat.bytes(v.sizeBytes)}" +
            if (v.supported) "" else " (nur gründliche Suche)"
}
