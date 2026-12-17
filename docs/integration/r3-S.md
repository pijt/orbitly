# r3-S Wünsche

## An R (AndroidManifest.xml)
- `MediaEditorActivity`: `android:configChanges="orientation|screenSize|keyboardHidden|smallestScreenSize|screenLayout"` ergänzen. Ohne das wird die Activity bei Drehung neu erstellt, `DisposableEffect` bricht den laufenden Export ab (der Transformer läuft nur im Composable-Zustand) und `phase` springt zurück. Mit dem Eintrag bleibt der Export bestehen; `rememberSaveable` (uri, phase, Ergebnis) deckt zusätzlich Prozess-/Konfigurationsneustarts ab, ein laufender Export selbst überlebt eine Neuerstellung nicht.

## Hinweise
- Neue Hilfsfunktion `startSettingsSafely(context, intent, fallback)` in `SettingsSections.kt`; andere Dateien dürfen sie nutzen (z. B. FileSettingsUi für MANAGE_EXTERNAL_STORAGE).
- Begriffe: in `FlowSettingsUi.kt` steht noch "Deckkraft" ("Transparenz (aktiv): Deckkraft …", "Im Leerlauf: Deckkraft …") -> Besitzer E/Flow-Panel: auf "Transparenz" vereinheitlichen. Flow-Button "An den Rand andocken" vs. Fenster "Andocken an Bildschirmrand": Besitzer bitte angleichen.
