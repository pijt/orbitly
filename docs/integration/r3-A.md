# r3-A (Browser-Fensterrahmen, OverlayUi.kt)
- `MainWindowContent` hat neuen optionalen Parameter `titleBarVisible: Boolean? = null` (null = liest `WindowPrefs.titleBar` live per 500-ms-Abfrage). Kein Aufrufwunsch nötig; D kann optional `titleBarVisible = …` übergeben.
- Zahnrad startet `MainActivity` per `startActivity(Intent(ctx, MainActivity::class.java).addFlags(NEW_TASK))` direkt in der Compose-Funktion.
- Hinweis E: Ohne Titelleiste bleibt der Verschiebe-Streifen `headerPx/3` (ca. 14 dp) in `WindowFrame`; der sichtbare Streifen oben ist 14 dp hoch. Bei ausgeblendeter Kopfzeile durch Auto-Hide/Lesemodus bleibt `frame.titleBarVisible` unverändert (Verschiebezone 44 dp unsichtbar) – bei Bedarf D/E.
