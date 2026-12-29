@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.orbitly

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import android.view.KeyEvent
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters

/** Verhalten am Ende einer Datei. */
enum class EndBehavior(val key: String) {
    NEXT("next"), LOOP_ALL("loop_all"), LOOP_ONE("loop_one"), STOP("stop");

    /** Entsprechender ExoPlayer-Wiederholmodus. */
    val repeatMode: Int
        get() = when (this) {
            LOOP_ALL -> Player.REPEAT_MODE_ALL
            LOOP_ONE -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }

    /** true = nach jeder Datei anhalten, nicht zur nächsten springen. */
    val pauseAtEnd: Boolean get() = this == STOP

    companion object {
        fun fromKey(k: String?): EndBehavior = entries.firstOrNull { it.key == k } ?: NEXT
    }
}

/** Reine Logik: gewünschte Bildschirmausrichtung (ActivityInfo.SCREEN_ORIENTATION_*). */
object OrientationLogic {
    private val LANDSCAPE = setOf(
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE,
    )

    /** Dreh-Knopf: von quer auf hoch und umgekehrt (sonst zuerst quer). */
    fun rotated(current: Int): Int =
        if (current in LANDSCAPE) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

    fun requested(mode: PlayerOrientation, videoW: Int, videoH: Int): Int = when (mode) {
        PlayerOrientation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        PlayerOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        PlayerOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        PlayerOrientation.VIDEO -> when {
            videoW <= 0 || videoH <= 0 -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            videoW >= videoH -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }
}

/** Reine Logik: Lautstärke über 100 % (Boost) als gemeinsame Skala 0..2 (1 = Systemlautstärke max). */
object VolumeBoostMath {
    const val MAX_PERCENT = 200
    const val STEP_PERCENT = 10

    /** Gemeinsamer Pegel 0..2 aus Systempegel (0..1) und Boost-Prozent (100..200). */
    fun combined(streamFraction: Float, boostPercent: Int): Float =
        if (boostPercent > 100) 1f + (boostPercent.coerceAtMost(MAX_PERCENT) - 100) / 100f
        else streamFraction.coerceIn(0f, 1f)

    /** Neuer gemeinsamer Pegel nach Wischen (dy < 0 = nach oben); eine Bildschirmhöhe = 1.0. */
    fun afterDrag(start: Float, dy: Float, height: Float): Float {
        if (height <= 0f) return start.coerceIn(0f, 2f)
        return (start - dy / height).coerceIn(0f, 2f)
    }

    /** Zerlegt in (Systempegel 0..1, Boost-Prozent 100..200 in 10er-Stufen). */
    fun split(total: Float): Pair<Float, Int> {
        val t = total.coerceIn(0f, 2f)
        if (t <= 1f) return t to 100
        val steps = Math.round((t - 1f) * 100f / STEP_PERCENT)
        return 1f to (100 + steps * STEP_PERCENT).coerceIn(100, MAX_PERCENT)
    }
}

/** Reine Logik: Helligkeit merken (Sitzung vor gespeichertem Wert). */
object BrightnessMemory {
    fun initial(session: Float?, persisted: Float?, remember: Boolean): Float? {
        val v = session ?: if (remember) persisted else null
        return v?.takeIf { it in 0f..1f }?.coerceIn(0.01f, 1f)
    }
}

/** Streams per URL (http/https, HLS .m3u8, DASH .mpd). */
object StreamUri {
    fun isStream(uri: Uri): Boolean = uri.scheme.equals("http", true) || uri.scheme.equals("https", true)

    /** MIME-Hinweis nach Endung des Pfads (Query wird ignoriert); null = Erkennung dem Player überlassen. */
    fun mimeHint(uri: Uri): String? {
        val path = (uri.path ?: "").lowercase()
        return when {
            path.endsWith(".m3u8") -> MimeTypes.APPLICATION_M3U8
            path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
            else -> null
        }
    }

    fun mediaItem(uri: Uri): MediaItem {
        val b = MediaItem.Builder().setUri(uri)
        mimeHint(uri)?.let { b.setMimeType(it) }
        return b.build()
    }
}

/** Reine Logik: Reihenfolge der Dekoder (stabil: Software-Dekoder zuerst). */
object DecoderOrder {
    fun <T> softwareFirst(list: List<T>, isSoftware: (T) -> Boolean): List<T> =
        list.sortedBy { if (isSoftware(it)) 0 else 1 }
}

/** Reine Logik: Fehlertexte und Optionen bei Wiedergabefehlern. */
object PlayerErrorLogic {
    fun isDecoderError(code: Int): Boolean = code in setOf(
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    )

    /** Fehler, bei denen der Player selbst wieder zum Live-Fenster springen kann. */
    fun isBehindLiveWindow(code: Int): Boolean = code == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW

    fun message(code: Int): String = when (code) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "Keine Verbindung zur Quelle. Bitte Netzwerk prüfen."
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "Die Datei wurde nicht gefunden."
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "Kein Zugriff auf die Datei."
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "Der Server hat die Anfrage abgelehnt."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "Die Datei ist beschädigt oder unvollständig."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> "Das Dateiformat wird nicht unterstützt."
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
            "Dieses Gerät kann die Datei in dieser Größe oder Qualität nicht abspielen."
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
            "Dieses Gerät kann das Format der Datei nicht abspielen."
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED -> "Dieses Gerät konnte die Datei nicht abspielen."
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> "Die Tonausgabe konnte nicht gestartet werden."
        else -> "Die Wiedergabe ist fehlgeschlagen."
    }

    /** Knöpfe im Fehlerdialog. */
    data class Options(val retry: Boolean, val next: Boolean, val software: Boolean)

    fun options(code: Int, hasNext: Boolean, alreadySoftware: Boolean): Options =
        Options(retry = true, next = hasNext, software = isDecoderError(code) && !alreadySoftware)
}

/** Reine Logik: Tastatur und Medientasten. */
object PlayerKeyLogic {
    enum class Action { TOGGLE, PLAY, PAUSE, SEEK_BACK, SEEK_FORWARD, NEXT, PREVIOUS }

    /** Tempo bei langem Drücken. */
    const val FAST_SPEED = 2f
    /** Abstand der regelmäßigen Positionsspeicherung. */
    const val SAVE_INTERVAL_MS = 10_000L

    fun map(keyCode: Int): Action? = when (keyCode) {
        KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> Action.TOGGLE
        KeyEvent.KEYCODE_MEDIA_PLAY -> Action.PLAY
        KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> Action.PAUSE
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> Action.SEEK_BACK
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> Action.SEEK_FORWARD
        KeyEvent.KEYCODE_MEDIA_NEXT -> Action.NEXT
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> Action.PREVIOUS
        else -> null
    }

    /** Umschalten nur beim ersten Druck; Springen darf wiederholen. */
    fun repeats(a: Action): Boolean = a == Action.SEEK_BACK || a == Action.SEEK_FORWARD

    fun periodicSaveDue(playing: Boolean, resume: Boolean, live: Boolean): Boolean = playing && resume && !live
}

/** Kern-Einstellungen des Players (gelesen aus den Player-Einstellungen). */
data class PlayerCoreConfig(
    val orientation: PlayerOrientation = PlayerOrientation.VIDEO,
    val endBehavior: EndBehavior = EndBehavior.NEXT,
    val resume: Boolean = true,
    val keepScreenOn: Boolean = true,
    val backgroundAudio: Boolean = false,
    val decoder: DecoderMode = DecoderMode.HW,
    val seekExact: Boolean = false,
    val rememberBrightness: Boolean = false,
) {
    companion object {
        fun load(context: Context): PlayerCoreConfig {
            val st = PlayerStore(context)
            val p = context.applicationContext.getSharedPreferences("player_store", Context.MODE_PRIVATE)
            return PlayerCoreConfig(
                orientation = PlayerSettings.orientation(context),
                endBehavior = if (p.contains("player_end_behavior")) EndBehavior.fromKey(p.getString("player_end_behavior", null))
                    else if (st.repeatAll) EndBehavior.LOOP_ALL else EndBehavior.NEXT,
                resume = PlayerSettings.resumeEnabled(context),
                keepScreenOn = PlayerSettings.keepScreenOn(context),
                backgroundAudio = PlayerSettings.backgroundPlayback(context),
                decoder = PlayerSettings.decoderMode(context),
                seekExact = PlayerSettings.seekExact(context),
                rememberBrightness = PlayerSettings.rememberBrightness(context),
            )
        }
    }
}

/** Seitenverhältnis-Modus wie im MX Player. */
enum class AspectMode(val label: String, val ratio: Float? = null) {
    FIT("Einpassen"),
    FILL("Füllen"),
    STRETCH("Strecken"),
    /** Feste Formate: Bild wird auf dieses Seitenverhältnis gestreckt (wie "16:9" im MX Player). */
    R16_9("16:9", 16f / 9f),
    R4_3("4:3", 4f / 3f),
    R21_9("21:9", 21f / 9f),
    ORIGINAL("Original");

    fun next(): AspectMode = entries[(ordinal + 1) % entries.size]
}

/** Reine Logik der Wischgesten (ohne Android-Abhängigkeit, testbar). */
object PlayerGestureMath {
    enum class Kind { NONE, BRIGHTNESS, VOLUME, SEEK }
    enum class TapZone { BACK, TOGGLE, FORWARD }

    val SPEEDS: List<Float> get() = PlayerHudLogic.SPEEDS
    const val DOUBLE_TAP_SEEK_MS = 10_000L
    /** Eine komplette Wischbreite entspricht so vielen Millisekunden. */
    const val SEEK_FULL_WIDTH_MS = 120_000L
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 5f

    /** Erkennt die Geste: waagerecht = Suchen, senkrecht links = Helligkeit, rechts = Lautstärke. */
    fun classify(dx: Float, dy: Float, startX: Float, width: Float, slop: Float): Kind {
        val ax = Math.abs(dx)
        val ay = Math.abs(dy)
        if (ax < slop && ay < slop) return Kind.NONE
        if (ax > ay) return Kind.SEEK
        return if (startX < width / 2f) Kind.BRIGHTNESS else Kind.VOLUME
    }

    /** Neuer Pegel 0..1; Wischen nach oben (dy < 0) erhöht. Eine Bildschirmhöhe = voller Bereich. */
    fun levelAfterDrag(start: Float, dy: Float, height: Float): Float {
        if (height <= 0f) return start.coerceIn(0f, 1f)
        return (start - dy / height).coerceIn(0f, 1f)
    }

    /** Ziel-Position in ms nach waagerechtem Wischen. */
    fun seekTarget(startMs: Long, dx: Float, width: Float, durationMs: Long): Long {
        if (width <= 0f) return startMs
        val delta = (dx / width * SEEK_FULL_WIDTH_MS).toLong()
        val upper = if (durationMs > 0) durationMs else Long.MAX_VALUE
        return (startMs + delta).coerceIn(0L, upper)
    }

    /** Randbreite (dp), in der Wischgesten nicht starten (Kollision mit Systemgesten). */
    const val EDGE_GUARD_DP = 24f

    /** true, wenn der Fingerdruck in der Randzone liegt: dort keine Helligkeits-/Lautstärke-/Suchgeste. */
    fun inEdgeGuard(x: Float, y: Float, width: Float, height: Float, guard: Float): Boolean =
        guard > 0f && (x < guard || y < guard || x > width - guard || y > height - guard)

    /** Doppeltippen: linkes Drittel zurück, rechtes Drittel vor, Mitte Wiedergabe/Pause. */
    fun tapZone(x: Float, width: Float): TapZone = when {
        width <= 0f -> TapZone.TOGGLE
        x < width / 3f -> TapZone.BACK
        x > width * 2f / 3f -> TapZone.FORWARD
        else -> TapZone.TOGGLE
    }

    fun skipTarget(posMs: Long, zone: TapZone, durationMs: Long): Long {
        val upper = if (durationMs > 0) durationMs else Long.MAX_VALUE
        return when (zone) {
            TapZone.BACK -> (posMs - DOUBLE_TAP_SEEK_MS).coerceAtLeast(0L)
            TapZone.FORWARD -> (posMs + DOUBLE_TAP_SEEK_MS).coerceAtMost(upper)
            TapZone.TOGGLE -> posMs
        }
    }

    /** Doppeltippen in der Mitte setzt den Zoom zurück, nur wenn die Doppeltipp-Aktion die Mitte nicht belegt. */
    fun doubleTapResetsZoom(action: DoubleTapAction, zone: TapZone, zoom: Float): Boolean =
        action == DoubleTapAction.NONE && zone == TapZone.TOGGLE && zoom > 1.01f

    fun clampZoom(z: Float): Float = z.coerceIn(MIN_ZOOM, MAX_ZOOM)

    /** Verschiebung begrenzen, damit das gezoomte Bild den Rand nicht verlässt. */
    fun clampPan(pan: Float, zoom: Float, size: Float): Float {
        val max = size * (zoom - 1f) / 2f
        return pan.coerceIn(-max, max)
    }

    /** Nächstes Tempo aus der Liste (zyklisch). */
    fun nextSpeed(current: Float): Float {
        val i = SPEEDS.indexOfFirst { it > current + 0.001f }
        return if (i < 0) SPEEDS.first() else SPEEDS[i]
    }

    fun formatTime(ms: Long): String {
        val s = (ms.coerceAtLeast(0L) / 1000L)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}

/**
 * Kapselt den ExoPlayer. Pakete 7/8/9 greifen über [player] zu
 * (Spuren, Untertitel, A-B, Hintergrund, schwebendes Fenster).
 */
class PlayerEngine(
    context: Context,
    decoder: DecoderMode = DecoderMode.HW,
    seekExact: Boolean = false,
) {
    /**
     * true = Software-Dekoder zuerst (Modus SW und HW+, oder nach "Mit Software-Dekoder").
     * Hinweis: Ohne Erweiterung (FFmpeg-Modul) fehlen DTS/AC3 weiterhin; Software-Dekoder des Systems helfen dabei nicht.
     */
    @Volatile
    var preferSoftware: Boolean = decoder != DecoderMode.HW

    private val codecSelector = MediaCodecSelector { mimeType, secure, tunneling ->
        val infos = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
        if (preferSoftware) DecoderOrder.softwareFirst(infos) { it.softwareOnly } else infos
    }

    val player: ExoPlayer = ExoPlayer.Builder(
        context.applicationContext,
        DefaultRenderersFactory(context.applicationContext)
            .setMediaCodecSelector(codecSelector)
            .setExtensionRendererMode(
                if (decoder == DecoderMode.HW) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
            )
            .setEnableDecoderFallback(true)
    )
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true
        )
        .setHandleAudioBecomingNoisy(true)
        .build().also {
            it.setSeekParameters(if (seekExact) SeekParameters.EXACT else SeekParameters.CLOSEST_SYNC)
        }

    /** Lädt die Liste und startet bei [index]. */
    fun load(uris: List<Uri>, index: Int = 0, startMs: Long = 0L, play: Boolean = true) {
        if (uris.isEmpty()) return
        player.setMediaItems(uris.map { StreamUri.mediaItem(it) }, index.coerceIn(0, uris.size - 1), startMs)
        player.prepare()
        player.playWhenReady = play
    }

    var speed: Float
        get() = player.playbackParameters.speed
        set(v) { player.playbackParameters = PlaybackParameters(v) }

    fun seekBy(deltaMs: Long) {
        val dur = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        player.seekTo((player.currentPosition + deltaMs).coerceIn(0L, dur))
    }

    /** Wiedergabe/Pause; am Ende von vorn, nach einem Fehler ein neuer Versuch. */
    fun togglePlay() = PlaybackLogic.toggle(player)

    /**
     * Player-Fenster, dem die Wiedergabe gehört. null bei [VideoPlayerActivity.current] = kein Fenster offen,
     * [PlaybackService] besitzt die Wiedergabe und gibt sie frei.
     */
    var owner: VideoPlayerActivity? = null

    /** Positionen, Spuren und Dauer merken; null beim schwebenden Player, der das selbst tut. */
    var keeper: PlayerKeeper? = null

    /** Schlaf-Timer und A-B-Schleife; gehören zur Wiedergabe, nicht zum Fenster. */
    val features by lazy { PlayerFeatureState() }

    /** Eintrag, für den schon nach Untertiteln neben der Datei gesucht wurde. */
    var sidecarKey: String? = null

    private val app: Context = context.applicationContext
    private val heldUris = ArrayList<Uri>()
    private var loudness: LoudnessEnhancer? = null

    /** Lautstärke-Verstärkung in Prozent (100 = aus). */
    var boostPercent: Int = 100
        private set

    private val sessionListener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) { setupLoudness(audioSessionId) }
    }

    fun uris(): List<Uri> = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).localConfiguration?.uri }

    /** Verstärkung über 100 % live auf die Audio-Sitzung des Players anwenden. */
    fun applyBoost(percent: Int) {
        boostPercent = percent
        player.removeListener(sessionListener)
        player.addListener(sessionListener)
        if (loudness == null) setupLoudness(player.audioSessionId)
        else runCatching {
            loudness?.let { it.setTargetGain(PlayerSettingsLogic.boostGainMb(percent)); it.setEnabled(percent > 100) }
        }
    }

    private fun setupLoudness(sessionId: Int) {
        runCatching { loudness?.release() }
        loudness = null
        val gain = PlayerSettingsLogic.boostGainMb(boostPercent)
        if (gain <= 0 || sessionId == C.AUDIO_SESSION_ID_UNSET) return
        loudness = runCatching {
            LoudnessEnhancer(sessionId).also { it.setTargetGain(gain); it.setEnabled(true) }
        }.getOrNull()
    }

    /**
     * Leserechte, die eine andere App nur dem Player-Fenster gegeben hat, enden mit ihm. Vor dem Schließen auf die
     * ganze App ausdehnen, sonst scheitert Springen oder der nächste Titel; [release] gibt sie zurück.
     */
    fun holdAccess() {
        for (u in uris()) {
            val authority = u.authority ?: continue
            if (u.scheme != "content" || authority == "media" || authority.startsWith(app.packageName) || u in heldUris) continue
            runCatching {
                app.grantUriPermission(app.packageName, u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                heldUris.add(u)
            }
        }
    }

    fun release() {
        keeper?.close()
        keeper = null
        runCatching { loudness?.release() }
        loudness = null
        player.release()
        for (u in heldUris) runCatching { app.revokeUriPermission(app.packageName, u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        heldUris.clear()
    }
}
