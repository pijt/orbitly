# r4-K (Dateimanager-UI) – Wünsche an J (FileManagerActivity)
Keine Manifest-/Gradle-Wünsche. Alle neuen Parameter haben Standardwerte, bestehende Aufrufe bleiben gültig.

1. Bereichsauswahl per Ziehen: im Aufruf von `FmFileList(...)` (ca. Zeile 714) zusätzlich
   `onSelectionChange = { newSet -> selected = newSet }` übergeben (Typ `(Set<String>) -> Unit`, erhält die komplette neue Auswahl; `selected` ist die vorhandene Auswahl-Variable). Ohne den Parameter bleibt alles wie bisher. Nur Listenansicht, nicht Raster.
   Nebenwirkung: mit dem Parameter öffnet langes Tippen auf einen schon gewählten Eintrag kein Menü mehr (Menü weiter über "⋮").
2. Eigenschaften bei Shizuku-Pfaden: `FilePropsDialog(d.item, shizuku = shizukuMode) { dialog = null }` (Zeile ~828). Zeigt dann Rechte/Besitzer/Gruppe über `stat` und Prüfsummen über `md5sum/sha1sum/sha256sum` (ohne Fortschritt).
3. Ordner-Wähler für „Kopieren/Verschieben nach…“:
   `FmFolderPicker(source: FileSource, startPath: String, onPick: (String) -> Unit, onDismiss: () -> Unit, places: List<FmPlace> = emptyList(), blocked: Collection<String> = emptyList(), title = "Zielordner wählen", confirmLabel = "Hier wählen")`
   - `FmPlace(label, path)` für Orte und Lesezeichen (J baut die Liste).
   - `blocked` = Pfade der zu verschiebenden Ordner (verhindert Auswahl in sich selbst).
   - Reine Logik: `FmFolderPickerLogic.foldersOnly/parentOf/canPick`.
Neu in `FileProps` (rein): `statCommand/parseStat/hashCommand/parseHashOutput`, blockierend: `detailsShell(path)`, `checksumShell(algo, path)`. `FileDetails` hat neue Felder `permsText/owner/group` (Standard null).
Grenzen (nicht auf dem Gerät geprüft, nur kompiliert/Unit-Test der Logik): Ziehen+Autoscroll, Shell-Befehle (`stat -c`, `du -sk`, `md5sum`) hängen von der Toybox des Geräts ab.
