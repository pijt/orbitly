# Runde 4, Paket I – Wünsche

- **E (PlayerEngine):** `FloatingPlayer` baut den Player jetzt über `PlayerEngine(app, cfg.decoder, cfg.seekExact)` (Audiofokus, `handleAudioBecomingNoisy`, Dekoder-Modus). Konstruktor-Signatur bitte beibehalten (neue Parameter nur mit Standardwert), dann gilt E's Software-Dekoder-Auswahl automatisch auch im schwebenden Player.
- **F (PlayerStore):** `FloatingPlayer` nutzt `PlayerStore.savePosition/resumePosition/clearPosition` mit Schlüssel = `uri.toString()` (wie `VideoPlayerActivity.keyOf` heute). Wenn F/E den Schlüssel auf Name+Größe+Dauer umstellen, muss hier `FloatingPlayer.keyOf` und `MediaLibrary`-Positionsabgleich (`allPositions()` Schlüssel = Uri) mitziehen; bitte eine gemeinsame Funktion anbieten, ich stelle dann um.
- Keine Manifest-/Gradle-Änderungen nötig.
