# r5-B (Flow-Button)
Gebaut (nur kompiliert/durchgesehen, nichts auf Gerät geprüft):
- Leerlauf (Transparenz/Randversteck) greift nicht bei offenem Flow-Menü (`FlowDock.mayGoIdle`).
- Weiches Andocken (160 ms) statt Sprung (`FlowDock.snapStep`, `ValueAnimator` in `OverlayService.snapToEdge`).
- Tests: `FlowDockSnapTest` in `FlowDockTest.kt`.
Offen (Entscheidung Nutzer): fooView-Art „Halten und zum Menüeintrag gleiten“ (`FlowMenu.showDrag/dragMove/dragRelease` vorhanden, ungenutzt) kollidiert mit „Halten + Ziehen verschiebt“. Nicht gebaut.
Keine Wünsche an fremde Dateien.
