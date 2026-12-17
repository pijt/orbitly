# r4-P Wünsche (Downloads/Öffnen)

1. Manifest (R): neue Activity `.DownloadsActivity`, `android:exported="false"` (kein Intent-Filter), Theme wie andere Compose-Activities. Einstieg: `startActivity(Intent(context, DownloadsActivity::class.java))` (Browser-Menü „Downloads“ in O, optional Einstellungen).
2. Manifest (R): `OpenWith`/Viewer: Intent-Filter `ACTION_VIEW` + `application/octet-stream` für Textendungen (.md, .log) an ViewerActivity (`<data android:mimeType="application/octet-stream" />` mit pathPattern `.*\\.md`, `.*\\.log` o. ä., falls gewünscht).
3. `DownloadReceiverActivity` ist exportiert: akzeptiert jetzt nur ACTION_SEND (Text) und ACTION_VIEW, nur http/https, max. 2048 Zeichen; Manifest-Filter bleiben unverändert gültig.
4. N: blob:/data:-Brücke ruft `Downloader.saveBytes(context, bytes, name, mime): Uri?` (nicht auf dem Hauptthread bei großen Daten) bzw. `Downloader.saveDataUrl(context, dataUrl, name): Uri?`. Speichert über MediaStore nach Downloads/Orbitly, ohne Berechtigung (API 29+).
