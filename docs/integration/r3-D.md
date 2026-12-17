# r3-D (Flow-Button/Dienst)
- Kein Manifest-Wunsch.
- `FlowMenuBridge` (OverlayService.kt) ruft `FlowMenu.showDrag/dragMove/dragRelease` und `BrowserController.handleBack()` per Reflexion auf (baut auch, falls die Methoden fehlen). Sobald F/B sicher geliefert haben, kann V die Reflexion durch direkte Aufrufe ersetzen.
- Halten auf dem Button öffnet das Menü zum Ziehen nur, wenn LONG_PRESS = FLOW_MENU belegt ist; sonst bleibt "Halten + Ziehen = Button verschieben".
- Fenster-Zurück: `BackCatcher` fängt KEYCODE_BACK im Fenster ab (setzt Fokus des Fensters voraus; auf Gerät/Emulator ungeprüft).
