# Paket B (Runde 3) – Aufrufwünsche

- D (OverlayService): Fenster-Zurück ruft `browser.handleBack()` (`BrowserController`, liefert `true`, wenn etwas geschlossen/zurückgegangen wurde; `false` = Fenster darf schließen).
- C-Hooks (`onShowCustom`, `onHideCustom`, `onClose`) sind im Controller verdrahtet (`wire(tab)`).
- Neu im Controller (öffentlich): `sheet`, `panelOpen`, `findOpen`, `findText`, `customView`, `closeTab(tab)`, `closeFind()`, `hideCustomView()`, `handleBack()`; `BackLogic`/`BackStep` (Tests: `BackLogicTest`).
- Nicht getestet/kompiliert (kein SDK): Einblende-Streifen, Panel-Überlagerung, Vollbild-Video nur durch Code-Durchsicht geprüft.
