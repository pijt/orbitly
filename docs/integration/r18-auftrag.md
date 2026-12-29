# Runde 18: Nutzbarkeit, zweite Welle – gemeinsamer Auftrag

Es gelten die Maßstäbe und Regeln aus `r16-auftrag.md`, dazu:

- Grundlage: `r16-V1.md`, `r16-V2.md` (Vergleich) und die Notizen `r16-1.md` bis `r16-10.md`. Ziel: jede vorhandene Aufgabe
  mindestens so leicht wie beim Vorbild, möglichst leichter.
- Nur Punkte „verbessert Vorhandenes“. **Nicht bauen**, weil eine Entscheidung aussteht: Bereich über erkanntem Text/Bild
  aufziehen (V1 Nr. 1), Screenshots über die Bedienungshilfe (V1 Nr. 5), V1 Nr. 13 und 16–20, V2 Nr. 15–20,
  Inhalt der Sicherung, Löschen ohne Rückfrage bei abgeschalteter Bestätigung.
- **Reihenfolge im Paket:** erst Datenverlust und Privatsphäre, dann Abbrüche/fehlende Reaktion, dann Bequemlichkeit.
  Lieber wenige Punkte vollständig als viele halb.
- Fehler erst mit einem Test zeigen, soweit ohne Gerät möglich, dann beheben.
- Gleichzeitig arbeiten andere Agenten, auch an `Rec*`-Dateien (Wiederherstellung), `FileHomeUi.kt` und `FileHomeLogic.kt`: dort nichts ändern.
  Nur eigene Dateien ändern. `OverlayService.kt`, `AppSettings.kt` und `AndroidManifest.xml` sind geteilt: direkt vor dem Edit
  frisch lesen, kleine Edits nur im genannten Teil.
- Kein Gradle, kein git. Neue Top-Level-Namen mit Präfix aus dem Bereich plus eindeutiger Endung, vorher per grep auf Doppelte prüfen.
- Hilfsskripte nur unter `/tmp/r18-<Nr>/`.
- Notiz `docs/integration/r18-<Nr>.md`, Abschlussbericht höchstens 20 Zeilen, ehrlich: was lief, was ist nur geschrieben.

## Nach der Unterbrechung (gilt für Runde 17 und 18)
Alle Agenten wurden mitten in der Arbeit gestoppt. Zuerst den eigenen Stand prüfen: halbe Edits, fehlende Importe,
Aufrufe ohne Gegenstück. Danach die offenen Punkte in der vorgegebenen Reihenfolge fertigstellen. Sparsam arbeiten: gezielt lesen,
nichts doppelt tun. Notiz **früh** anlegen und fortschreiben, damit ein weiterer Stopp nichts kostet.
