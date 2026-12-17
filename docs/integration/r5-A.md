# Runde 5, Paket A (Browser) – Wünsche

## Manifest (Besitzer: Hauptagent)
- `<uses-permission android:name="android.permission.CAMERA" />`
- `<uses-permission android:name="android.permission.RECORD_AUDIO" />`
- `<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />`
- `<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />`
- `<activity android:name=".BrowserPermissionActivity" android:exported="false" android:theme="@android:style/Theme.Translucent.NoTitleBar" android:excludeFromRecents="true" />`
- Ohne die Rechte-Einträge lehnt Android die Anfrage still ab; die Seite bekommt dann „abgelehnt“.
- Empfohlen: `<uses-feature android:name="android.hardware.camera" android:required="false" />` (ebenso `microphone`, `location`), damit die Installierbarkeit gleich bleibt.

## Stand
- Rückfrage pro Anfrage (`tab.onPermission` → Dialog in `BrowserUi`) war schon da; neu: `BrowserPermissionActivity` fragt danach die Android-Laufzeitrechte und gibt die Seite erst dann frei.
- Seitensuche, Desktop-Ansicht pro Seite, Teilen sind bereits vorhanden; nichts weiter ergänzt.
