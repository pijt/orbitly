# r3-E (Fenster)
- Keine Manifest-/Gradle-Wünsche.
- `WindowFrame.dockThresholdPx` ist jetzt `var` (öffentlich); Konstruktor-Aufrufe mit `dockThresholdPx = …` bleiben gültig.
- Neu: `WindowFrame.updateBubbleLook()` (Kugelfarbe aus `AppSettings.accent`); Wunsch an A/D: bei Akzentwechsel `WindowFrame.all().forEach { it.updateBubbleLook() }` aufrufen (sonst wirkt die neue Farbe erst beim nächsten Verkleinern).
- Titelleiste (`WindowFrame.titleBarVisible`) setzt das Panel nicht live; Wirkung auf offene Fenster macht A/D (Panel-Text sagt "beim nächsten Öffnen").
