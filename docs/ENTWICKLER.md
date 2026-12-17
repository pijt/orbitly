# Entwicklerdokumentation

Quellen: `app/src/main/java/app/orbitly/`. Texte deutsch, direkt im Kotlin-Code. Kein lokales Android-SDK; Prüfung nur in GitHub Actions (Emulator API 34). **Nichts auf echtem Gerät geprüft.**

**Status (Stand 14.12.2026, nach `gh run list`):** Runde 1 bis 4 umgesetzt und in der CI grün. Runde 5 bis 9 geschrieben und integriert; letzter **grüner** Lauf ist „Mehrstufige Sortierung im Dateimanager“ (f8bfdfb). Alle Läufe danach (ZIP-Entpacker, Download-Ziel, Runde 10) waren rot: im letzten abgeschlossenen Lauf `SmokeTest.startscreenZeigtAlleBereiche` (Emulator, danach angepasst, ungeprüft) und `MediaFolderFilterTest.scanVersteckteUndNomedia` (Unit, 798 Tests, einer rot, offen). Runde 11 läuft (`integration/r11-*.md`). Berichte: `integration/r4-*.md`, `r5-*` bis `r10-*`. Nichts auf echtem Gerät geprüft.

## 1. Architektur
- `OverlayService` (Button, `perform(GestureAction)`, mehrere Hauptfenster, `BackCatcher`), `OverlayUi` (`FlowDock`, `FlowPrefs`, `WinPrefs`, `MainWindowContent`), `WindowFrame` (+ `WindowGeometry`, `registry`), `OverlayBus`
- `GestureModel` (`Gesture`, `GestureAction`, `GestureTuning` inkl. `RECOMMENDED`), `AppSettings`; `needsAccessibility=true` nur für BACK, HOME, RECENTS, APP_SWITCH, QUICK_SETTINGS
- `FloatAccessibilityService`, `TextPicker`, `TextResultOverlay`, `CropOverlay`
- Zwischenablage: `ClipboardWatcher` (+ `ClipboardLogParser`, Shizuku-Log-Poller), `ClipboardStore`, `ClipboardUi`, `ClipboardGrabActivity`
- Aufnahme: `CaptureService`, `CaptureRequestActivity`, `LongScreenshot`, `ScreenshotStore`; `VoiceInputActivity`, `ShizukuBridge`
- Browser: `BrowserController` (`handleBack`, `closeTab`, `customView`), `BrowserTab` (`onShowCustom/onHideCustom/onClose`), `BrowserUi`, `BrowserStore`, `BrowserSettings(Ui)`, `AdBlocker`, `Downloader`, `DownloadReceiverActivity`
- Einstellungen: `MainActivity`, `SettingsUi`, `SettingsSections`, `FloatTheme`, Panels `FlowSettingsUi`, `FlowMenuEditor`, `WindowSettingsUi`, `GestureSettingsUi`, `PlayerSettingsUi`, `FileSettingsUi`
- Flow-Menü: `FlowMenu` (`show`, `showDrag`, `dragMove`, `dragRelease`, `dismiss`, `isShown`), `FlowMenuModel`
- Player: `VideoPlayerActivity`, `PlayerEngine` (`AspectMode`, `EndBehavior`, `PlayerGestureMath`), `PlayerControlsUi`, `PlayerHud` (`PlayerFeatureState`, `PlayerHudLogic.SPEEDS`), `PlayerStore` (`PlayerSettings`), `PlayerTracks`, `SubtitleSupport`, `SubtitleMenuUi`, `FloatingPlayer`, `PlaybackService`
- Medien: `MediaLibrary`, `MediaLibraryUi`, `MediaEditorActivity` (Media3 1.4.1)
- Dateien: `FileSources`, `FileManagerActivity`/`FileManagerUi`/`FileManagerDialogs`, `FileOps`/`FileOpsUi`, `FileClipboard`, `ArchiveTools`, `FileProps`, `BatchRename`, `StorageRoots`, `FileSearch`, `Thumbs`, `FileMeta`, `OpenWith`, `NetConnections`/`NetFileSources`/`NetConnectionsUi`
- Viewer: `ViewerActivity` (`SlideshowLogic`), `TextEditor` (`EditorFontLogic`)
- Runde 5–10 neu:
  - Einstellungen: `SettingsFind.kt` (`SettingsGroup`, `SettingsFindLogic`, `SettingsJump`, `SettingsSearchField`, `SettingsGroupBlock`, `SettingsJumpButton`), `SettingsSections.kt` (`SettingsTileGroup`, `SettingsTile`, `settingsSummary`, `settingsOrdered`), `BackupLogic`/`BackupUi` (`BackupIo`, `BackupPanel`)
  - Player einzeln: `PlayerHome.kt` (`PlayerHomeLogic`, `PlayerRecents`), `PlayerHomeUi.kt` (`PlayerHomeActivity`, Alias `PlayerLauncher`), `MediaFolderFilter.kt`/`MediaFolderFilterUi.kt` (`MediaFolderFilterDialog`, Prefs `mediafolderfilter`), `PlaylistHandoff`, Kapitel in `PlayerTracks.kt` (`ChapterLogic`)
  - Dateimanager: `FmRecents` (in `FileClipboard.kt`), `FmRecentDialog`, `FmSortChain.kt` (`FmCrit`) mit `FmChainDialog` (`FileManagerUi.kt`), erweiterte Sortierung (`FmSortExt`), `MediaPlaylistLogic/Ui`, `DuplicateFinderLogic/Ui`, `DupPreview`, `DupSimilarLogic`, `SimilarFinder/Images/Videos`, `ShizukuGuide`, `NetClient.kt` (`RemoteClient`, nur Schnittstelle)
  - Job-Schicht: `JobModel.kt`, `JobRunner.kt` (`JobRunner.shared`, höchstens 2 parallel), `JobService.kt` (`Jobs.submit`), `JobFileTasks.kt`, `JobAnalysisTasks.kt`, `JobDownloadTask.kt`, `JobMediaTask.kt`, `JobListBar` (`FileOpsUi.kt`)
  - Browser: `BrowserPermissions.kt` (`BrowserPermissionActivity`), `DownloadTarget.kt` (`DownloadTargetActivity`), Tab-Übersicht (`BrowserController.TAB_SHEET`), `BrowserLogic` (Zoom, Desktop)
  - Gesten: `GestureTuning.classifyRelease`, `FlowMenuGesturePreview.kt` (`GesturePreviewBox`, `GestureHapticSwitch`)
  - Zwischenablage: `ClipFilterMode`, `ClipboardSearch`; Screenshot: `ShiftMatcher`

## 2. Status je Runde
- **Runde 1** (Pakete 1–20): umgesetzt, CI grün; ohne SMB/SFTP.
- **Runde 2** (Pakete 1–22): umgesetzt laut `KONZEPT3.md` (CI grün). Alle Panels (`FlowSettingsPanel`, `FlowMenuEditorPanel`, `WindowSettingsPanel`, `PlayerSettingsPanel`, `FileSettingsPanel`), `SubtitleMenuUi`, `FileMeta`, `FileClipboard`, `OpenWith`, `NetConnectionsUi` existieren.

## 3. Status Runde 3 (CI grün; Berichte `integration/r3-*.md`)
| Paket | Inhalt | Stand |
|---|---|---|
| A | Browser-Fensterrahmen (`OverlayUi`) | Bericht r3-A: `titleBarVisible`-Parameter, Zahnrad; Verschiebezone bei Auto-Hide offen |
| B | Browser-Bedienung | Bericht r3-B: Streifen, Panel-Überlagerung, Vollbild-Video nur per Durchsicht |
| C | WebView/Downloads | Bericht r3-C: Hooks, `Downloader.enqueue(..., referer)`; Aufrufer können Referer optional übergeben |
| D | Dienst/Button | Bericht r3-D: Reflexion im Flow-Menü-Aufruf ist entfernt (direkte Aufrufe); `BackCatcher` ungeprüft |
| E | Fenster | Bericht r3-E: `dockThresholdPx` ist `var`; `WindowFrame.updateBubbleLook()` bei Akzentwechsel aufrufen (Wunsch an A/D); Titelleiste wirkt auf offene Fenster nicht live |
| F | Flow-Menü | Bericht r3-F |
| G | Gesten | Bericht r3-G: Doppeltippen = `FLOW_MENU`; `IntegrationPrefsTest` (Zeile ~59) muss `FLOW_MENU` statt `NONE` erwarten; `swipeMin` in D entfernen |
| H, I | Player-Kern/Leiste | Bericht r3-I: `PlayerFeatureState` (H erzeugt, `tick` ~250 ms); `PlayerGestureMath.SPEEDS` soll auf `PlayerHudLogic.SPEEDS` verweisen; Textzeile unter der Leiste in `VideoPlayerActivity` unberührt |
| J | Player-Einstellungen, Dienst | Bericht r3-J; `PlaybackService.start/stop`, Test `PlaybackServiceTest` |
| K, L | Untertitel, schwebender Player/Bibliothek | Code vorhanden (`SubtitleMenuLogicTest`, `FloatingPlayerTest`); kein eigener Bericht gefunden |
| M | `FileManagerActivity` | Bericht r3-M |
| N | `FileManagerUi` | **offen:** Long-Press-Direktauswahl, Ziehen-Bereichsauswahl (`FmSelection.range` ohne Geste), Kontextmenü-Erweiterung laut Bericht nicht bestätigt; kein Bericht |
| O | Datei-Einstellungen | Bericht r3-O (`FileSettings.version`, `toggleHidden`, `restoreTabs`, `StorageRoots.label`) |
| P, Q, R, S | Operationen, Archive/Netz, Öffnen/Manifest, Robustheit | kein `r3-*.md` gefunden; Stand nur aus Quellcode, nicht dokumentiert bestätigt |
| T | Zwischenablage im Hintergrund | Bericht r3-T: Parser getestet (`ClipboardLogParserTest`), Rest ungeprüft |
| U | Doku | Runde 4 nachgezogen |
| V | Prüfer | Runde 3: CI grün bestätigt |
Manifest (Besitzer R) enthält inzwischen `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `READ_LOGS`, `READ_MEDIA_VISUAL_USER_SELECTED`, `PlaybackService`; `MANAGE_EXTERNAL_STORAGE` ist deklariert. `READ_LOGS` kann die Lint-Warnung „ProtectedPermissions“ auslösen.

## 3a. Status Runde 4 (umgesetzt, CI grün)
| Paket | Stand laut Bericht |
|---|---|
| B | `WindowFrame.refreshBubbles()`, `titleVisibleNow`, Ecke unten links, `raiseToFront` unverändert (Begründung: Z-Reihenfolge nur durch Neu-Einfügen). Offen für A: `refreshBubbles()` nach Akzentwechsel rufen; FloatingPlayer setzt `titleVisibleNow` nicht |
| C | `FlowMenuGeometry.shortLabel`, Fächer-Drehung am Rand (Signatur von `layout()` unverändert); keine Wünsche |
| D | `GestureTuning.dragHint` setzt A-Punkt 4 (Verschieben bei LONG_PRESS=FLOW_MENU) voraus |
| F | `PositionKeys.stable(name, sizeBytes, duration)`; `savePosition/resumePosition/clearPosition` mit optionalem Stabil-Schlüssel; vom Prüfer in `VideoPlayerActivity` angebunden (Schlüssel + `PlaybackService.start` in `onStart`) |
| A | `refreshBubbles()` bei Akzent, nur `toggleFullscreen`; Halten+Ziehen verschiebt auch bei FLOW_MENU, Menü öffnet beim Loslassen; `showDrag/dragMove/dragRelease` ungenutzt; S-Wunsch: OCR-Skalierung aus Fenstergröße, `OcrEngine.release()` beim Dienstende |
| E | `singleTop` + `onNewIntent`, `PlayerEngine.preferSoftware`; Stabil-Schlüssel von F und `restoreChoice` (H) vom Prüfer angebunden |
| G, H | `PlayerHudLogic.decoderLabel/decoderHint`; `TrackOption.supported`, `autoLoadSidecarAsync`, `restoreChoice`, `saveChoice` (`track_prefs`) |
| I | `FloatingPlayer` über `PlayerEngine(app, decoder, seekExact)`, Schlüssel = URI-String |
| J | Netz-Tab Kopieren/Einfügen/mkdir/rename; Entpacken mit `ExtractOptions`; Lesezeichen; Wunsch `FileOps.listTrashAll` (Papierkorb zusammengeführt) offen |
| K | `onSelectionChange`, `FilePropsDialog(shizuku=)`, `FmFolderPicker`; Shell-Befehle (`stat`, `md5sum`) geräteabhängig |
| L | `FileOpService.launch`, `FileOpTracker`, `OpProgressBar` (ungenutzt), `FileClipboard.init`, `BatchRename.applyWithUndo` |
| M | `NetFileSources.mkdir/rename/delete`, `passwordState`, `extractSelected`, `FileSearch.searchContent`, `trashRetentionDays` (Auto-Leeren fehlt) |
| N, O, P | `FileChooserActivity`, `onJsDialog`, `onPermission`, `AbdBlob`, `isSecure` (ohne Anzeige), `customSearch`, Browserdaten löschen, `DownloadsActivity`, `Downloader.saveBytes/saveDataUrl` |
| Q | `EXTRA_SIBLINGS` (nicht gesetzt), `EXTRA_TEXT`, Editor 1/5 MB |
| R | Manifest: `FOREGROUND_SERVICE_DATA_SYNC`, `FileOpService`, `FileChooserActivity`, `DownloadsActivity`, `singleTop`, octet-stream-Filter (greift nur mit Endung im URI-Pfad), `root-path storage/`; keine CAMERA/RECORD_AUDIO/LOCATION |
| S, T | gemeinsamer ML-Kit-Erkenner; `ClipboardPolicy`, `addAsync`, Logcat-Strom (nur Shizuku, ungeprüft), DB-Version 2 (`pinned`) |
| U | dieser Stand |
| V | Prüfer: CI grün; halb verdrahtet: Papierkorb zusammengeführt, `OpProgressBar`, Lesezeichen-Import nur Zwischenablage, `EXTRA_SIBLINGS`, Web-Rechte im Manifest (seit Runde 5 erledigt), Passwort-Prüfung nur beim Listing, `isSecure`-Anzeige |
Bewusst nicht umgesetzt: SMB/SFTP/SSH, FFmpeg-Dekoder (DTS/AC3), Player-im-Dienst-Umbau, Reader-Modus, 7z/RAR, Handschrift-Gesten, Mehrfach-Screenshots, `strings.xml`.
Mehrere Hauptfenster gleichzeitig: im Code vorgesehen (`registry`), nicht per Test belegt. FTP/WebDAV nie gegen echten Server getestet; DTS/AC3 ohne Erweiterung fehlt.

## 3b. Status Runde 5 bis 10 (nach `integration/r5-*.md` bis `r10-*.md`)
Abkürzung: „CI“ = letzter Lauf, in dem der Stand enthalten war. Nur Runde 5 und die Läufe bis f8bfdfb sind grün.
| Runde/Paket | Inhalt | Stand |
|---|---|---|
| 5 A | Web-Rechte: `BrowserPermissionActivity` fragt nach der Seiten-Rückfrage die Laufzeitrechte; Manifest hat CAMERA, RECORD_AUDIO, ACCESS_*_LOCATION, `uses-feature` optional | CI grün; Verhalten mit echter Seite ungeprüft |
| 5 B | `FlowDock.mayGoIdle`, `snapStep`, Andocken 160 ms | Unit-Test `FlowDockSnapTest`; Gleiten zum Menüeintrag bleibt offen (Entscheidung Nutzer) |
| 5 C | Seitenverhältnisse 16:9/4:3/21:9, `infoLines` + Menüpunkt „Informationen“, `inEdgeGuard` (24 dp) | `PlayerR5CTest` |
| 5 D | `ShizukuGuide`, Android/data und Android/obb über Shizuku, `.nomedia`-Hinweis; kein SAF-Ersatz (ab Android 11/13 gesperrt) | `HiddenAccessTest`; Shizuku-Wege ungeprüft |
| 5 | `NetClient.kt`: `RemoteClient`/`RemoteEntry`/`RemoteException`, **keine** `SmbClient`/`SftpClient` | nur Schnittstelle |
| 6 E | Sicherung: `BackupLogic`, `BackupIo`, `BackupPanel`; `BackupIo.write` lädt `AppSettings` neu, andere Stores erst nach Neustart | `BackupLogicTest`; Datei-Auswahl nie per Test bedient |
| 6 F | Medienbibliothek „Ordner durchsuchen“ über `LocalFiles.list` | braucht Dateizugriff |
| 7 G | `PlaylistHandoff` ab 51 Uris (`MAX_INLINE`) | `PlaylistStartTest` (Emulator) |
| 7 H | Wiedergabeliste (`MediaPlaylistDialog`), Duplikatfinder-Dialog, nur Compose in `FileManagerActivity` | `MediaPlaylistLogicTest`, `DuplicateFinderLogicTest`; Oberfläche ohne Screenshot |
| 8 I, J | Duplikatfinder: Vorschau, `SimilarFinder.images/videos/audio/scoreAgainst`, `SimilarGroup.offsetsSec` (nur Vielfache von 60 s bei „Ausschnitt“) | `DupSimilarLogicTest`, `SimilarLogicTest`, `DuplicateFinderLogicTest`; Verhalten mit echten Medien ungeprüft |
| 8 K | `FmSortExt.ADVANCED`, `FmSortChain` (Format `KEY:A,KEY:D`, Schlüssel `fm_sort_chain`), `FmChainDialog` | `FmSortChainTest`, `FmSortExtTest`; Dialog neu mit `Runde11DialogsTest` (nicht gelaufen) |
| 9 L | `ArchiveCharset.openZip` (Zeichensatz-Rückfall); `FmLogic.ARCHIVE_EXTENSIONS` nur zip/tar/gz/tgz (Wunsch: `.jar` usw.) | CI rot ab diesem Commit (Ursache dort nicht gesondert belegt) |
| 9 M | `downloadDir`, `askBeforeDownload`, `lastDownloadDir`; `DownloadTargetLogic`, `DownloadTargetActivity`, `Downloader.enqueue(..., dir, nameOverride, skipAsk)` | Manifest-Eintrag steht; Start der Activity aus dem Overlay braucht das Overlay-Recht |
| 10 A | Kachel-Übersicht, `CollapsibleSection` ungenutzt (`toggled` bleibt für `SettingsSearchTest`) | `SettingsUiTest`; Emulator neu in `Runde11SettingsTest` |
| 10 B, L | Suche im Bereich, Sprung (`settings_section`, `settings_group`), `MainActivity` `singleTop` | `SettingsFindTest`; Gruppen „downloads“, „inhalte“, „papierkorb“, „zugriff“, „untertitel“, „gesten“ ohne Einstiegspunkt; Viewer/Editor ohne Sprung |
| 10 C, L | `PlayerHomeActivity`, Alias `PlayerLauncher`, Icon `ic_player`, `recordRecent` | `PlayerHomeTest`; Emulator neu |
| 10 D | `classifyRelease`, `effectiveSwipePx`, `GestureHaptics`, Zustand `IGNORED` im Dienst | `GestureControlR10Test`; Touch auf Gerät/Emulator nicht geprüft, `awaitEachGesture`-Vorschau am riskantesten |
| 10 E | Tab-Übersicht, Schnellzugriff-Zeile, `zoomOverride` je Tab, `toggleDesktop` | `BrowserR10ETest`; Emulator neu (`Runde11DialogsTest`) |
| 10 F | `FmRecents` (max. 30, `fm_recent_files`), `FmRecentDialog` | `FmRecentsTest`; Emulator neu |
| 10 G | `ChapterLogic`/`ChapterSource` (nur ID3-CHAP), `PlayerQuickSettingsDialog` | `PlayerR10GTest`; Risiko: `ChapterFrame`-API in Media3 1.4.1 |
| 10 H, L | Job-Schicht, `runJob`/`jobResolver` im Dateimanager, `MediaJobs` im Editor | `JobRunnerTest`, `JobTasksTest`, `JobMediaLogicTest`; Oberfläche neu in `Runde11DialogsTest` (Jobs) |
| 10 I | `EditorFontLogic`, `SlideshowLogic` | `ViewerEditorR10Test` |
| 10 J | `ClipboardSearch`, `ClipFilterMode`, `ShiftMatcher`, `ScreenText.join` | `ClipboardFilterTest`, `ShiftMatcherTest`, `ScreenTextTest`; keine Emulator-Tests |
| 10 K | `MediaFolderFilter`, `MediaFolderScan` (liest per `java.io.File`, ohne „Alle Dateien“ leer) | `MediaFolderFilterTest.scanVersteckteUndNomedia` zuletzt **rot** |

## 4. Schnittstellen
- Video: `VideoPlayerActivity.start(context, uris, index = 0)`; Wiedergabedienst: `PlaybackService.start(context, title)` / `stop(context)` (liest `VideoPlayerActivity.current?.player`).
- Flow-Menü: `FlowMenu.show(service, x, y)`, `showDrag(service, x, y)`, `dragMove(rawX, rawY)`, `dragRelease(): Boolean`; `FlowMenuModel.entries()`, `sizeDp/radiusDp`, `bubbleText`.
- Browser: `BrowserController.handleBack(): Boolean`, `closeTab(tab)`, `customView: MutableState<View?>`.
- Gesten: `AppSettings.applyRecommendedGestures(context)`, `flowMenuAssigned()`, `AppSettings.swipeThresholdPx(slop, percent)`.
- Dateien: `FileSettings.version` (State), `notifyChanged()`, `toggleHidden`, `restoreTabs`, `allFilesAccess`, `openAllFilesAccess`; `StorageRoots.label(path)`; `FileClipboard.set/clear`; `FileMeta.durationMsCached`; `FileOps.listTrash/restore/emptyTrash`; `NetFileSources.download/upload`.
- Öffnen: `OpenWith.open(context, uri, mime, chooser)`.
- Player-Lesefunktionen in `PlayerSettings` (siehe Abschnitt 5).

## 5. Einstellungsschlüssel und Standardwerte
| Datei | Schlüssel (Standard) |
|---|---|
| `orbitly_prefs` | Flow: `flow_size_dp` (56; 32–96), `flow_dock` (an), `flow_alpha` (1), `flow_idle_alpha` (0,4), `flow_idle_delay_ms` (3000, min 500), `flow_idle_hide` (0,5; 0–0,6), `flow_remember_pos` (an), `flow_pos_left/x/y`, `flow_shape` (circle), `flow_symbol` (dot), `flow_vibrate` (an), `flow_vibrate_ms`, `flow_hide_keyboard` (aus). Gesten: `gesture_<Name>`, `flow_eight_directions` (aus), `flow_double_tap_ms` (300; 150–600), `flow_long_press_ms` (400; 200–1000), `flow_swipe_sensitivity` (100; 50–200). Fenster: `win_alpha` (1), `win_dock` (an), `win_dock_threshold_dp` (24; 0–80), `win_titlebar` (an), `win_remember_bounds` (an), `win_bounds_<Typ>`. Allgemein: `theme`, `accent`, `auto_hide` (an), `watermark` (aus), `confirm_screenshot` (aus), `hide_during_recording` (an) |
| `orbitly_flow` | `flow_entries`, `flow_menu_labels` (an), `flow_menu_layout` (AUTO), `flow_menu_size` (64; 40–96), `flow_menu_radius` (110; 70–200) |
| `fm_prefs` | `fm_sort_key` (NAME), `fm_sort_asc` (an), `fm_grid` (aus), `fm_grid_size` (96), `fm_info_fields`, `fm_show_hidden` (aus), `fm_trash_enabled` (an), `fm_confirm_delete` (an), `fm_start_dir` (leer), `fm_folders_first` (an), `fm_size_unit` (AUTO), `fm_restore_tabs` (an), `fm_open_tabs`, `fm_open_current`, `fm_last_sort_key/asc`, `fm_last_grid` |
| `player_store` | `player_pos_<Uri>` (Runde 4: zusätzlich stabile `s:`-Schlüssel, max. 500 Einträge laut Konzept), `player_resume` (an), `player_background_audio` (aus), `player_default_speed` (1), `player_seek_step_s` (10), `player_gestures`, `player_gesture_brightness/volume/seek` (an), `player_sens_brightness/volume/seek` (1), `player_orientation` (VIDEO), `player_aspect` (FIT), `player_keep_screen_on` (an), `player_sub_size` (0,0533), `player_sub_color` (weiß), `player_sub_autoload` (an), `player_double_tap` (SEEK_ZONES), `player_volume_boost` (100; max 200), `player_end_behavior` (next; Fallback `player_repeat_all`), `player_decoder_mode` (HW), `player_remember_brightness` (aus), `player_seek_exact` (aus) |
| `orbitly_browser` | `engine`, `homepage`, `adblock` (an), `third_party_cookies` (aus), `desktop` (aus), `text_zoom` (100), `translate_lang` (de), `browser_compact` (an), `browser_autohide_bars` (an), `browser_fullscreen_reading` (aus), `browser_tabs_always` (aus), `site_<Host>` |
| `clipboard_watcher` | `shizuku_log` (aus) |
| Runde 5–10 (Auswahl) | `orbitly_prefs`: `flow_haptic_swipe` (an). `fm_prefs`: `fm_sort_chain` (leer, Format `KEY:A,KEY:D`), `fm_recent_files` (max. 30, ein Pfad je Zeile). `orbitly_browser`: `downloadDir` (leer = Downloads/Orbitly), `askBeforeDownload` (aus), `lastDownloadDir`. `playerhome`: `recent` (max. 30). `mediafolderfilter`: `includes`, `excludes`, `showHidden` (aus), `ignoreNomedia` (aus). Namen und Standardwerte nach den Berichten und Quelltext-Stichproben, nicht vollständig gegen jeden Store geprüft |
| `medialib`, `open_with` | Sortierung/zuletzt gespielt; gemerkte Standard-Apps |

## 6. Zusammenarbeit der Agenten
Jedes Paket schreibt nur seine Besitzer-Dateien; Wünsche stehen in `docs/integration/<Nr>.md`, `r2-<Nr>.md`, `r3-<Buchstabe>.md`. Der Hauptagent bzw. Paket R (Manifest) und V führen zusammen. Kein Commit/Gradle durch Paket-Agenten (`AGENTEN.md`).

## 7. Tests und CI
- Bauen: `gradle :app:assembleDebug --stacktrace`; Unit-Tests: `gradle :app:testDebugUnitTest` (JUnit4, Robolectric, `app/src/test/java/app/orbitly/`); Lint: `gradle :app:lintDebug` (bricht nicht ab).
- Unit-Tests (u. a.): `AdBlockerTest`, `AppSettingsTest`, `ArchiveToolsTest`, `BackLogicTest`, `BarLogicTest`, `BatchRenameTest`, `BrowserSettingsTest`, `BrowserStoreTest`, `ClipboardLogParserTest`, `ClipboardStoreTest`, `ClipboardWatcherTest`, `DownloaderTest`, `FileClipboardTest`, `FileManagerStateLogicTest`, `FileOpsTest`, `FilePropsTest`, `FileSearchTest`, `FloatingPlayerTest`, `FlowButtonLogicTest`, `FlowDockTest`, `FlowMenuTest`, `FlowSettingsTest`, `FmLogicTest`, `GestureDefaultsTest`, `IntegrationPrefsTest`, `LocalFilesTest`, `MediaLibraryTest`, `NetFileSourcesTest`, `NetValidationTest`, `OpenTypeTest`, `PlaybackServiceTest`, `PlayerCoreTest`, `PlayerGestureMathTest`, `PlayerHudTest`, `PlayerLogicTest`, `PlayerSettingsTest`, `ScreenTextTest`, `SettingsSearchTest`, `SettingsUiTest`, `StorageLabelTest`, `StorageRootsTest`, `SubtitleMenuLogicTest`, `SubtitleSupportTest`, `TextActionsTest`, `TextEditorTest`, `WindowBubbleColorTest`, `WindowChromeLogicTest`, `WindowGeometryTest`, `WindowPrefsTest`. Hinweis: CI-Standardsprache ist Englisch; Tests mit deutschen Texten setzen die Sprache fest.
- Emulator-Tests (`app/src/androidTest`, `.github/ci/emulator-tests.sh`, nur CI; Artefakt `emulator-ergebnisse`): `SmokeTest`, `ActivitiesTest`, `NewScreensSmokeTest`, `ClipboardE2ETest` (zwei `@Ignore`), `PickerE2ETest`, `MediaEditorTest`, `ViewerTest`, `Runde3ScreensTest`, `Runde4ScreensTest`, `Runde4BrowserTest`, `Runde4PlayerTest`, `PlaylistStartTest`, `ArchiveZipTest`; Fixtures per `MediaFixtures`.
- **Neu in Runde 11 (geschrieben, nicht gelaufen):** `Runde11SettingsTest` (Kacheln und Gruppen, Suche in der Übersicht und im Bereich Player, Bereich Sicherung samt JSON-Rundlauf, Sprung-Intent in den Bereich Browser, Player-Startansicht leer/mit „Zuletzt gespielt“, Dialog „Ordner und Versteckte“ aus der Startansicht), `Runde11DialogsTest` (in einer Test-Activity: Ordner-und-Versteckte-Dialog mit Ausschluss, Zuletzt-geöffnet-Dialog, Sortier-Kette, Browser-Tab-Übersicht, Job-Liste mit Warten/Abbrechen/Schließen), `Runde11FileManagerTest` (Zuletzt geöffnet über „Orte“, Sortier-Kette über das Sortier-Menü). Screenshots `r11_01` bis `r11_62` im Artefakt `emulator-ergebnisse`. Texte nur aus dem Quelltext; Wartezeiten 15 bis 30 s, keine festen Indizes (`onFirst` nur bei gleichem Text).
- **Angepasst:** `SmokeTest` (Knöpfe stehen seit den Kacheln in den Bereichen Dateien, Player, Zwischenablage), `Runde3ScreensTest` (`performScrollTo` vor dem Kachel-Klick). Beides ungeprüft.
- **Nicht per Emulator belegt (Runden 5–10):** Job-Benachrichtigungen und `JobService`, Wisch-Gesten und Tick, Gesten-Vorschau, Kapitel, Diashow, Editor-Schriftgröße, Zwischenablage-Filter, Duplikat-/Ähnlichkeitssuche, Download-Ziel-Dialog, Web-Rechte, Shizuku-Wege, Player-Launcher-Start über das Home-Icon, Sprung-Intents (`SettingsJump`).
- CI: `gh run list`, `gh run watch <id>`, `gh run view <id> --log-failed`. „Fertig“ erst bei grüner CI.

## 8. Stolpersteine und bekannte Grenzen
- Kotlin `private set` + `setX`: „Platform declaration clash“. Media3 1.4.1: kein `AudioEncoderSettings`. Keine doppelten Klassennamen; `when` vollständig.
- Android 14: ein VirtualDisplay; Dateien an andere Apps nur über FileProvider; UiAutomation unterdrückt Bedienungshilfen ohne `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`.
- **Zwischenablage:** Ab Android 10 liefert der Listener ohne Fokus nichts (in CI belegt). Hintergrund nur über Shizuku (`pm grant READ_LOGS`, `logcat -b system`, Zeile „Denying clipboard access to <pkg>“, dann `ClipboardGrabActivity`). Ungeprüft: genauer Meldungstext, Verhalten ohne lesende Fremd-App, Start der Activity aus dem Hintergrund unter Android 14, Logformat nur `threadtime`. Getestet ist nur der Parser.
- **Cleartext:** `android:usesCleartextTraffic="true"` im Manifest, gilt für die ganze App (offen benannt, in Runde 4 nicht geändert).
- Ungeprüft/nur Durchsicht: `BackCatcher` (Fenster-Zurück), Flow-Menü per Ziehen, mehrere Fenster gleichzeitig, Vollbild-Video, Einblende-Streifen, `PlaybackService` auf Gerät, PiP-Aktionen, Dekoder-Modi.
- Nicht umgesetzt: SMB/SFTP/SSH, RDP, KI/Automatisierung, FFmpeg-Dekoder (DTS/AC3), Player-im-Dienst-Umbau, Reader-Modus, 7z/RAR, Handschrift-Gesten, m3u8-Download, Mehrfach-Screenshots, `strings.xml`-Auslagerung. Netz-Tab-Kopieren/Verschieben: Runde 4 (J), nur ohne echten Server geprüft.
- Offen: PiP und automatische Sidecar-Untertitel bei `content://` nur teilweise; Abbruch von ZIP greift erst beim nächsten Fortschritts-Callback; Textspeichern auf FileProvider-URIs ungeprüft.

### 8a. Zusätze aus Runde 5 bis 10
- **Kompilierfehler der Runde 10 (aus der Commit-Nachricht `ea4cc36`):** `SettingsGroup` musste umbenannt werden (Namenskonflikt), ein `OptIn` fehlte, ein `createZip`-Lambda passte nicht. Lehre: neue Typnamen vorher mit `grep` auf Doppelte prüfen.
- **Unit-Tests ohne `com.sun.net.httpserver`** (Commit „Download-Test ohne com.sun.net.httpserver“); Ordner in Tests je Aufruf neu anlegen (Commit `10b780a`).
- **Debug-Signatur:** `app/keystore/debug.keystore` liegt im Repo, `versionCode` = `GITHUB_RUN_NUMBER` (Update statt Neuinstallation). Das ist eine Binärdatei im Repo (Ausnahme zur Regel „Tests brauchen keine Binärdateien“, dort nur für Testdaten).
- **Einstellungs-Übersicht:** Tests, die einen Bereich öffnen, müssen die Kachel erst in den Sichtbereich holen (`performScrollTo`) oder über die Suche gehen; die Übersicht ist eine scrollbare Spalte. `CollapsibleSection` wird nicht mehr benutzt.
- **Downloads:** Eigener Zielordner geht über `File`/`setDestinationUri`, der Standardordner bleibt beim DownloadManager (Scoped Storage). Der Wunsch aus `r11-A` (Job-Weg) ist noch nicht gelaufen.
- **Ordnerfilter:** `MediaFolderScan` liest per `java.io.File`; ohne „Alle Dateien“ (Android 11+) liefert er für fremde Ordner nichts.
- **Kapitel:** Media3 1.4.1 liefert nur ID3-CHAP; Kapitel aus MKV/MP4 fehlen.
- **Offen aus den Berichten:** `FmLogic.ARCHIVE_EXTENSIONS` ohne `.jar`/`.apk`/`.docx`; Job-Weg für Shizuku, Netz, Papierkorb leeren/wiederherstellen fehlt; Downloader nutzt die Job-Schicht nur mit eigenem Zielordner (r11-A, ungeprüft); `JobListBar(kinds = …)` außerhalb der Dialoge nur optional; Prüfsummen-Menüpunkt je Datei nur im Eigenschaften-Dialog.
