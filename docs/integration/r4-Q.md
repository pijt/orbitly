# r4-Q Viewer/Editor – Wünsche

- `OpenWith.open` / `FileManagerActivity` (Bilder öffnen): optional `ViewerActivity.EXTRA_SIBLINGS` (`ArrayList<String>` mit Uri-Strings der Bilder des Ordners, in Anzeigereihenfolge, inkl. des geöffneten Bildes) mitgeben und die Leserechte per `ClipData` (alle Uris) + `FLAG_GRANT_READ_URI_PERMISSION` erteilen. Ohne Extra funktioniert Blättern nur bei `file://`-Uris; FileProvider-Uris (`content://`) lassen den Ordner nicht erkennen.
- Manifest (R): keine Änderung nötig. `ACTION_SEND` mit `text/*` ist für `ViewerActivity` bereits deklariert; `EXTRA_TEXT` ohne `EXTRA_STREAM` wird jetzt als Textquelle geöffnet (nicht speicherbar).
- Editor: Größenlimit jetzt Warnung ab 1 MB, Ablehnung ab 5 MB (`TextEditorLogic.WARN_BYTES/MAX_BYTES`); `PaketRTest.sizeVerdict` entsprechend angepasst. `TextEditorScreen(uri: Uri?, sharedText: String? = null)` bleibt quellkompatibel.
