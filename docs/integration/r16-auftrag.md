# Runde 16: Bedienbarkeit für Menschen – gemeinsamer Auftrag

Ziel: Vorhandene Funktionen so verbessern, dass Menschen sie ohne Vorwissen verstehen, sicher treffen und
Fehler rückgängig machen können. **Keine neuen Funktionen**, keine Funktion entfernen, keine Gesten umbelegen,
keine Voreinstellungen ändern.

## Woran jede Oberfläche gemessen wird
1. **Erreichbar:** Nichts liegt unter Status- oder Navigationsleiste, Kamera-Ausschnitt oder Tastatur
   (`statusBarsPadding`, `navigationBarsPadding`, `imePadding`; bei Listen `contentPadding`). Abstände nicht doppelt setzen.
2. **Treffbar:** Tippflächen mindestens 48 dp, Abstand zwischen gefährlichen und harmlosen Aktionen.
3. **Verständlich:** kurze, klare deutsche Texte; keine Fachwörter, Schlüsselnamen oder rohen Exception-Texte.
   Fehlermeldungen sagen, was passiert ist und was man tun kann.
4. **Sichtbarer Zustand:** Laden, leer, Fehler und fehlende Berechtigung sind unterscheidbar;
   leere Ansichten nennen den nächsten Schritt.
5. **Sicher:** endgültige Aktionen fragen nach und nennen, was betroffen ist; kein versehentlicher Datenverlust.
6. **Lesbar:** Theme-Farben statt fester Farben (hell/dunkel), funktioniert mit Schriftgröße 200 % und schmalem
   Display (320 dp): umbrechen oder scrollen statt abschneiden. Information nie nur über Farbe.
7. **Vorlesbar (TalkBack):** `contentDescription` für Symbol-Knöpfe, Rolle/Zustand bei Schaltern und Auswahl,
   Überschriften mit `heading()`; reine Zierde ohne Beschreibung.
8. **Einheitlich:** gleiche Aktion, gleiches Wort, gleiche Stelle (Schließen, Abbrechen, Löschen, Fertig).

## Regeln
- Erst den Code des eigenen Bereichs lesen, konkrete Mängel mit Datei:Zeile sammeln, die wichtigsten beheben.
  Nur echte Mängel; was gut ist, bleibt. Keine Umbauten ohne Nutzen für die Bedienung.
- Es gibt kein Android-SDK: **kein Gradle, kein git** (auch kein commit, stash, checkout). Gebaut wird später in der CI.
- Nur eigene Dateien ändern. Mängel in fremden Dateien in die Notiz schreiben. Neue Dateien sind erlaubt,
  neue Top-Level-Namen mit dem eigenen Präfix. Dateien direkt vor dem Edit frisch lesen, kleine Edits.
- Texte, die Tests prüfen (`grep` in `app/src/test` und `app/src/androidTest`), nur ändern, wenn nötig – dann den Test
  mitziehen. Prüfungen nie abschwächen, damit sie bestehen.
- Der versteckte Zugang zum privaten Bereich (`privateEntry`) bleibt erhalten und unsichtbar: kein Hinweis darauf,
  auch nicht in Hilfetexten oder TalkBack-Beschreibungen.
- Keine persönlichen Daten, Namen, Orte, Firmen in Code, Tests oder Notizen (öffentliches Repo).
- Kotlin: benannte Argumente statt Trailing-Lambda bei mehreren Lambda-Parametern; `@OptIn` für experimentelle APIs;
  kein `private set` neben einer `setX`-Funktion; alle Importe prüfen; nur Abhängigkeiten aus `app/build.gradle.kts`.
- Reine Logik, die neu entsteht, bekommt JUnit4-Tests in `app/src/test/java/app/orbitly/`.

## Ergebnis
Notiz `docs/integration/r16-<Nr>.md`: behobene Mängel (vorher → nachher, Datei), bewusst Gelassenes,
Mängel in fremden Dateien, was nur geschrieben und nicht geprüft ist. Der Abschlussbericht ist höchstens 25 Zeilen lang.
