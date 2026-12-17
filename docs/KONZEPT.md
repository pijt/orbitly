# Konzept: fooView-Bedienung, MX-Player-Videoplayer, MiXplorer-Dateihandling

Ziel (Nutzer): Funktionen und Bedienung näher an **fooView** (Flow-Button und Fenster), der **Videoplayer wie MX Player**,
das **Dateihandling wie MiXplorer**. Nur umsetzen, was zu diesen Vorbildern gehört; nichts anderes erfinden.

## Arbeitspakete (jedes Paket hat Besitzer-Dateien; nur dort schreiben)
| Nr | Bereich | Besitzer-Dateien (neu = N) |
|---|---|---|
| 1 | Flow-Button: Verhalten | `OverlayService.kt` (Button-Teil), `OverlayUi.kt`: Kanten-Andocken, Transparenz/Ausblenden im Leerlauf, Größe, Position merken, Ziehen |
| 2 | Flow-Menü (Schnellaktionen) | N `FlowMenu.kt`, N `FlowMenuModel.kt`: kreisförmiges/aufgefächertes Menü, belegbar |
| 3 | Fenster | `WindowFrame.kt`: Größe ändern, Minimieren zur Kugel, Andocken, Transparenz, mehrere Fenster |
| 4 | Gesten | `GestureModel.kt`, `AppSettings.kt` (nur Gesten/Flow-Felder), N `GestureSettingsUi.kt` |
| 5 | Einstellungen/Startseite | `MainActivity.kt`, `FloatTheme.kt`, N `SettingsUi.kt`: aufgeräumte fooView-artige Einstellungen |
| 6 | Player-Kern | N `VideoPlayerActivity.kt`, N `PlayerEngine.kt`: ExoPlayer, Tempo, Seitenverhältnis, Wischgesten (Helligkeit/Lautstärke/Suchen), Pinch-Zoom |
| 7 | Player: Untertitel/Tonspuren | N `PlayerTracks.kt`, N `SubtitleSupport.kt`: externe SRT/ASS/VTT, Spurwahl, Größe, Versatz |
| 8 | Player: Bedienung | N `PlayerControlsUi.kt`, N `PlayerStore.kt`: Sperre, A-B-Wiederholung, Fortsetzen, Playlist/Weiter, Hintergrund-Audio, Bild-in-Bild |
| 9 | Schwebender Player | N `FloatingPlayer.kt`: Video im verschiebbaren Overlay-Fenster |
| 10 | Dateimanager: Oberfläche | `FileManagerActivity.kt`, N `FileManagerUi.kt`: Tabs, Pfadleiste, Mehrfachauswahl, Sortierung, Listen-/Rasteransicht |
| 11 | Dateioperationen | N `FileOps.kt`, N `FileOpsUi.kt`: Kopieren/Verschieben/Löschen mit Fortschritt, Konflikte, Rückgängig |
| 12 | Archive | N `ArchiveTools.kt`: ZIP erstellen/entpacken, TAR/GZ lesen |
| 13 | Eigenschaften/Stapel | N `FileProps.kt`, N `BatchRename.kt`: Details, Prüfsummen (MD5/SHA), Stapel-Umbenennen |
| 14 | Speicherorte | N `StorageRoots.kt`, `FileSources.kt`: interner/externer Speicher, SD/USB, Lesezeichen, Papierkorb, Shizuku-Pfad |
| 15 | Suche/Vorschaubilder | N `FileSearch.kt`, N `Thumbs.kt`: Suche, Dateityp-Symbole, Vorschaubilder |
| 16 | Netzwerk | N `NetFileSources.kt`, N `NetConnections.kt`: FTP, WebDAV (reines Java/HTTP); SMB/SFTP nur wenn Bibliothek in `docs/integration/16.md` angefordert |
| 17 | Viewer/Editor | `ViewerActivity.kt`, N `TextEditor.kt`: Textbearbeitung, Bild/PDF-Feinheiten, „Öffnen mit“ |
| 18 | Medienbibliothek | N `MediaLibrary.kt`, N `MediaLibraryUi.kt`: Videos/Audio nach Ordnern (MX-Player-Startseite), öffnet Player-Kern |
| 19 | Tests | `app/src/test/...`, `app/src/androidTest/...`: Tests für **bestehende** Logik und für die Schnittstellen aus dieser Datei; neue Tests nur gegen vorhandenen Code |
| 20 | Prüfer/Integration | liest alle Ergebnisse nach den anderen, behebt Kompilierfehler und Widersprüche in fremden Dateien nur nach Rücksprache-Notiz in `docs/integration/20.md` |
| 21 | Doku | `docs/` (README.md, Benutzerhandbuch, Entwicklerdoku, Änderungsprotokoll) |

## Schnittstellen (verbindlich, damit parallel gebaut werden kann)
- Video öffnen: `VideoPlayerActivity.start(context, uris: List<Uri>, index: Int = 0)` (companion fun).
- Datei an Viewer/Player: Manifest-Intent-Filter ACTION_VIEW für `video/*`, `audio/*` auf `VideoPlayerActivity` (Eintrag in `docs/integration/6.md`).
- Dateiquellen: bestehendes `FileSource`/`FileItem` (siehe `FileSources.kt`) bleibt rückwärtskompatibel; Erweiterungen nur additiv.
- Flow-Menü: `FlowMenu.show(service: OverlayService, anchorX: Int, anchorY: Int)`; Einträge aus `FlowMenuModel.entries(): List<FlowEntry>` (`FlowEntry(id: String, label: String, action: GestureAction)`).
- Einstellungen: pro Paket nur eigene Schlüssel mit Präfix (`flow_`, `win_`, `player_`, `fm_`) in `AppSettings`/SharedPreferences.
- Texte: deutsch, direkt im Kotlin-Code (wie im Bestand).

## Regeln für alle
Siehe `docs/AGENTEN.md`.
