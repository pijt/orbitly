# Orbitly

Android-App (Kotlin, Jetpack Compose) als eigener Nachbau von fooView (Flow-Button/Fenster), MX Player (Videoplayer) und MiXplorer (Dateimanager).

Dokumentation: **[docs/README.md](docs/README.md)** (Stand, Handbuch, Entwicklerdoku, Changelog).

Gebaut und geprüft wird nur in GitHub Actions (Workflow "Build und Tests", APK als Artefakt `orbitly-debug-apk`, Emulator-Screenshots als `emulator-ergebnisse`). **Nichts wurde auf einem echten Gerät geprüft.**

Stand (14.12.2026): Runde 1 bis 4 sind in der CI grün. Runde 5 bis 9 sind integriert, der letzte grüne Lauf ist „Mehrstufige Sortierung im Dateimanager“. Runde 10 (Kachel-Einstellungen, Player einzeln, Job-Schicht u. a.) ist integriert, die CI war zuletzt rot; Runde 11 läuft. Einzelheiten und Gründe: `docs/README.md` und `docs/CHANGELOG.md`.
