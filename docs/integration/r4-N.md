# Runde 4, Paket N (Browser-WebView) – Wünsche

## R (Manifest)
- `<activity android:name=".FileChooserActivity" android:exported="false" android:theme="@android:style/Theme.Translucent.NoTitleBar" android:excludeFromRecents="true" />`
  (Besitzer-Hinweis: `ComponentActivity` braucht ein AppCompat-freies Theme; Translucent.NoTitleBar genügt.)
- Berechtigungen für Kamera/Mikrofon/Standort der Seiten: `CAMERA`, `RECORD_AUDIO`, `ACCESS_COARSE/FINE_LOCATION` nur, falls gewünscht; ohne sie lehnt der Tab die Anfrage still ab (kein Absturz).

## O (Hooks an `BrowserTab`, alle optional, Standard = sicher ablehnen)
- `tab.onFileChooser: ((Array<String> accept, Boolean multiple, (Array<Uri>?) -> Unit callback) -> Boolean)?` – nicht setzen: Tab startet `FileChooserActivity` selbst. Setzen + `true` zurückgeben = O bedient die Anfrage; `callback` genau einmal (null = abbrechen).
- `tab.onJsDialog: ((JsDialogRequest) -> Unit)?` – `request.kind` (ALERT/CONFIRM/PROMPT), `url`, `message`, `defaultValue`; Antwort `request.finish(ok, text)` genau einmal (Abbrechen = `finish(false)`). Ohne Hook: alert bestätigt, confirm/prompt abgelehnt.
- `tab.onPermission: ((WebPermissionRequest) -> Unit)?` – `origin`, `labels` ("Kamera"/"Mikrofon"/"Standort"), Antwort `request.answer(true/false)`. Erlaubt wird nur, was die App selbst darf; fehlende Android-Rechte (CAMERA/RECORD_AUDIO/ACCESS_*_LOCATION) muss O vor `answer(true)` anfragen.
- `tab.isSecure: Boolean` (https, liest `currentUrl`, Compose-State). Für HTTP-Hinweis in der Adressleiste.

## P
- `Downloader.saveBytes(context: Context, bytes: ByteArray, name: String, mime: String)` wird vom Tab auf dem Hauptthread gerufen (Rückgabewert ignoriert, Name unbereinigt: P muss `safeFileName` anwenden). JS-Brücke `AbdBlob.save(base64,name,mime)` (max. 100 MB Base64).
