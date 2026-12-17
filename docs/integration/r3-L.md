# Runde 3, Paket L - Schwebender Player + Medienbibliothek

Manifest (Besitzer R):
- `<uses-permission android:name="android.permission.READ_MEDIA_VISUAL_USER_SELECTED" />` (Android 14, teilweiser Medienzugriff; die Bibliothek fragt es zusammen mit VIDEO/AUDIO an und zeigt einen Hinweis bei Teilzugriff). Ohne den Eintrag bleibt alles lauffaehig, nur ohne Teilzugriff-Dialog.

Neue Signaturen (alle abwaertskompatibel):
- `MediaEntry` hat zusaetzlich `width`, `height`, `dataPath` (Standardwerte).
- `MediaKind`, `MediaLibrary.filterKind/filterQuery/filterFolders/resolutionLabel/formatSize/infoLine/permanentlyDenied`.
- `FloatingPlayerLogic.SKIP_MS/playlistTarget/errorText/subtitleLabel/windowAlpha`.
Keine Aufrufwuensche an andere Pakete. Transparenz kommt aus `WindowPrefs.alpha` (gilt beim Start des Fensters).
