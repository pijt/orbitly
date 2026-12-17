# Runde 4, Paket H: Spuren/Untertitel

Wünsche an E (`VideoPlayerActivity`), Aufruf auf dem Hauptthread:
- Beim Start statt `PlayerTracks.autoLoadSidecar(...)` (liest blockierend) `PlayerTracks.autoLoadSidecarAsync(context, player, uri)` verwenden.
- Gemerkte Wahl anwenden: bei erster `onTracksChanged` pro Datei `PlayerTracks.restoreChoice(context, player, key)` (key = Fortsetz-Schlüssel aus F; bei `false` nichts). Danach nicht erneut, sonst überschreibt es Nutzerwahl.
- `SubtitleMenu(..., trackKey = key)` mit demselben Schlüssel übergeben (Standard ohne Angabe: Video-URI als String). Das Menü speichert bei jeder Wahl selbst (`saveChoice`, Prefs `track_prefs`, max. 300 Einträge).
Hinweis: `PlayerTracks.audioTracks/subtitleTracks` liefern jetzt auch nicht unterstützte Spuren (`TrackOption.supported=false`, Label mit "Codec nicht unterstützt"); `select` ignoriert sie. Aufrufer, die die Listen selbst auswerten (z. B. G), sollten `supported` beachten.
