# Runde 4, Paket L - Dateioperationen

## Manifest (Besitzer R)
- `<uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />` (`FOREGROUND_SERVICE` ist schon vorhanden, da `CaptureService`; sonst auch eintragen).
- Dienst:
  `<service android:name=".FileOpService" android:exported="false" android:foregroundServiceType="dataSync" />`
- `POST_NOTIFICATIONS` ist für Vordergrunddienste nicht Pflicht; ohne Erlaubnis läuft die Operation, die Benachrichtigung fehlt nur.

## Aufrufe (Besitzer J, `FileManagerActivity`)
- `onCreate`: `FileClipboard.init(applicationContext)` (Zwischenablage übersteht Prozess-Tod; max. 500 Pfade gespeichert).
- Lange Operation starten statt Coroutine im Activity-Scope:
  `FileOpService.launch(context, "Kopieren", { report -> FileOps.pasteClipboard(dest, shell, resolver::resolve, report) }, onDone = { result -> /* result == null: abgebrochen; sonst OpResult, läuft auf Main */ })`
  Rückgabe false = es läuft schon eine Operation. Gilt ebenso für `FileOps.trash/paste/pasteShell`.
- Anzeige: Compose-Zustand `FileOpTracker.running/title/progress`. Nicht-modal: `OpProgressBar()` (z. B. über der `PasteBar`), Abbrechen = `FileOpTracker.cancel()` (Standard im Composable).
- Der Konfliktdialog (`ConflictResolver`) braucht eine sichtbare Activity; im Hintergrund wartet die Operation auf die Antwort. Bei Abbruch (`ask` -> null) endet sie sauber.
- `OpProgress` hat neu `bytesPerSec`, `etaSeconds`, `detailLabel` ("12,3 MB/s · noch 1 min 5 s"); `OpProgressDialog` zeigt sie schon.
- Stapel-Umbenennen: statt `BatchRename.apply(dir, previews)` `BatchRename.applyWithUndo(dir, previews)` (liefert `List<UndoEntry>`, Anzahl = bisher `previews.count{changed && problem==null}`) und in den Rückgängig-Speicher legen; `FileOps.undo(list)` stellt wieder her. Die Liste enthält auch Zwischenschritte über temporäre Namen, das ist gewollt.
