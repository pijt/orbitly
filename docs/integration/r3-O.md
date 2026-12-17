# Runde 3, Paket O (Datei-Einstellungen/Orte)
Neu/geändert (Signaturen bestehender Funktionen unverändert):
- `FileSettings.version: MutableIntState` (zählt bei jeder Änderung hoch; M liest `FileSettings.version.intValue`), `FileSettings.notifyChanged()`.
- `FileSettings.toggleHidden(context): Boolean`, `FileSettings.restoreTabs(context)` (Schlüssel `fm_restore_tabs`, Standard true).
- `FileSettings.allFilesAccess()`, `FileSettings.openAllFilesAccess(context)` (ActivityNotFoundException -> allgemeine Einstellungen).
- `StorageRoots.label(path)` (nutzt zuletzt ermittelte Datenträger, Fallback „Interner Speicher“), `StorageRoots.label(context, path)`; Logik `StorageLogic.labelFor`, `StorageLogic.volumeLabel`.
- Hinweis N/M: `FmPrefs.saveSort/saveGrid` bumpen `version` nicht; nach deren Aufruf `FileSettings.notifyChanged()` rufen.
- Manifest: `MANAGE_EXTERNAL_STORAGE` muss deklariert sein (sonst führt die Systemseite ins Leere).
