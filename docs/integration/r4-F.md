# r4-F Wünsche (Wiedergabedienst/Speicher)

## An E (VideoPlayerActivity)
- Positionen mit stabilem Schlüssel: `val sk = PositionKeys.stable(name, sizeBytes, player.duration)` und
  `store.savePosition(uriKey, pos, dur, sk)`, `store.resumePosition(uriKey, dur, sk)`, `store.clearPosition(uriKey, sk)`.
  Die Parameter sind optional, alte Aufrufe bleiben gültig (Uri-Schlüssel bleibt für die Medienbibliothek).
- Für Medientasten bei Vordergrund-Activity: `PlaybackService.start(...)` auch beim Start der Activity aufrufen
  (der Dienst besitzt die MediaSession; ohne Start gibt es keine Sitzung). Aktuell nur im Hintergrund-Fall gestartet.

## An R
- Keine Manifest-Änderung nötig.

## Hinweis
- `allPositions()` enthält nun auch stabile `s:`-Schlüssel (Bibliothek ignoriert sie, da kein Uri-Treffer).
