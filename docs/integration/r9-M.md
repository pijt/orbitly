# Runde 9, Agent M: Download-Ziel

## Manifest-Wunsch (Besitzer R/Manifest)
Neue Activity, nicht exportiert, durchsichtig (zeigt nur den Dialog „Vor jedem Download fragen“):

```xml
<activity
    android:name=".DownloadTargetActivity"
    android:exported="false"
    android:excludeFromRecents="true"
    android:theme="@android:style/Theme.Translucent.NoTitleBar" />
```
Keine neue Berechtigung. Der Start aus dem Overlay-Dienst setzt voraus, dass die Overlay-Berechtigung erteilt ist (Hintergrund-Start).

## Umsetzung
- `BrowserSettings`: `downloadDir` (leer = Standard Downloads/Orbitly), `askBeforeDownload`, `lastDownloadDir`.
- `BrowserSettingsUi`: Pfadfeld, „Ordner wählen …“ (`FmFolderPicker` mit `LocalFiles`), „Standard“, Schalter „Vor jedem Download fragen“.
- `DownloadTarget.kt`: `DownloadTargetLogic` (cleanDir, uniqueName, initialDir, existingAncestor, ensureWritableDir), `DownloadPending`, `DownloadTargetActivity`.
- `Downloader`: `enqueue(..., dir, nameOverride, skipAsk)` und `saveBytes(..., dir, skipAsk)`; Standardordner bleibt auf dem alten Weg (DownloadManager bzw. MediaStore), eigener Ordner per `setDestinationUri(file://)` bzw. direktem Schreiben. Alle Aufrufer (Seite, Linkmenü, Bild, Teilen/Öffnen mit, blob:/data:) laufen darüber.
- `DownloadsActivity`: zeigt `COLUMN_LOCAL_URI` als Zielpfad (nur file://).
