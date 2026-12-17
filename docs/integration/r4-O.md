# Runde 4, Paket O (Browser-Bedienung) – Wünsche und Stand

## Verdrahtet (kein Wunsch offen)
- `tab.onJsDialog` und `tab.onPermission` (N) sind in `BrowserController.wire` gesetzt; Anzeige als Inline-Dialog in `BrowserUi` (kein Dialogfenster, da Overlay-Fenster).
- `tab.onFileChooser` bleibt bewusst ungesetzt: der Tab startet selbst `FileChooserActivity` (Manifest-Eintrag siehe r4-N.md).

## BrowserSettingsUi.kt (nicht O, Besitzer unklar)
- Eigene Suchmaschine: `BrowserSettings.customSearch` (String), `BrowserSettings.updateCustomSearch(value): Boolean` (false = ungültig, muss `http(s)://` und `%s` enthalten, leer = aus). Bitte ein Textfeld "Eigene Suchmaschine (https://…/?q=%s)" ergänzen; Suche nutzt `BrowserSettings.searchTemplate()`.

## R / Hauptagent
- Lesezeichen-Import aus Datei braucht einen Dateiwähler (aus dem Overlay nicht möglich): derzeit Import aus der Zwischenablage (HTML-Text). Wunsch: transparente Activity mit `ACTION_OPEN_DOCUMENT` (text/html), die den Text an `BrowserStore.importBookmarksHtml(html)` gibt.
- Fehlende Android-Rechte (CAMERA, RECORD_AUDIO, ACCESS_*_LOCATION) fragt O nicht an (aus dem Dienst nicht möglich): der Tab lehnt dann ab.
- Bilder für Teilen/Betrachter liegen in `cacheDir/browser_bilder`, Export in `cacheDir/browser_export`; beides ist durch `<cache-path name="cache" path=".">` in `file_paths.xml` abgedeckt.
