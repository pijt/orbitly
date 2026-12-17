# Paket M (FileManagerActivity)
Umgesetzt: BackHandler (Auswahl -> Elternordner -> Tab schliessen -> beenden), rememberSaveable-Zustand (Tabs/Auswahl/Sortierung/Ansicht), Tab-Wiederherstellung (`FileSettings.restoreTabs`, eigene Schluessel `fm_open_tabs`/`fm_open_current`), StatFs pro Datentraeger im Hintergrund, Sortierung und `exists()` abseits des Hauptthreads, Einstellungen live (SharedPreferences-Listener + `FileSettings.version`), Knopf "Auswahl umkehren" (`FmSelection.invert`), "zuletzt benutzt" ueber `FmPrefs.loadLast*/saveLast*` + `FileSettings.notifyChanged()`.

## Offen bei N (FileManagerUi.kt, nicht M)
- Long-Press waehlt direkt aus (Kontextmenue ueber "⋮"), Ziehen zum Bereichsauswaehlen (`FmSelection.range` existiert, aber keine Geste in `FmEntry`).
- Wenn `FmSelectionBar` selbst "Umkehren" bekommt, kann M den eigenen Knopf entfernen.
