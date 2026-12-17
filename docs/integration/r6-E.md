# r6-E (Sicherung)
Keine Wünsche an fremde Dateien. Geändert: SettingsUi.kt (Enum BACKUP + Abschnitt), SettingsSections.kt (Suchbegriffe).
Neu: BackupLogic.kt, BackupUi.kt, BackupLogicTest.kt.
Hinweis: BackupIo.write ruft AppSettings.load(context) und FileSettings.notifyChanged(); andere Stores (Browser, Player usw.) lesen ihre Prefs erst nach Neustart neu – daher der Neustart-Hinweis.
