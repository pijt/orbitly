# Runde 3, Paket F (Flow-Menü)

Aufrufwunsch an D (`OverlayService.kt`, `openFlowMenu`):
- Beim Halten-Geste, die das Menü öffnet und bei der der Finger noch unten ist: `FlowMenu.showDrag(this, cx, cy)` statt `FlowMenu.show`.
- Bei jedem `ACTION_MOVE` des Buttons: `FlowMenu.dragMove(event.rawX, event.rawY)` (nur wirksam nach `showDrag`).
- Bei `ACTION_UP`: `if (FlowMenu.dragRelease()) { /* Aktion lief, nichts weiter */ } else { /* Menü bleibt zum Antippen offen */ }`.
- `FlowMenu.isShown()` unverändert; `FlowMenu.dismiss()` unverändert.

Neu in `FlowMenuModel` (nur additiv): `sizeDp()/setSizeDp`, `radiusDp()/setRadiusDp` (Schlüssel `flow_menu_size`/`flow_menu_radius`), `bubbleText(action, showLabels)`, `FlowMenuGeometry.hitIndex`.
Keine Manifest-/Gradle-Wünsche.
