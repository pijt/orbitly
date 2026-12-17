# r3-G (Gesten)
- D (OverlayService): `swipeMin` (feste 2*slop-Untergrenze) bei Zeile ~382 entfernen. `AppSettings.swipeThresholdPx(slop)` liefert jetzt selbst 2*slop bei 100 % (wie bisher), skaliert mit der Empfindlichkeit und liegt nie unter slop. Dort `maxOf(swipeMin, ...)` durch den reinen Aufruf ersetzen, sonst wirkt der Regler oberhalb 100 % nicht.
- D: Doppeltippen ist jetzt ab Werk `FLOW_MENU`; `handleTap` (Zeile ~413) wartet damit standardmäßig auf das zweite Tippen. Das ist gewollt.
- Neu für andere: `AppSettings.applyRecommendedGestures(context)`, `AppSettings.flowMenuAssigned()`, `GestureTuning.RECOMMENDED`.
- Besitzer von `IntegrationPrefsTest.kt` (Zeile 59, `flowMenuIstOhneBedienungshilfeBelegbar`): erwartet noch `NONE` für DOUBLE_TAP, muss auf `GestureAction.FLOW_MENU` geändert werden, sonst rote CI.
