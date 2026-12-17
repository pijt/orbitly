# Konzept Runde 2: tiefer an fooView, MX Player und MiXplorer angleichen

Ausgangslage: Alles aus Runde 1 (`docs/KONZEPT.md`) ist gebaut und die CI ist grün (Build, Unit-Tests, Emulator-Tests).
**Grün muss grün bleiben.** Bestehende öffentliche Signaturen nicht brechen (vorher `grep` auf Aufrufer).

Aufgaben von Nutzer: weiter an die Vorbilder angleichen (Funktionen und Bedienung), jede Einstellung im Detail,
Sortieren im Dateisystem auch **nach Dauer der Medien**, **Kopieren und Einfügen**, **Öffnen von Medien**,
**Einstellungen im Player**, **Browser: kein Platz verschwenden, wenn er nicht gebraucht wird**.
Weitere Ergänzungen nur, wenn sie zu den Vorbildern gehören und in dein Paket passen.

## Pakete und Besitzer-Dateien (N = neu)
| Nr | Paket | Besitzer |
|---|---|---|
| 1 | Browser: Platz sparen | `BrowserUi.kt`, `BrowserController.kt`, `BrowserTab.kt`: Leisten blenden beim Scrollen aus, kompakte Adress-/Tableiste, Vollbild-Lesen, Tableiste nur bei >1 Tab, Fenster-/Titelrahmen nur wenn nötig |
| 2 | Browser: Einstellungen | `BrowserSettingsUi.kt`, `BrowserSettings.kt`: Schalter für Kompaktmodus, Leisten-Verhalten, Startseite, Suchmaschine, Desktop, Textgröße, Datenschutz – gegliedert |
| 3 | Flow-Button: Einstellungen | N `FlowSettingsUi.kt` (`FlowSettingsPanel()`), `OverlayUi.kt`: alle Optionen des Buttons wie in fooView (Größe, Form/Symbol, Transparenz, Andocken, Ausblenden, Vibration, Position merken, Verhalten bei Vollbild/Tastatur, Test-Vorschau) |
| 4 | Flow-Menü | `FlowMenu.kt`, `FlowMenuModel.kt`, N `FlowMenuEditor.kt` (`FlowMenuEditorPanel()`): Belegung per Oberfläche, Reihenfolge, Anzahl, Symbole/Beschriftung, Vorschau |
| 5 | Overlay-Dienst | `OverlayService.kt` (alles): mehrere Fenster gleichzeitig (Liste statt einem `windowView`), Doppeltippen/Wischen sauber, Lebenszyklus, Fenster-Wechsel |
| 6 | Fenster | `WindowFrame.kt`, N `WindowSettingsUi.kt` (`WindowSettingsPanel()`): Größe/Position merken, Andocken, Transparenz, Titelleiste, Vollbild, Fenster-Einstellungen |
| 7 | Gesten | `GestureModel.kt`, `GestureSettingsUi.kt`, `AppSettings.kt`: alle Gesten wie fooView, Empfindlichkeit, Zeiten, Beschreibung je Aktion |
| 8 | Einstellungs-Gerüst | `SettingsUi.kt`, `SettingsSections.kt`, `MainActivity.kt`: Gliederung, Suche in den Einstellungen, ruft die Panels `FlowSettingsPanel()`, `FlowMenuEditorPanel()`, `WindowSettingsPanel()`, `FileSettingsPanel()`, `PlayerSettingsPanel()`, `GestureSettingsSection()`, `BrowserSettingsSection()` auf |
| 9 | Player-Einstellungen | N `PlayerSettingsUi.kt` (`PlayerSettingsPanel()`), `PlayerStore.kt`: wie MX Player – Standardtempo, Suchschritt, Gesten ein/aus und Empfindlichkeit, Ausrichtung, Fortsetzen, Hintergrund, Standard-Seitenverhältnis, Bildschirm an, Untertitel-Standards, Lautstärke-Verstärkung (über 100 %, nur wenn mit `LoudnessEnhancer` machbar) |
| 10 | Player-Kern | `VideoPlayerActivity.kt`, `PlayerEngine.kt`: liest die Player-Einstellungen, Ausrichtung sperren, Zurück/Sperre, Fortsetzen, Streams per URL |
| 11 | Player-Bedienung | `PlayerControlsUi.kt`, N `PlayerHud.kt`: MX-Layout der Steuerleiste, Anzeigen für Helligkeit/Lautstärke/Suchen, Schnellmenü, Titel, Zeit/Restzeit |
| 12 | Untertitel/Tonspuren | `PlayerTracks.kt`, `SubtitleSupport.kt`, N `SubtitleMenuUi.kt`: Menü wie MX (Spur, Größe, Farbe, Versatz, Hintergrund), Tonspur-Menü |
| 13 | Schwebender Player | `FloatingPlayer.kt`: Bedienung, Größe merken, Tempo/Spur, Rückkehr |
| 14 | Medien öffnen/Bibliothek | `MediaLibrary.kt`, `MediaLibraryUi.kt`: Sortierung nach Name/Datum/Größe/**Dauer**, Ordner- und Dateiansicht, zuletzt gespielt, URL/Netzwerk-Stream öffnen, „Öffnen mit“ |
| 15 | Sortieren nach Dauer/Metadaten | `FileManagerUi.kt` (nur Sortier-/Anzeige-Teil), N `FileMeta.kt`: Dauer, Auflösung, Bitrate per `MediaMetadataRetriever` mit Cache und Hintergrundladen; Sortier- und Spaltenwahl `Dauer`, `Auflösung`, `Typ`, `Erweiterung` |
| 16 | Kopieren/Einfügen | `FileOps.kt`, `FileOpsUi.kt`, N `FileClipboard.kt`: Datei-Zwischenablage (Kopieren/Ausschneiden/Einfügen über Ordner und Tabs hinweg, Anzeige „n Elemente“), Einfügen-Leiste, Konfliktdialog, Fortschritt, Abbruch, Rückgängig, auch Shizuku-Quellen soweit möglich |
| 17 | Dateimanager-Aktivität | `FileManagerActivity.kt`, `FileManagerDialogs.kt`: Menüs und Aktionen wie MiXplorer (Auswahlleiste, Kontextmenü, Teilen, Öffnen mit), verdrahtet Pakete 15/16/18/19/20 |
| 18 | Dateimanager-Einstellungen | N `FileSettingsUi.kt` (`FileSettingsPanel()`), `StorageRoots.kt`, `FileSources.kt`: versteckte Dateien, Standardansicht/-sortierung, Papierkorb an/aus, Bestätigungen, Start-Ordner |
| 19 | Öffnen/Viewer | `ViewerActivity.kt`, `TextEditor.kt`, N `OpenWith.kt`: „Öffnen mit“ (Chooser, Standard-App merken), Medien aus Browser/Downloads/Dateimanager einheitlich öffnen, Dateityp-Erkennung |
| 20 | Netzwerk-Verwaltung | `NetConnections.kt`, `NetFileSources.kt`, N `NetConnectionsUi.kt`: Verbindungen anlegen/ändern/testen/löschen in der Oberfläche, Eintrag im Dateimanager |
| 21 | Doku | `docs/` (README, Handbuch, Entwicklerdoku, Changelog): auf **echten Stand** bringen (Runde 1 = umgesetzt, Runde 2 nach Berichten), Einstellungen vollständig beschreiben |
| 22 | Prüfer (danach) | alle Dateien; beginnt erst, wenn 1–21 fertig sind |

## Schnittstellen-Verträge (verbindlich)
- Panels (Compose, ohne Parameter): `FlowSettingsPanel()`, `FlowMenuEditorPanel()`, `WindowSettingsPanel()`, `FileSettingsPanel()`, `PlayerSettingsPanel()`.
- Einstellungen: SharedPreferences-Datei und Präfix je Paket (`flow_`, `win_`, `fm_`, `player_`, `browser_`); jedes Paket legt **Lese-Funktionen** an, die andere Pakete aufrufen (z. B. `PlayerSettings.defaultSpeed(context)`), und nennt sie im Bericht.
- Datei-Zwischenablage: `FileClipboard.items: List<String>`, `FileClipboard.cut: Boolean`, `FileClipboard.set(paths, cut)`, `FileClipboard.clear()`.
- Metadaten: `FileMeta.durationMs(path): Long?` (blockierend, gecacht), `FileMeta.durationMsCached(path): Long?`.
- Öffnen: `OpenWith.open(context, uri, mime, chooser: Boolean)`.
