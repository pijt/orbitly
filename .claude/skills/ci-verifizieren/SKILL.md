---
name: ci-verifizieren
description: Nach jedem Push die GitHub-Actions-Läufe auswerten und bis grün nachbessern. Pflicht vor "fertig".
---
# CI verifizieren
1. `git push`, dann `gh run list --limit 1` → Lauf-ID, `gh run watch <id>` (Timeout beachten, ggf. erneut).
2. Jobs einzeln prüfen: `gh run view <id> --json jobs`. Bauen, Unit, Lint, Emulator.
3. Bei Rot: `gh run view <id> --log-failed`, Zeilen mit FAILED/AssertionError/`e: ` suchen. Ursache benennen, dann fixen. Nicht mehrere Dinge raten.
4. Nie "läuft" melden, wenn nur kompiliert wurde. Klar trennen: kompiliert / Unit grün / Emulator grün / auf echtem Gerät ungetestet.
5. Artefakte (Screenshots, Logcat) sind nur über die Actions-Seite abrufbar; wichtige Log-Zeilen deshalb im Job-Log ausgeben.
