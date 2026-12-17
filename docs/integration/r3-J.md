# Runde 3, Paket J (Player-Einstellungen + Wiedergabedienst)

## Manifest (Paket R)
- `<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />` (falls noch nicht da)
- `<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />`
- `<service android:name=".PlaybackService" android:exported="false" android:foregroundServiceType="mediaPlayback" />`
- `POST_NOTIFICATIONS` ist schon deklariert (ohne Freigabe zeigt Android 13+ die Benachrichtigung nicht, der Dienst läuft trotzdem).

## Lese-Funktionen (Paket H), Datei `player_store`, alle in `PlayerSettings` (PlayerStore.kt)
- `PlayerSettings.endBehavior(c): EndBehavior` (Schlüssel `player_end_behavior`; ohne Wert Fallback `player_repeat_all`) – gleiche Logik wie `PlayerCoreConfig.load`
- `PlayerSettings.decoderMode(c): DecoderMode` (neu, Enum `HW`, `HW_PLUS`, `SW`; Schlüssel `player_decoder_mode`, Standard HW)
- `PlayerSettings.rememberBrightness(c): Boolean` (`player_remember_brightness`, Standard false)
- `PlayerSettings.seekExact(c): Boolean` (`player_seek_exact`, Standard false = Keyframe)
- Schreiber dazu: `setEndBehavior`, `setDecoderMode`, `setRememberBrightness`, `setSeekExact`.
- Ausrichtung weiter `PlayerSettings.orientation(c)` (bestehendes `PlayerOrientation`).

## Wiedergabedienst (Paket H)
`PlaybackService.start(context, title: String?)` / `PlaybackService.stop(context)`. Der Dienst liest `VideoPlayerActivity.current?.player`; ist der null, beendet er sich sofort. `start` nutzt `startForegroundService`, muss also aus dem Vordergrund bzw. kurz nach dem Wechsel in den Hintergrund aufgerufen werden (in `onStop`/`onPause` vor dem Verlassen ist ok).
Test: `PlaybackServiceTest.kt`.
