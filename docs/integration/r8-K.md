# r8-K (Erweiterte Sortierung im Dateimanager)

Wünsche an fremde Dateien:
- `SimilarFinder.scoreAgainst(reference: String, paths: List<String>, onProgress: (Int, Int) -> Unit = {_,_->}, isCancelled: () -> Boolean = { false }): Map<String, Int>` (Agent J) wird in `FileManagerActivity.kt` aufgerufen. Ich übergebe alle Dateien des Ordners inklusive der Referenz; Erwartung: Wert 0-100, bei Abbruch beliebiges Teilergebnis (wird verworfen). Fehlt die Funktion noch, kompiliert FileManagerActivity nicht.
- Keine weiteren Wünsche.

Mehrstufige Sortierung: keine Wünsche an fremde Dateien (Duplikatfinder- und Wiedergabelisten-Bildschirm unverändert).
