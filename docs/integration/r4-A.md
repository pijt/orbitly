# Runde 4, Paket A: Wünsche und Kontrakte

- Kontrakt B: `OverlayService` ruft `WindowFrame.refreshBubbles()` (Companion-Funktion, ruft `updateBubbleLook()` für `all()`) in `refreshFlowSettings()`. Fehlt sie, bricht der Bau.
- Kontrakt B: `OverlayService` nutzt nur noch `WindowFrame.toggleFullscreen()` und `WindowFrame.fullscreen`. Im Vollbild muss `saveBounds()` nichts speichern (ist so).
- Akzentwechsel: der Dienst reagiert auf den Pref-Schlüssel `accent` (AppSettings.setAccent schreibt ihn bereits).
- Paket D: Hinweis „Halten und ziehen verschiebt“ gilt jetzt auch bei LONG_PRESS = FLOW_MENU. Das Ziehen zum Menüeintrag in einem Zug (Halten, Ziehen, Loslassen auf Eintrag) entfällt; das Menü öffnet beim Loslassen ohne Bewegung (Antippen-Modus).
- Paket C: `FlowMenu.showDrag/dragMove/dragRelease` werden vom Dienst nicht mehr gerufen, bleiben aber bestehen.
