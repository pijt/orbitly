# Orbitly – Arbeitsanweisung

Android-App (Kotlin, Jetpack Compose, `app.orbitly`, minSdk 29, target 34), Nachbau von fooView:
schwebender Button mit Gesten, Screenshot/OCR, Text-Auswahl, Zwischenablage, Browser, Dateimanager, Viewer, Editor.
Repo: Orbitly. Es gibt kein lokales Android-SDK – **geprüft wird ausschließlich in GitHub Actions**.

## Zusammenarbeit
Persönliche Arbeitsvorgaben stehen in `CLAUDE.local.md` (nicht im Repo).

## Arbeitsweise
1. **Ziel zuerst**: Bei jedem Feature erst Ziel + Abnahmekriterien in 3–6 Zeilen festhalten (Skill `ziel-spec`).
2. **Klein bauen**, nach jedem Schritt committen und pushen.
3. **Nie „fertig“ ohne grüne CI** (Skill `ci-verifizieren`). Fehler zuerst aus Log/Logcat lesen, nicht raten (Skill `fehler-analyse`).
4. Vor dem Abschluss die Checkliste durchgehen (Skill `abschluss-check`). Weitere Skills: `berechtigungs-check` (Manifest/Rechte), `screenshot-test` (neue sichtbare Features), `release-apk` (nur auf Wunsch).
5. Bug gefunden → erst Test, der ihn zeigt, dann Fix.

## Befehle
- Bauen: `gradle :app:assembleDebug --stacktrace`
- Unit-Tests: `gradle :app:testDebugUnitTest` (Robolectric, `app/src/test`)
- Lint: `gradle :app:lintDebug` (Bericht, bricht nicht ab)
- Emulator-Tests: `.github/ci/emulator-tests.sh` (nur in CI, API 34; Screenshots/Logcat als Artefakt `emulator-ergebnisse`)
- CI: `gh run list`, `gh run watch <id>`, `gh run view <id> --log-failed`
- Commit-Nachrichten deutsch, mit Co-Authored-By-Zeile (keine Session-Links).

## Architektur-Kurzüberblick (Quellen in `app/src/main/java/app/orbitly/`)
- `OverlayService` (Overlay-Button, `perform(GestureAction)`), `OverlayUi`, `WindowFrame`, `OverlayBus`
- `GestureModel`/`AppSettings`: Gesten → Aktionen. `needsAccessibility=true` **nur** für Systemaktionen (BACK, HOME, RECENTS, APP_SWITCH, QUICK_SETTINGS), sonst läuft die Aktion nie.
- `FloatAccessibilityService`: globale Aktionen, Bildschirmtext lesen (`readScreenText`)
- `TextPicker`: Text auf dem Bildschirm wählen (Bedienungshilfe, sonst OCR/ML Kit)
- `ClipboardWatcher` → `ClipboardStore`: Listener → Lesen → 1×1-Probe-Fenster → Fallback `ClipboardGrabActivity`
- Browser: `BrowserController`/`BrowserTab`/`BrowserUi`/`BrowserStore`/`AdBlocker`/`Downloader`
- Dateien: `FileSources` (lokal + Shizuku), `FileManagerActivity`, `ViewerActivity`, `MediaEditorActivity` (Media3 1.4.1)

## Stolpersteine
- Kotlin `private set` + `setX`-Funktion → „Platform declaration clash“.
- Media3 1.4.1: `AudioEncoderSettings` existiert nicht.
- Android 14: ein VirtualDisplay; Zwischenablage nur mit Fokus lesbar; Dateien an andere Apps nur über FileProvider.
- UiAutomation unterdrückt Bedienungshilfen, außer `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`.
- Tests dürfen keine Binärdateien brauchen: Fixtures erzeugt `MediaFixtures`.

## Noch offen (Katalog)
Netzwerkfreigaben (SMB/SFTP/WebDAV), SSH/RDP, schwebender Player, KI/Automatisierung, Handschrift-Gesten, m3u8-Download/Vollbild-Video, Mehrfach-Screenshots, Aufnahme-Bereich/Audio.
