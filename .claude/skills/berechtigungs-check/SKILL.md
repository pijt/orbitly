---
name: berechtigungs-check
description: Bei jedem neuen Manifest-Eintrag, jeder Berechtigung oder jedem Dienst prüfen, ob Deklaration, Laufzeit-Abfrage und Test vorhanden sind.
---
# Berechtigungs-Check
1. Neue `uses-permission`, Dienste, Activities, Provider im `AndroidManifest.xml` mit Zweck benennen (eine Zeile für Nutzer).
2. Laufzeit: Wird die Berechtigung angefragt oder der Nutzer in die passende Einstellung geleitet? Was passiert bei "abgelehnt"? (Hinweis statt Absturz.)
3. Dienste im Vordergrund: passender `foregroundServiceType` für Android 14.
4. Dateifreigabe an andere Apps nur über FileProvider (`file_paths.xml`).
5. Emulator-Test: Berechtigung per Shell setzen (`appops`, `pm grant`, `settings put secure`) und Ablauf prüfen; Fall "nicht erteilt" ebenfalls.
6. Neue Berechtigungen in der Abschlussmeldung ausdrücklich nennen.
