# r4-T – Zwischenablage

Umgesetzt (Dateien: ClipboardWatcher, ClipboardStore, ClipboardUi, ClipboardGrabActivity):
- Sensibel-Prüfung über den Roh-Schlüssel `android.content.extra.IS_SENSITIVE` (`ClipboardPolicy.isSensitive`), auch vor API 33.
- Verlauf: „Alles löschen“ (mit Rückfrage, Angeheftete bleiben), Anheften (DB-Version 2, Spalte `pinned`, `onUpgrade`), Aufbewahrung in Tagen (Standard aus), Ausnahme-Apps (Paketnamen).
- `ClipboardStore.addAsync` (eigener Thread); Watcher/GrabActivity speichern damit. `add()` bleibt synchron (Tests). `readClip/readAndReport(context, async=false)`.
- Shizuku-Weg: dauerhafter `logcat`-Strom (`-T <jetzt>`, Wiederaufbau nach 3 s) statt Abfrage alle 1,5 s; `ClipboardLogParser.consume`/`isNewer` (Jahreswechsel-sicher).
- Oberflächentexte nennen die Grenze von Android.

Keine Manifest- oder Fremddatei-Wünsche. Der Strom ruft `Shizuku.newProcess` per Reflexion selbst auf (wie `ShizukuBridge`), weil dessen `newProcess` privat ist; Wunsch an L (optional): öffentliche `ShizukuBridge.stream(command)`.

Getestet (Unit, nur CI-Lauf nötig): Roh-Schlüssel, Aufbewahrungsgrenze, Paketliste, Stempelvergleich, Strom-Parser, Anheften/Alles löschen (`ClipboardPolicyTest`).
NICHT geprüft, nur mit Shizuku auf echtem Gerät möglich:
- logcat-Strom über Shizuku (Berechtigung READ_LOGS, `-T`-Zeitformat, Wiederaufbau nach Shizuku-Neustart).
- Ob die „Denying“-Zeile beim Kopieren überhaupt entsteht und ob Android 14 den Start der Grab-Seite erlaubt.
- Ausnahme-Apps: Android nennt die Quelle nicht; verglichen wird mit der letzten Vordergrund-App der Bedienungshilfe (Näherung, nur bei aktiver Bedienungshilfe; nicht getestet).
- Aufbewahrung/Anheften in der Oberfläche (nur Logik getestet, keine Emulator-Prüfung).
Kompiliert wurde nichts lokal (kein SDK).
