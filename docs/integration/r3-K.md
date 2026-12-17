# r3-K (Untertitel)
Keine Manifest-/Gradle-Wünsche. Keine Aufrufänderungen nötig: `PlayerTracks.autoLoadSidecar(...)` sucht jetzt auch bei `content://` (MediaStore); `SubtitleMenu` zeigt Kandidaten, Zeichensatz, Versatz-Schritt (50/100/500 ms) selbst.
Neu: `PlayerTracks.findCandidates(context, uri)`, `SubtitleSource`, `loadExternalSubtitle(..., charsetName)` (neuer Parameter am Ende, Standard null = automatisch).
Grenzen: Bei `content://` sieht MediaStore .srt/.ass nur, wenn die App sie lesen darf (ab Android 11 meist nur mit Dateizugriff); sonst leere Liste. `.sub` nur MicroDVD-Text (kein VobSub), Bildrate 25 oder aus Kopfzeile.
Nicht auf dem Gerät getestet, nur Logik per Unit-Test (SubtitleCharsetTest).
