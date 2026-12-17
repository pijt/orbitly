---
name: release-apk
description: Signierte Release-APK über GitHub Actions bauen und als Release bereitstellen. Nur auf ausdrücklichen Wunsch von Nutzer nutzen.
---
# Release-APK
1. Nur starten, wenn Nutzer ein Release verlangt. Version (`versionName`/`versionCode`) mit ihm abstimmen.
2. Keystore und Passwörter **nie** im Repo, nur als GitHub-Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`). Fehlen sie: Nutzer sagen, wie er sie anlegt.
3. Workflow auf Tag `v*` bauen lassen: `gradle :app:assembleRelease`, APK signieren, als GitHub-Release anhängen.
4. Vorher: CI auf dem Commit grün (Skill `ci-verifizieren`), Lint-Fehler nicht gestiegen.
5. Meldung: Tag, Commit, Link zum Release, bekannte Einschränkungen.
