# r3-R (Öffnen/Viewer/Editor/Manifest)
Manifest eingetragen: FOREGROUND_SERVICE_MEDIA_PLAYBACK + `PlaybackService` (mediaPlayback, PlaybackService.kt existiert), READ_LOGS (r3-T, tools:ignore ProtectedPermissions), READ_MEDIA_VISUAL_USER_SELECTED (L), MediaEditorActivity-configChanges (S), Viewer-Filter json/xml + ACTION_SEND (Text, nur mit EXTRA_STREAM). MANAGE_EXTERNAL_STORAGE war schon da.
file_paths.xml: root-path (SD/USB), files, external-files, external-cache neu.
Unsicher: `xmlns:tools` neu im Manifest; SEND-Filter bietet den Betrachter auch für reinen Text (EXTRA_TEXT) an, dann schließt er ohne Inhalt.
Editor: Dateien mit file://-Uri werden per .part + Umbenennen gespeichert, content:// per "rwt" (Fallback "wt"). Nicht kompiliert/geprüft. Schließen-Knopf des Betrachters läuft über onBackPressed (Rückfrage bei Änderungen).
