# Paket M (Runde 4): Netz / Archive / Suche / Einstellungen

## Neue Funktionen (exakte Namen)
- `NetFileSources.mkdir(conn: NetConnection, remotePath: String, password: String = ""): Result<Unit>` (FTP: MKD, WebDAV: MKCOL)
- `NetFileSources.rename(conn, fromPath, toPath, password = ""): Result<Unit>` (FTP: RNFR/RNTO, WebDAV: MOVE, `Overwrite: F`; vorhandenes Ziel -> Fehler "Ziel existiert bereits")
- `NetFileSources.delete(conn, remotePath, password = ""): Result<Unit>` (rekursiv; Wurzel wird abgelehnt)
- Hilfen: `NetFileSources.validateRemoteName(name): String?`, `childPath(dir, name)`, `isSafeRemotePath(path)`, `webDavDestination(...)`
- `NetConnectionStore.passwordState(id): PasswordState` (`NONE`/`OK`/`LOST`) und `netPasswordLostMessage(state): String?`
  - J: vor Netz-Operationen `LOST` prüfen und die Meldung anzeigen statt mit leerem Passwort zu verbinden. `password(id)` liefert bei LOST weiter `null`.
  - Verbindungsliste (`NetConnectionsUi`) zeigt die Meldung bereits selbst.
- `ArchiveTools.extractSelected(file, destDir, names: Set<String>, options = ExtractOptions(), progress = null): List<File>` (zip, tar, tar.gz; Ordnername wählt Inhalt mit; .gz -> `ArchiveException`). Eintragsliste ohne Entpacken: bestehendes `ArchiveTools.list(file)`. Hilfe `ArchiveTools.entrySelected`.
- Inhaltssuche (nur `LocalFiles`): `FileSearch.searchContent(source, startPath, query, filter = SearchFilter()): Flow<ContentMatch>`; Test-Variante `searchContentBlocking`. `ContentMatch(item, lineNumber, line)` mit `.folder` für „Ordner öffnen“. Limit 2 MB je Datei (`FileSearchContent.MAX_FILE_BYTES`), Binärdateien (NUL-Byte) übersprungen, Abbruch über Flow-Abbruch.
- Papierkorb-Aufbewahrung: `FileSettings.trashRetentionDays(c): Int` (0 = aus, Standard; Prefs-Schlüssel `fm_trash_days`), Einstellung im `FileSettingsPanel`. Reine Prüfung: `FileSettingsLogic.isTrashExpired(deletedAt, days, now)`.

## Wünsche
- **K (FileManagerDialogs, Suchdialog Zeile ~256):** Schalter „In Dateiinhalten suchen“ -> `FileSearch.searchContent`; Trefferliste mit Zeilennummer/-text und Aktion „Ordner öffnen“ (`match.folder`). Nur für lokale Quelle anbieten.
- **J:** Netz-Tab: Neu anlegen/Umbenennen/Löschen an `NetFileSources.mkdir/rename/delete` anbinden (Name vorher mit `validateRemoteName` prüfen, Pfad mit `childPath`). Archiv-Ansicht: `ArchiveTools.list` + `extractSelected`.
- **L (FileOps/Papierkorb):** Das Auto-Leeren selbst fehlt noch. Beim Öffnen/Start des Papierkorbs Einträge mit `FileSettingsLogic.isTrashExpired(deletedAt, FileSettings.trashRetentionDays(ctx))` endgültig löschen. Bis dahin ist die Einstellung wirkungslos.
