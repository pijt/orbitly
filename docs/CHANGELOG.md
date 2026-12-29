# Änderungsprotokoll

Hinweis: Nichts davon ist auf einem echten Gerät geprüft; CI = GitHub Actions (Emulator API 34).

## Runde 17 und 18 (nach `integration/r17-*.md`, `r18-*.md`)
- **Gelöschte Dateien wiederherstellen:** USB-Stick, SD-Karte und Abbild binär (FAT, exFAT und am Dateiinhalt), Reste im internen Speicher, zusätzlich über Shizuku. Liest nur, schreibt nie auf die Quelle.
- **Datenverlust behoben:** Ersetzen über Shizuku, Abbruch beim Entpacken, gleichnamige Dateien und Downloads, Papierkorb ohne Löschdatum, FTP-Abbruch. Die Galerie nutzt den System-Papierkorb.
- **Privat-Modus:** Browser-Tabs, Cookies, Downloads, schwebender Player, Spurwahl und Benachrichtigungen getrennt.
- **Wiedergabe:** läuft nach „Zurück“ weiter, wenn eingeschaltet; flache Leiste im Querformat.
- **Dateimanager:** Netzwerkdateien öffnen, Nachbardateien, Archive antippen, Suchtreffer markieren, nutzbar bei 200 % Schrift.
- **Button:** Aktion läuft nach der Aufnahme-Erlaubnis weiter, „Verwerfen“, Zuschnitt mit Griffen, langer Screenshot mit Stopp.
- **Fenster:** eigener Reiter je Fenster, Tastatur und Zurück für die App darunter.

## Runde 16 (geschrieben, nicht gebaut; nach `integration/r16-*.md`)
Bedienbarkeit, keine neuen Funktionen. Paket 10:
- **Privater Bereich:** sagt, was geschützt ist und was nicht; Muster werden erklärt, sehr weite Muster und Webseiten-Endungen fragen nach; „Vergessen“ und „Privaten Verlauf löschen“ nennen vorher, was gelöscht wird und was bleibt.
- **Lecks geschlossen:** Kopiertes im Privat-Modus landet nicht mehr im normalen Zwischenablage-Verlauf; „Vergessen“ erfasst auch besuchte Ordner, die Liste des schwebenden Players und gemerkte Tonspuren; „Privaten Verlauf löschen“ erfasst auch Browser-Verlauf und besuchte Ordner; ab Android 13 kein Vorschaubild in den letzten Apps.
- **Zwischenablage:** alles in einer scrollenden Liste, Rückfragen auch im schwebenden Fenster, Löschen und kürzere Aufbewahrung fragen nach.
- **Texteditor:** Speicherstand sichtbar, Schutz für geteilten Text und nicht darstellbare Zeichen, Suche springt zum Treffer.
- **Handbuch** neu geschrieben, Stand Runde 15.

## Runde 15 (geschrieben; nach `integration/r15-*.md`)
- **Privat-Modus (A, B):** getrennte Verläufe, Reiter, Lesezeichen und Datei-Zwischenablage; Sichtbarkeitsregeln für Dateien, Namensmuster und Webseiten; „Vergessen“ (automatisch und per Knopf).
- **Navigation (C, D):** „Weitere Apps“, Wischen zwischen Ansichten, einheitliches Zurück; im Dateimanager ◀ ▶ ▲ ✎ ⌄ mit Verlauf je Reiter und gemerkter Scroll-Position.
- **Auswahl-Modus (E, F):** Button sofort losziehen wählt Text, Bild oder einen Bereich, mit Aktionsleiste danach.

## Runde 14 (geschrieben; nach `integration/r14-*.md`)
- **Startansichten** für Dateimanager (A), Videoplayer (B, mit Fortsetzen-Karte und Einhandbedienung), Galerie (C) und Musik (D); eigene Start-Symbole und Aktionen zum Öffnen (E).
- Barrierefreiheit: Beschreibungen, Überschriften, Tippflächen ab 48 dp.

## Runde 13 (geschrieben; nach `integration/r13.md`)
- Aktionen „Schwebender Player“ und „Screenshot-Serie“; A-B-Schleife meldet die Zeit und endet beim Titelwechsel.

## Runde 11 (läuft)
Berichte `integration/r11-*.md` (A bis E, Downloads über die Job-Schicht, Suche/Prüfsummen im Hintergrund, Kapitel-Tasten, Flow-Menü-Editor, Medien-Editor/Viewer). Hier nicht erfasst, bis ein Lauf sie bestätigt. Emulator-Tests für die Oberfläche der Runden 5 bis 10: `Runde11SettingsTest`, `Runde11DialogsTest`, `Runde11FileManagerTest` (neu, nicht gelaufen); `SmokeTest` an die Kacheln angepasst.

## Stand der CI für Runden 5 bis 10 (nach `gh run list`, 14.12.2026)
- Grün: Runde 5, danach „Dateimanager: kompakterer Kopf …“, „Sortierung nach Seitenverhältnis“, „Einstellungen: installierte Version …“, „Test: fehlender assertTrue-Import“ und **„Mehrstufige Sortierung im Dateimanager“ (f8bfdfb, letzter grüner Lauf)**.
- Rot: alle Läufe ab „ZIP-Entpacker repariert, Download-Ordner wählbar“ bis einschließlich Runde 10. Im letzten abgeschlossenen roten Lauf: Emulator-Test `SmokeTest.startscreenZeigtAlleBereiche` (suchte Knöpfe, die seit der Kachel-Übersicht in den Bereichen stehen) und Unit-Test `MediaFolderFilterTest.scanVersteckteUndNomedia` (798 Unit-Tests, einer rot). Ein weiterer Lauf war beim Schreiben dieser Zeilen noch offen. **Runde 10 gilt damit nicht als grün.**

## Runde 10 (geschrieben und in zwei Commits integriert, CI rot, siehe oben; nach `integration/r10-*.md`)
- **Einstellungen (A, B, L):** Übersicht aus **Kacheln** in Gruppen (Einrichtung, Button und Bedienung, Apps, Allgemein), Bereich öffnet mit „‹ Zurück“ und Systemzurück; Suche in der Übersicht (Titel und Stichwörter). In den Bereichen Browser, Dateien, Player, Fenster, Flow-Button, Gesten ein Suchfeld „In diesen Einstellungen suchen“ und Gruppen (`SettingsFind.kt`). **Sprung in die Einstellungen** (`SettingsJump`, `MainActivity` `singleTop`): Zahnrad/Menüpunkt in Browser (Gruppe „darstellung“), Dateimanager, Player-Menü und Zwischenablage. Die Gruppen „downloads“, „inhalte“, „papierkorb“, „zugriff“, „untertitel“, „gesten“ werden von keiner Stelle angesprungen.
- **Player einzeln (C, L):** Launcher-Eintrag „Orbitly Player“ (`PlayerHomeActivity`, Alias `PlayerLauncher`) mit Startansicht: Datei öffnen, Medienbibliothek, Ordner durchsuchen, Ordner und Versteckte, „Zuletzt gespielt“ (max. 30). `VideoPlayerActivity.recordRecent` trägt auch per „Öffnen mit“ gestartete Medien ein.
- **Ordner und Versteckte (K, L):** Dialog „Ordner und Versteckte“ (Einbeziehen/Ausschließen, versteckte zeigen, `.nomedia` ignorieren), in Startansicht, Medienbibliothek („Filter“) und Player-Einstellungen; „Ordner abspielen“ und „Abspielen“ je Ordner. „Versteckte zeigen“ ist aus; dadurch blendet „Ordner durchsuchen“ Punkt-Namen jetzt standardmäßig aus.
- **Flow-Button-Steuerung (D):** `classifyRelease` als gemeinsame Wisch-Entscheidung für Dienst und Vorschau; zweiter Finger verwirft die Geste; Tick beim erkannten Wischen (`flow_haptic_swipe`, Standard an); `GesturePreviewBox` und Schalter in den Gesten-Einstellungen. Nicht per Touch-Test belegt.
- **Browser (E):** Tab-Übersicht (Titel, Adresse, ✕, „Neuer Tab“), Schnellzugriff-Zeile (Tabs, Suchen, Lesezeichen, Verlauf, Desktop, A−, Prozent, A+), Zoom pro Tab 50–300 % (Text-Zoom, nicht gespeichert), Desktop-Umschalter pro Seite, Suchtaste springt zum nächsten Treffer.
- **Dateimanager (F, H, L):** „Zuletzt geöffnet …“ im Orte-Menü (max. 30, nur lokal, nur normales Öffnen aus der Liste). Kopieren/Verschieben, Papierkorb, endgültig Löschen, Entpacken und ZIP laufen lokal als **Hintergrund-Aufgaben** (`JobRunner`, `JobService`, `JobListBar`, höchstens 2 gleichzeitig); Shizuku- und Netz-Wege bleiben bei `FileOpService`. Frage ab Android 13 nach `POST_NOTIFICATIONS`.
- **Job-Schicht (H):** `JobModel`, `JobRunner`, `JobService`, Aufgaben für Dateien, Prüfsummen, Duplikate/Ähnliches, Download und Medien-Umwandlung; `MediaEditorActivity` läuft über sie und überlebt das Schließen der Seite.
- **Player (G):** Kapitel (nur ID3-CHAP) als Menüpunkt „Kapitel (N)“; Menüpunkt „Wiedergabe-Einstellungen“ (Fortsetzen, Hintergrund-Wiedergabe, Verhalten am Ende, Sprungweite).
- **Viewer/Editor (I):** Editor-Schriftgröße A−/A+ (8–32, nicht gespeichert); Diashow-Knopf bei mehr als einem Bild (3 s, Umbruch am Ende).
- **Zwischenablage/Screenshot/Textauswahl (J):** Filter Alle/Angeheftet/Heute/7 Tage, Suche mit mehreren Wörtern (alle müssen vorkommen, Umlaute ohne Groß-/Kleinschreibung); Screenshot-Speichern gibt die Wasserzeichen-Kopie frei und meldet Fehlschlag; Text-Auswahl bildet Zeilen vor dem Sortieren.
- **Nicht gebaut (laut Berichten):** Drag-to-Item im Flow-Menü, Zwei-Fenster-Ansicht im Dateimanager, „Schneller Zugriff“ der Gesten (unklar, Frage an Nutzer), Kapitel aus MKV/MP4.

## Runde 9 (geschrieben; ZIP-Entpacker und Download-Ziel; Läufe ab f86a93f rot)
- **Entpacker (L):** ZIP-Entpacker repariert; bei Namensfehlern wird mit altem Zeichensatz erneut geöffnet (`ArchiveCharset`); Meldung „Die Datei ist kein gültiges ZIP-Archiv oder unvollständig.“ bei Endung .zip ohne ZIP. „Entpacken“ erscheint nur für zip, tar, gz, tgz (`.jar`, `.apk`, `.docx` nicht).
- **Download-Ziel (M):** Browser-Einstellungen: Zielordner (leer = Downloads/Orbitly), „Ordner wählen …“, „Standard“, „Vor jedem Download fragen“ (`DownloadTargetActivity`, Manifest-Eintrag steht). Standardordner bleibt beim DownloadManager.

## Runde 8 (geschrieben; Läufe teils grün, teils rot)
- **Duplikatfinder (I, J):** Vorschau, Ähnlichkeitssuche für Fotos, Videos (Modus fest/Minuten, Ausschnitt im 60-s-Raster) und Musik, Versatz „beginnt bei m:ss im längeren Video“. Die Suche löscht nie etwas.
- **Erweiterte und mehrstufige Sortierung (K):** Ähnlichkeit zur markierten Datei, Name ähnlich, Bitrate, Gleiche Dateien zusammen, Prüfsumme (Fortschritt, nur lokal); **Mehrstufige Sortierung** („Sortieren“-Menü, `fm_sort_chain`, Priorität per Pfeil, ab zwei Gliedern aktiv). Letzter grüner Lauf dieser Gruppe: f8bfdfb.

## Runde 7 (geschrieben, CI grün nach Test-Korrekturen)
- **Playlist-Start (G):** ab 51 Einträgen Übergabe per Token (`PlaylistHandoff`); Emulator-Test `PlaylistStartTest`.
- **Wiedergabeliste und Duplikatfinder im Dateimanager (H):** Auswahl als Wiedergabeliste („Abspielen (n)“), Anordnen im Dialog; „Duplikate finden“.

## Runde 6 (geschrieben, CI grün nach Test-Korrektur)
- **Sicherung (E):** Bereich „Sicherung“: alle Einstellungen als JSON sichern und wiederherstellen; Neustart-Hinweis; Netz-Passwörter müssen neu eingegeben werden.
- **Medienbibliothek (F):** „Ordner durchsuchen“ (liest über `LocalFiles`, braucht „Zugriff auf alle Dateien“; sonst „Ordner nicht lesbar“).
- Weitere Commits: Sortierung nach Seitenverhältnis (Dateimanager, Bibliothek: Videos); Debug-Schlüssel fest, `versionCode` = CI-Laufnummer (Update statt Neuinstallation); Version in „Info“.

## Runde 5 (CI grün)
- **Browser (A):** Kamera, Mikrofon und Standort für Webseiten: Rückfrage je Anfrage, danach Android-Laufzeitrecht (`BrowserPermissionActivity`); Manifest enthält CAMERA, RECORD_AUDIO, ACCESS_FINE/COARSE_LOCATION, `uses-feature` mit `required=false`.
- **Flow-Button (B):** Leerlauf greift nicht bei offenem Menü; weiches Andocken (160 ms).
- **Player (C):** Seitenverhältnis 16:9, 4:3, 21:9; „Informationen“ im Menü (Codec, Auflösung, Bildrate, Bitraten, Kanäle); Randzone 24 dp ohne Wischgesten.
- **Dateimanager (D):** versteckte Bereiche: Android/data und Android/obb über Shizuku mit Anleitung („Neu prüfen“, „Berechtigung anfragen“), Hinweis auf `.nomedia`, „N versteckte Einträge ausgeblendet“ mit „Zeigen“; „Pfad eingeben …“ und Schalter für versteckte Dateien im Orte-Menü; Schnittstelle `RemoteClient` (`NetClient.kt`) für SMB/SFTP: nur die Schnittstelle, die Klassen `SmbClient`/`SftpClient` gibt es nicht.

## Runde 4 (umgesetzt, CI grün: APK, ca. 496 Unit-Tests, Lint, Emulator mit 2 übersprungenen Tests; ein Zwischenablage-Test einmal flaky; nach `integration/r4-*.md`)
- **Fenster-Rahmen (B):** `WindowFrame.refreshBubbles()` für Akzentwechsel; `titleVisibleNow` (Verschiebezone nur bei sichtbarer Kopfzeile, setzt `MainWindowContent`); Größe ändern auch über die untere linke Ecke; `raiseToFront` bleibt bei Entfernen/Neu-Einfügen (Android ändert die Z-Reihenfolge von Overlay-Fenstern sonst nicht).
- **Flow-Menü (C):** `FlowMenuGeometry.shortLabel(text, maxChars)` (ganze Wörter); Fächer dreht sich bei Randlage.
- **Gesten (D):** Hinweistext `GestureTuning.dragHint`; stimmt für LONG_PRESS=FLOW_MENU nur, wenn der Dienst (Paket A) das Verschieben per Halten+Ziehen umsetzt.
- **Wiedergabedienst/Speicher (F):** stabiler Positionsschlüssel (`PositionKeys.stable`: Name, Größe, Dauer) mit Rückfall auf den Uri-Schlüssel; `allPositions()` enthält auch `s:`-Schlüssel (Bibliothek ignoriert sie). Die Activity nutzt den neuen Schlüssel und ruft `PlaybackService.start` in `onStart` auf (vom Prüfer angebunden).
- **Dienst (A):** `refreshBubbles()` bei Akzentwechsel, nur noch `WindowFrame.toggleFullscreen`; Halten+Ziehen verschiebt auch bei LONG_PRESS=FLOW_MENU, das Menü öffnet beim Loslassen ohne Bewegung (Ziehen-zum-Eintrag in einem Zug entfällt, `showDrag/dragMove/dragRelease` bleiben ungenutzt bestehen).
- **Player (E, G, H, I):** `launchMode=singleTop` mit `onNewIntent`; `PlayerEngine.preferSoftware` (Software-Dekoder zuerst; DTS/AC3 fehlt weiter); Tempo nur einmal im Menü; Dekoder-Texte ehrlich (`decoderLabel/decoderHint`); nicht unterstützte Spuren sichtbar („Codec nicht unterstützt“), Untertitel-Datei asynchron, gewählte Spur pro Datei (`track_prefs`, max. 300); schwebender Player über `PlayerEngine` (Audiofokus, Dekoder-Modus).
- **Dateimanager (J, K, L, M):** Netz-Tabs Kopieren/Ausschneiden/Einfügen, Neuer Ordner, Umbenennen, Löschen (`NetFileSources.mkdir/rename/delete`); Entpacken mit Konflikt-Dialog, Teil-Entpacken (`extractSelected`); Lesezeichen umbenennen/sortieren; `FmFolderPicker`; Ziehen-Auswahl; Rechte/Besitzer/Prüfsummen auch bei Shizuku; `FileOpService` (Vordergrunddienst `dataSync`) mit Geschwindigkeit/Restzeit; `FileClipboard` überlebt Prozess-Tod; Stapel-Umbenennen mit Rückgängig; Inhaltssuche (2 MB je Datei); Papierkorb-Aufbewahrung in Tagen (Einstellung, Auto-Leeren fehlt laut r4-M); Passwort-Verlust-Meldung (`passwordState`).
- **Browser (N, O, P):** Dateiauswahl (`FileChooserActivity`), JS-Dialoge, Berechtigungsanfragen der Seite (Inline-Dialog), `blob:`/`data:`-Downloads (`AbdBlob`), `tab.isSecure`; Eigene Suchmaschine (`%s`), Browserdaten löschen, Lesezeichen-Import/Export; `DownloadsActivity`; `DownloadReceiverActivity` nur http/https bis 2048 Zeichen.
- **Viewer/OCR/Zwischenablage (Q, S, T):** PDF-/Bild-Zoom, geteilter Text, Editor-Limit 1 MB Warnung/5 MB Ablehnung; gemeinsamer ML-Kit-Erkenner, Editor Drehen/Stummschalten; Zwischenablage: Alles löschen, Anheften, Aufbewahrung, Ausnahme-Apps, Logcat-Strom (nur mit Shizuku, ungeprüft).
- **Manifest (R):** `FOREGROUND_SERVICE_DATA_SYNC`, `FileOpService`, `FileChooserActivity`, `DownloadsActivity`, Filter `application/octet-stream` für .md/.log; FileProvider `root-path` nur noch `storage/`.
- **Halb verdrahtet geblieben:** zusammengeführter Papierkorb, `OpProgressBar` ungenutzt, Lesezeichen-Import nur aus der Zwischenablage, `EXTRA_SIBLINGS` nicht gesetzt (Blättern nur `file://`), Kamera/Mikrofon/Standort für Webseiten nicht im Manifest (seit Runde 5 eingetragen), Passwort-Prüfung nur beim Listing, `isSecure` ohne Anzeige.
- **Bewusst nicht umgesetzt:** SMB/SFTP/SSH, FFmpeg-Dekoder (DTS/AC3), Player-im-Dienst-Umbau, Reader-Modus, 7z/RAR, Handschrift-Gesten, Mehrfach-Screenshots, `strings.xml`-Auslagerung.
- **Cleartext unverändert:** `usesCleartextTraffic="true"` gilt für die ganze App.

## Runde 3 (umgesetzt, CI grün: APK, Unit-Tests, Lint, Emulator mit 2 übersprungenen Tests; Stand nach `integration/r3-*.md`)
- **Browser-Rahmen (A):** Kopfzeile und Tab-Reihe verschwinden im Lesemodus/bei Auto-Ausblenden; Größen-Griff als Streifen über dem Inhalt; „Titelleiste anzeigen“ blendet die Kopfzeile wirklich aus; Zahnrad öffnet die Einstellungen.
- **Browser (B, C):** Einblende-Streifen oben, `handleBack()` (Sheets/Suche → zurück → Tab schließen), Popup-Tabs schließen per `window.close()`, Vollbild-Video (`customView`), Suchleiste im Leistenblock, Einstellungs-Panel überlagert die Seite; Medien-Erkennung per Content-Type, Downloads mit Referer/User-Agent, Desktop-UA vor dem ersten Request, AdBlocker-Domainlogik mit Tests. Vollbild-Video und Streifen nur durch Code-Durchsicht geprüft.
- **Flow-Button (D):** `addView` abgesichert, Rotation, Wisch-Schwelle ohne feste Untergrenze (Regler wirkt), Flow-Menü per Halten-Ziehen-Loslassen (Reflexion im Aufruf ist entfernt, direkter Aufruf), Fenster-Zurück über `BackCatcher` (ungeprüft).
- **Fenster (E):** Andock-Abstand live, Transparenz live, Kugel folgt Akzentfarbe/Transparenz, Hilfetexte, „Auf Standard“ je Bereich, Bestätigung beim Löschen gemerkter Lagen.
- **Flow-Menü (F):** `FLOW_MENU` nicht als Eintrag wählbar, Auswahl per Ziehen, Größe/Radius einstellbar, Akzentfarbe, Beschriftung nie leer.
- **Gesten (G):** Doppeltippen ist ab Werk **Flow-Menü**; Hinweiszeile und Knopf „Empfohlene Belegung“; Regler-Texte korrigiert.
- **Player (H–K):** Schlaf-Timer/A-B laufen bei ausgeblendeter Leiste weiter, Verhalten am Ende, Helligkeit merken, Lautstärke bis 200 %, Dekoder-Wahl (HW/HW+/SW), Seek genau/Keyframe, PiP-Aktionen, Wiedergabedienst `PlaybackService` (MediaSession, Benachrichtigung), Symbole in der Leiste, Playlist-Ansicht, Tempo-Schritte ±0,05 mit einer Stufenliste (0,25–8x), Untertitel mit Zeichensatz-Erkennung, ASS-Formatierung, Kandidatenwahl.
- **Schwebender Player/Bibliothek (L):** ±10 s, Playlist, Fehleranzeige, Transparenz; Suche, Thumbnails, Audio/Video trennbar.
- **Dateimanager (M–Q):** BackHandler, Zustand überlebt Drehung, Tabs nach Neustart, Einstellungen live, „Auswahl umkehren“, getrennte „zuletzt benutzt“-Schlüssel, Kachelgröße, Infozeile, Wurzelnamen je Datenträger, Dateien-Zugriff-Status; sicheres Ersetzen, persistenter Papierkorb, Symlink-Schutz, Zip-Bomben-Limits, Streaming-Download/Upload (FTP/WebDAV).
- **Öffnen/Editor (R), Robustheit (S):** Editor-Speichern sicher mit Größenlimit, Rückfrage bei Änderungen; `addView`-Absicherung, Beschreibungen für Icon-Buttons, einheitliche Begriffe.
- **Zwischenablage im Hintergrund (T):** optionaler Shizuku-Weg (Schalter „Hintergrund-Erkennung über Shizuku“, Standard aus); nur der Log-Parser ist getestet.
- Offen laut Berichten (Runde 4 adressiert es): Long-Press-Direktauswahl und Ziehen-Auswahl im Dateimanager (Gesten in `FmEntry` fehlen), Prüfer V.

## Runde 2 (umgesetzt, CI grün)
- Browser: Kompaktmodus, Leisten beim Scrollen ausblenden, Vollbild beim Lesen, Tab-Leiste immer anzeigen; Einstellungen gegliedert
- Einstellungsgerüst: einklappbare Bereiche, Suche
- Panels: `FlowSettingsPanel`, `FlowMenuEditorPanel`, `WindowSettingsPanel`, `PlayerSettingsPanel`, `FileSettingsPanel`, Gesten-Einstellungen (Zeiten, Empfindlichkeit), Untertitel-Menü (`SubtitleMenuUi`)
- Player: Anzeigen (`PlayerHud`), Ausrichtung, Verhalten am Ende
- Medienbibliothek: Sortierung inkl. Dauer, Ansichten Ordner/Dateien/Zuletzt, Stream per URL
- Dateimanager: Sortierung nach Dauer/Auflösung/Typ/Erweiterung (`FileMeta`), Datei-Zwischenablage, „Öffnen mit“, Netzwerk-Verwaltung

## Runde 1 (umgesetzt, CI grün)
Flow-Button (Andocken, Transparenz, Größe, Position), Flow-Menü, Fenster (Größe, Kugel, Deckkraft), Gesten (Doppeltippen, 8 Richtungen), Einstellungen, Videoplayer, schwebender Player, Medienbibliothek, Dateimanager (Tabs, Operationen, Archive, Eigenschaften, Suche, FTP/WebDAV), Texteditor, Dokumentation.
