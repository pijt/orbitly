# Regeln für die parallelen Agenten

Projekt: Orbitly (Android, Kotlin, Compose, minSdk 29, target 34). Repo-Wurzel: /home/claude/orbitly. Lies `CLAUDE.md` und `docs/KONZEPT.md`.

1. **Nur eigene Dateien** laut Tabelle in `docs/KONZEPT.md` schreiben. Fremde Dateien nie ändern. Brauchst du dort etwas: schreibe es in `docs/integration/<deine Nr>.md` (Manifest-Einträge, Gradle-Abhängigkeiten, Aufrufstellen, Strings). Der Hauptagent führt das zusammen.
2. **Kein `git commit`/`push`, kein Gradle**: es gibt kein Android-SDK. Du kannst nicht kompilieren, also **Code sehr sorgfältig prüfen**: vorhandene Signaturen mit `grep`/`Read` nachsehen, nur APIs verwenden, die es in den Abhängigkeiten gibt (Media3 1.4.1, Compose BOM 2024.09, minSdk 29). Keine erfundenen Methoden.
3. Der Code muss nach dem Zusammenführen bauen: gültige Imports, vollständige `when`-Zweige, keine doppelten Klassennamen (neue Klassen tragen eindeutige Namen aus der Tabelle).
4. **Strikt wörtlich**: nur Funktionen, die zu fooView (Flow-Button/Fenster), MX Player (Videoplayer) oder MiXplorer (Dateien) gehören und zu deinem Paket passen. Nichts darüber hinaus.
5. Reine Logik (Berechnung, Parsing, Sortierung) in testbare Funktionen ohne Android-Abhängigkeit auslagern; **schreibe dafür selbst Unit-Tests** in `app/src/test/java/app/orbitly/` (Dateiname `<Klasse>Test.kt`, JUnit4, Robolectric ist vorhanden).
6. Deutsche Texte, kurze, klare Kommentare nur wo nötig.
7. Am Ende: **Kurzbericht (max. 15 Zeilen)**: angelegte/geänderte Dateien, öffentliche Schnittstellen, Einträge in `docs/integration/<Nr>.md`, bekannte Unsicherheiten.
