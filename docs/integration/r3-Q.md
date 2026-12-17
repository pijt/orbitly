# r3-Q Archive/Netzwerk/Suche

Neue Schnittstellen (alte Signaturen unverändert, Standard = ersetzen, Limits 4 GB / 100 000):
- `ArchiveTools.extract/extractZip/extractTar/extractGz(..., options: ExtractOptions, progress)`; `ExtractOptions(limits, onConflict: (File)->ConflictAction, isCancelled)`; Abbruch wirft `ArchiveCancelledException`, Aufräumen automatisch.
- `FileManagerActivity` (Z. ~350): Aufrufwunsch: `ArchiveTools.extract(file, dir, ExtractOptions(onConflict = ..., isCancelled = ...)) { ... }` mit Konflikt-Dialog und Abbrechen-Knopf.
- `NetFileSources.download(conn, remotePath, localFile, progress, isCancelled, password = ...)` / `upload(conn, localFile, remotePath, ...)`: liefern `Result<Unit>`; Passwort kommt als letzter benannter Parameter (steht nicht in `NetConnection`). Aufrufwunsch: Datei-Manager soll sie beim Kopieren von/zu Netz-Quellen nutzen.
- `FileSearch.isDirLink`: Suche folgt lokalen Verzeichnis-Symlinks nicht.
- Offen (fremde Datei `FileOps.kt`, `sizeOf`): Größenberechnung folgt dort noch Symlinks; bitte `Files.isSymbolicLink` vor dem Abstieg prüfen.
