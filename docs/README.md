# Orbitly

Android-App (Kotlin, Jetpack Compose, `app.orbitly`, minSdk 29, Ziel-SDK 34). Eigener Nachbau mit drei Vorbildern:

| Vorbild | Übernommen wird |
|---|---|
| **fooView** | Flow-Button (schwebender Button mit Gesten), Flow-Menü und Fenster |
| **MX Player** | Videoplayer |
| **MiXplorer** | Dateihandling (Dateimanager) |

Es wird nur umgesetzt, was zu diesen Vorbildern gehört (`KONZEPT.md` bis `KONZEPT4.md`).

## Stand (ehrlich, 14.12.2026)
- **Runde 1 bis 4:** umgesetzt, CI grün (APK, Unit-Tests, Lint, Emulator; 2 Emulator-Tests übersprungen, `@Ignore` in `ClipboardE2ETest`).
- **Runde 5 bis 9:** geschrieben und integriert. Letzter **grüner** CI-Lauf: „Mehrstufige Sortierung im Dateimanager“ (f8bfdfb). Alle Läufe danach (ZIP-Entpacker, Download-Ziel) sind rot.
- **Runde 10** (Kachel-Einstellungen, Suche/Sprung, Player einzeln, Ordnerfilter, Job-Schicht, Browser-Tabs, Kapitel u. a.): in zwei Commits integriert, **CI rot**. Letzter abgeschlossener roter Lauf: `SmokeTest.startscreenZeigtAlleBereiche` (Emulator; sucht Knöpfe, die seit den Kacheln in den Bereichen stehen) und `MediaFolderFilterTest.scanVersteckteUndNomedia` (Unit; 798 Tests, einer rot). Der Smoke-Test wurde angepasst, der Unit-Test ist offen; beides ist nicht per CI bestätigt.
- **Runde 11** läuft (`integration/r11-*.md`), hier nicht erfasst. Neu geschrieben, noch nicht gelaufen: Emulator-Tests `Runde11SettingsTest`, `Runde11DialogsTest`, `Runde11FileManagerTest` für die Oberfläche der Runden 5 bis 10.
- **Nichts wurde auf einem echten Gerät geprüft.** Es gibt kein lokales Android-SDK; geprüft wird nur in GitHub Actions (Emulator, API 34). „Kompiliert“ heißt nicht „funktioniert auf dem Gerät“.
- **Mehrere Fenster gleichzeitig:** im Code vorgesehen, nicht per Test belegt.
- **Cleartext:** Die App erlaubt unverschlüsselten HTTP-Verkehr (`usesCleartextTraffic="true"`) **für die ganze App**, nicht nur für einzelne Hosts. Offen so, bisher nicht geändert.

## Überblick
- **Einstellungen (R10):** Kacheln in Gruppen, Suche, Sprung aus den Apps, Sicherung als JSON (R6).
- **Bestand:** Screenshot (ganz, Bereich, lang), Bildschirmaufnahme, Text-Auswahl (Bedienungshilfe, sonst OCR/ML Kit), Zwischenablage-Verlauf, Browser (Tabs, Werbeblocker, Downloads, Übersetzen), Komprimieren/Schneiden.
- **Flow-Button/Fenster:** Gesten, Andocken, Transparenz, Flow-Menü (belegbar, per Ziehen wählbar), Fenster mit Kugel, Einstellungs-Panels.
- **Player:** ExoPlayer/Media3 1.4.1, Einstellungen, Untertitel-Menü, schwebender Player, Medienbibliothek, Wiedergabedienst (Hintergrund); R5 bis R10: Formate und Info, eigener Launcher-Eintrag „Orbitly Player“, Ordner und Versteckte, Kapitel (nur ID3), Wiedergabe-Einstellungen im Menü.
- **Dateimanager:** Tabs, Operationen, Archive, Netzwerk (FTP/WebDAV), Datei-Zwischenablage, Metadaten-Sortierung, Viewer, „Öffnen mit“; R5 bis R10: versteckte Bereiche (Shizuku), Wiedergabeliste, Duplikat-/Ähnlichkeitssuche, erweiterte und mehrstufige Sortierung, Zuletzt geöffnet, Hintergrund-Aufgaben (Job-Schicht).
- **Browser (R5 bis R10):** Web-Rechte (Kamera, Mikrofon, Standort), Download-Ziel, Tab-Übersicht, Schnellzugriff-Zeile, Zoom pro Tab.

## Bekannte Grenzen (Kurzfassung)
- **Zwischenablage im Hintergrund:** Ab Android 10 (auch 14) melden Änderungen nur Apps mit Fokus. Hintergrund-Erkennung geht nur über **Shizuku** (Logcat-Weg), auf dem Emulator nicht belegbar, auf echtem Gerät ungeprüft. Ohne Shizuku: Listener + Fokus-Weg.
- Bewusst nicht umgesetzt: SMB/SFTP/SSH (nur die Schnittstelle `RemoteClient` existiert), FFmpeg-Dekoder (DTS/AC3), Player-im-Dienst-Umbau, Reader-Modus, 7z/RAR, Handschrift-Gesten, Mehrfach-Screenshots, Auslagerung in `strings.xml`.
- FTP/WebDAV (auch Kopieren/Verschieben im Netz-Tab) wurden nie gegen einen echten Server getestet.
- DTS/AC3-Ton fehlt ohne Dekoder-Erweiterung.
- Halb verdrahtet in Runde 4: zusammengeführter Papierkorb über alle Datenträger, nicht-modale Fortschrittsleiste (`OpProgressBar`, ungenutzt), Lesezeichen-Import nur aus der Zwischenablage, `ViewerActivity.EXTRA_SIBLINGS` (Blättern nur bei `file://`), Passwort-Prüfung bei Netz-Operationen nur beim Listing, `tab.isSecure` ohne Anzeige in der Adressleiste.
- Bild-in-Bild und automatische Untertitel-Suche: Verhalten bei `content://` nur teilweise belegt.
Details: `BENUTZERHANDBUCH.md` (Abschnitt 13) und `ENTWICKLER.md` (Abschnitt 8).

## Dokumente
- `BENUTZERHANDBUCH.md` – Bedienung (Deutsch), alle Einstellungen mit Standardwerten
- `ENTWICKLER.md` – Architektur, Dateien, Schnittstellen, Status je Paket, Schlüssel, Tests/CI, Stolpersteine
- `CHANGELOG.md` – Änderungsprotokoll
- `KONZEPT.md` bis `KONZEPT4.md`, `AGENTEN.md` – Konzepte und Arbeitsregeln
- `integration/` – Übergabenotizen der Paket-Agenten (`r3-*.md` bis `r11-*.md`, je Runde und Paket)
