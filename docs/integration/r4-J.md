# r4-J (FileManagerActivity)

Umgesetzt: Netz-Tabs Kopieren/Ausschneiden/Einfügen (Upload, Download, Server->Server über Cache; Ordner werden übersprungen), Netz Neuer Ordner/Umbenennen (`NetFileSources.mkdir/rename`), Löschen wie bisher, Entpacken mit `ExtractOptions` + Konflikt-Dialog + "In aktuellen Ordner", Lesezeichen umbenennen/nach oben/unten.

Wünsche (Klassen existieren noch nicht):
- K: `FmFolderPicker` (Orte + Lesezeichen, liefert Zielpfad) -> J ergänzt "Kopieren/Verschieben nach...". Bitte Signatur mitteilen, z. B. `@Composable fun FmFolderPicker(startPath: String, places: List<StorageRoot>, onPick: (String) -> Unit, onDismiss: () -> Unit)`.
- L: `FileOpService` (Start-API + Zustand `OpProgress`) -> J ersetzt `runOp` für lokale Operationen. Zusammengeführter Papierkorb über alle Datenträger/Shizuku: Funktion in `FileOps`, z. B. `FileOps.listTrashAll(context)`.
