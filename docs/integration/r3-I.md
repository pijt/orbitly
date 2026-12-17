# Runde 3, Paket I: Player-Steuerleiste

Aufrufwünsche:
- **H (VideoPlayerActivity)**: `val features = remember { PlayerFeatureState() }`, in einem LaunchedEffect alle ~250 ms `features.tick(player)` (Zeitbasis `SystemClock.elapsedRealtime()`), und `PlayerControls(..., features = features)` übergeben. Ohne `features` tickt die Leiste selbst (alter Aufruf bleibt gültig).
- **PlayerEngine.kt (Besitzer H)**: `PlayerGestureMath.SPEEDS` soll auf die einzige Liste verweisen: `val SPEEDS get() = PlayerHudLogic.SPEEDS`. Hinweis: `nextSpeed` ist dort zyklisch (Test erwartet 8 -> 0.25), bleibt mit der Liste gültig.
- Die doppelte Textzeile unter der Leiste in VideoPlayerActivity (-/+ s, Pop-up, PiP) habe ich nicht angefasst.
