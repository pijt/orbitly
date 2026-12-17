# r3-T – Zwischenablage im Hintergrund (Shizuku)

Umgesetzt: `ClipboardWatcher` (Log-Poller + `ClipboardLogParser`), `ClipboardUi` (Schalter „Hintergrund-Erkennung über Shizuku“ plus Erklärsatz). Einstellung liegt in eigenen Prefs `clipboard_watcher` (Standard: aus).

Ablauf: Schalter an + Shizuku-Erlaubnis -> einmal `pm grant <pkg> android.permission.READ_LOGS` (Fehler ignoriert), dann alle 1,5 s `logcat -b system -d -v threadtime -t 100 ClipboardService:E *:S` über `ShizukuBridge.exec`. Neue Zeile „Denying clipboard access to <pkg>“ -> `launchGrab()` (ClipboardGrabActivity liest mit Fokus). Der erste Durchlauf merkt nur den Stand.

Für den Hauptagenten (nicht meine Dateien): Manifest braucht `<uses-permission android:name="android.permission.READ_LOGS" />` (Lint-Warnung „ProtectedPermissions“ möglich; sonst schlägt `pm grant` fehl, der Weg läuft trotzdem, weil die Shell-Identität von Shizuku logcat selbst lesen darf).

Nur mit Shizuku auf echtem Gerät prüfbar (NICHT belegt, CI kann es nicht):
- Ob die Meldung auf der Zielversion genau so lautet und auch für das Kopieren in einer Fremd-App entsteht. Bekannt: sie entsteht, wenn eine App ohne Fokus liest (z. B. Tastatur/andere Apps). Eine Änderung ohne lesende Fremd-App erzeugt womöglich keine Zeile -> dann keine Erkennung.
- Ob Android 14 den Start der Activity aus dem Hintergrund zulässt (Overlay-Recht erlaubt es nach bisheriger Annahme).
- Hersteller-Abweichungen im Logformat; Regex deckt nur `threadtime`.
Getestet: nur der Parser (`ClipboardLogParserTest`). Die zwei @Ignore-Tests in ClipboardE2ETest bleiben stehen.
