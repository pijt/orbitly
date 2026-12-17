# r4-B Wünsche

- A (OverlayService): bestehende Aufrufe `frame.titleBarVisible = ...` bleiben gültig (Einstellung). `titleVisibleNow` setzt `MainWindowContent` selbst (sucht den umgebenden `WindowFrame` über die View-Hierarchie); nichts zu tun. Nach Akzentwechsel `WindowFrame.refreshBubbles()` rufen.
- Neu: Größe ändern auch über die untere linke Ecke (gleiche `cornerPx`).
- `raiseToFront` bleibt bei Entfernen/Neu-Einfügen: Android kann die Z-Reihenfolge von Overlay-Fenstern sonst nicht ändern.
- FloatingPlayer (I): setzt `titleVisibleNow` nicht; dort gilt weiter `titleBarVisible`. Wenn die Kopfzeile dort ausblendbar wird, `root.titleVisibleNow` setzen.
