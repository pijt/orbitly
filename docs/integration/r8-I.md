# r8-I (Vorschau + Ähnlichkeits-Oberfläche im Duplikatfinder)

Keine Manifest-Änderungen. Der Player-Start läuft über `VideoPlayerActivity.start(context, listOf(FileProvider-Uri "${packageName}.files"), 0)`.

Annahmen zur Engine (Agent J), bitte prüfen:
- `SimilarGroup.offsetsSec[pfad]` = Sekunde im längeren Video, ab der die (kürzere) Datei beginnt. Die UI zeigt nur für Pfade mit Eintrag "beginnt bei m:ss im längeren Video". Bedeutet der Wert etwas anderes, bitte melden.
- Die UI ruft `SimilarFinder.images/videos/audio` mit den positionalen Argumenten laut Vorgabe auf; `onProgress` kommt aus dem IO-Thread, `isCancelled` liefert `!isActive`.
- Die UI filtert die Dateien vorab nach Typ (OpenType.classify) und übergibt nur Pfade.
