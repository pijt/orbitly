# Integration r9-L (Entpacker/ZIP)

Wünsche an fremde Dateien (nicht von Agent L geändert):

- `FileManagerUi.kt` (`FmLogic.ARCHIVE_EXTENSIONS`, Zeile ~141): "Entpacken" erscheint nur für `zip, tar, gz, tgz`. `.jar`, `.apk`, `.docx` usw. sind ZIPs und werden von `ArchiveTools.detect` (Magic-Bytes) erkannt, bekommen im Menü aber keinen Eintrag. Falls gewünscht: Endungen ergänzen. Wurde nicht geändert (keine Vorgabe).
- `FmLogic.isArchive` prüft nur die Endung: eine Datei `x.zip`, die kein ZIP ist, bekommt jetzt die Meldung "x.zip: Die Datei ist kein gültiges ZIP-Archiv oder unvollständig." (deutscher Grund).
