# Runde 3, Paket N (Dateimanager-Oberfläche) – Aufrufwünsche für M

Alle neuen Parameter haben Standardwerte; nichts bricht.
- `FmItemActions(..., onOpenWith: ((FileItem)->Unit)?, onShare: ((List<FileItem>)->Unit)?, onBookmark: ((FileItem)->Unit)?, onCopyPath: ((FileItem)->Unit)? = null)`. Menü zeigt „Öffnen mit/Teilen“ nur bei Dateien, „Lesezeichen“ nur bei Ordnern. „Pfad kopieren“ ist immer da (ohne `onCopyPath` kopiert die UI selbst).
- `FmSelectionBar(..., onInvert: (() -> Unit)? = null, onRange: (() -> Unit)? = null)`; M: `onInvert = { selected = FmSelection.invert(items.map { it.path }, selected) }`, `onRange = { selected = FmSelection.fillBetween(items.map { it.path }, selected) }` (Knopf „Bereich“ erscheint ab 2 gewählten). Zusätzlich `FmSelection.range(all, from, to)` für Ziehen-Auswahl.
- `FmBreadcrumbBar(..., rootLabel = StorageRoots.label(source.root))`; Long-Press auf Segment kopiert Pfad.
- Getrennte Schlüssel: M soll beim Start `FmPrefs.loadLastSort(ctx)`/`loadLastGrid(ctx)` und beim Ändern `FmPrefs.saveLastSort/saveLastGrid` statt `loadSort/saveSort/loadGrid/saveGrid` nutzen (Zeilen ~576-578 der Activity). „Zurücksetzen“: `FmPrefs.resetLast(ctx)`. `loadSort/loadGrid` = Standardwerte (O) bleiben unverändert. Alle `save*` rufen `FileSettings.notifyChanged()`.
- Kachelgröße (`fm_grid_size`, 64..160, Standard 96) und Infozeile (`fm_info_fields`, Standard Größe,Datum,Dauer) liest `FmFileList` selbst (reagiert auf `FileSettings.version`); Umschalter im neuen Menü „Ansicht“ der `FmSortBar`. O kann `FmPrefs.saveGridSize/saveInfoFields` in die Einstellungen aufnehmen.
- Verhalten in `FmEntry`: Long-Press wählt direkt aus; bei aktiver Auswahl öffnet Long-Press auf einen gewählten Eintrag das Menü; „⋮“-Knopf in der Listenzeile öffnet es immer.
- Nicht umgesetzt: Ziehen zum Bereichsauswählen (Gestenlogik, nicht ohne Compiler abgesichert); `FileManagerDialogs.kt` unverändert.
