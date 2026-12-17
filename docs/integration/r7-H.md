# r7-H (Wiedergabeliste + Duplikatfinder im Dateimanager)

Keine Manifest-Änderungen nötig. Es entstehen nur Compose-Dialoge innerhalb von `FileManagerActivity`. Der Player-Start läuft ausschließlich über `VideoPlayerActivity.start(context, uris, index)` mit FileProvider-Uris `${packageName}.files` (bestehender Provider).
