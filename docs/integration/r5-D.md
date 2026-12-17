# r5-D (Dateimanager, versteckte Bereiche, Android/data und Android/obb)
Keine Manifest-/Gradle-Wünsche. Genutzt: bestehende `<queries>`-Einträge (LAUNCHER) für `getLaunchIntentForPackage("moe.shizuku.privileged.api")`.
Bewusst nicht gebaut: Systemdialog/SAF-Ersatz für Android/data und Android/obb. Ab Android 11 sperrt der Systemdialog (OpenDocumentTree) diese Ordner, ab Android 13 vollständig; der Hinweis im Dateimanager sagt das offen und verweist auf Shizuku.
