# r4-R: Manifest / Sicherheit

## Umgesetzt (AndroidManifest.xml, file_paths.xml)
- Berechtigung `FOREGROUND_SERVICE_DATA_SYNC` (Zweck: Dateioperationen im Hintergrund). Keine weiteren neuen Berechtigungen.
- `.FileOpService` (exported=false, `dataSync`; Kotlin ruft `startForeground(..., FOREGROUND_SERVICE_TYPE_DATA_SYNC)`). Datei vorhanden.
- `.FileChooserActivity` (exported=false, Translucent.NoTitleBar, excludeFromRecents). Datei vorhanden.
- `.DownloadsActivity` (exported=false, ohne Filter). Datei vorhanden.
- `VideoPlayerActivity`: `launchMode=singleTop` (Wunsch E; `onNewIntent` ist laut E umgesetzt).
- `ViewerActivity`: zusätzlicher VIEW-Filter `application/octet-stream` mit pathPattern `.*\.md` / `.*\.log` (Schemes content+file, Host `*`). Wunsch P.
- `file_paths.xml`: `root-path path="."` (ganzes Dateisystem) ersetzt durch `root-path path="storage/"` (nur `/storage/<Volume>`: SD/USB). Dateimanager teilt/öffnet weiter alle Volumes. Interne Pfade `files`/`cache` bleiben, da Bearbeitungs-/Export-Ausgaben dort liegen.

## Nicht geändert
- `usesCleartextTraffic="true"` bleibt (Vorgabe). Folge: HTTP-Seiten/Streams unverschlüsselt möglich; N zeigt HTTP-Hinweis (`tab.isSecure`). Im Handbuch benennen (U).
- Keine `network_security_config.xml` angelegt.
- Kamera/Mikrofon/Standort für Webseiten (r4-N): NICHT eingetragen, da "nur falls gewünscht"; Tab lehnt still ab. Entscheidung Nutzer.

## Zur Prüfung (V)
- Ob der octet-stream-Filter wirklich greift: content-URIs haben oft keine Endung im Pfad, dann greift er nicht (nur Dateien mit Endung im URI-Pfad). Nicht getestet. Er macht die App bei .md/.log in der "Öffnen mit"-Auswahl sichtbar; bei Bedarf wieder entfernen.
- file_paths: Andere Stellen, die `/storage/emulated/0` über `root-path` erwarten, gibt es nicht (external-path deckt das ab); `getUriForFile` kommt nur in FileManagerActivity vor. Ohne Emulator-Test: Teilen von einer SD-Karte nicht geprüft.
- Exportierte Komponenten (gegengelesen): MainActivity, MediaEditorActivity, ViewerActivity, VideoPlayerActivity, DownloadReceiverActivity, ShizukuProvider (Bibliothek). Eingabevalidierung nur bei DownloadReceiverActivity (P) bestätigt gelesen; Viewer/Player/Editor (Q/E) nicht von mir geprüft.
- Offene Wünsche an nicht vorhandene Klassen: keine.
- `READ_LOGS` (r4-T) bereits deklariert; `POST_NOTIFICATIONS` ist vorhanden, Laufzeitabfrage nicht von mir geprüft.
