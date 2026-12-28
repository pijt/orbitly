@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.orbitly

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.PlaybackException
import android.provider.OpenableColumns
import android.util.Rational
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

/** Videoplayer-Kern (wie MX Player): Wiedergabe, Tempo, Seitenverhältnis, Wischgesten, Pinch-Zoom, Fortsetzen, Spuren, Bild-in-Bild. */
class VideoPlayerActivity : ComponentActivity() {

    private lateinit var engine: PlayerEngine
    private lateinit var store: PlayerStore
    private var cfg = PlayerCoreConfig()

    /** Schlüssel des Eintrags, dessen Fortsetz-Position beim nächsten STATE_READY angewendet wird. */
    private var resumeKey: String? = null
    private var lastKey: String? = null
    private var durationNotedFor: String? = null
    private var tracksRestored = false
    private val nameSizeCache = HashMap<String, Pair<String, Long>>()
    private var loudness: LoudnessEnhancer? = null
    private var boostPercent = 100
    private var manualOrientation = false
    /** Sperre aus der Oberfläche: blockiert Bild-in-Bild und Tasten. */
    @Volatile private var uiLocked = false
    private var errorDialog: android.app.AlertDialog? = null
    private val handler = Handler(Looper.getMainLooper())
    private val periodicSave = object : Runnable {
        override fun run() {
            val p = engine.player
            if (PlayerKeyLogic.periodicSaveDue(p.isPlaying, cfg.resume, p.isCurrentMediaItemLive)) saveNow()
            handler.postDelayed(this, PlayerKeyLogic.SAVE_INTERVAL_MS)
        }
    }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_PIP_TOGGLE && ::engine.isInitialized) {
                PlayerPlayPause.toggle(engine.player)
                updatePipParams()
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val key = keyOf(mediaItem)
            if (key != lastKey) {
                lastKey = key
                resumeKey = if (cfg.resume && !engine.player.isCurrentMediaItemLive) key else null
            }
            tracksRestored = false
            autoSidecar(mediaItem)
        }

        override fun onTracksChanged(tracks: Tracks) {
            // Gemerkte Ton-/Untertitelwahl genau einmal pro Datei anwenden (danach gilt die Wahl des Nutzers).
            if (tracksRestored || tracks.groups.isEmpty()) return
            val key = keyOf(engine.player.currentMediaItem) ?: return
            tracksRestored = true
            PlayerTracks.restoreChoice(this@VideoPlayerActivity, engine.player, key)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            val oldKey = keyOf(oldPosition.mediaItem) ?: return
            if (oldKey == keyOf(newPosition.mediaItem)) return
            if (!cfg.resume) return
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                store.clearPosition(oldKey)
            } else {
                store.savePosition(oldKey, oldPosition.positionMs, 0L)
            }
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            applyOrientation(videoSize.width, videoSize.height)
            updatePipParams()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) { applyKeepOn(isPlaying); updatePipParams() }

        override fun onPlayerError(error: PlaybackException) {
            if (PlayerErrorLogic.isBehindLiveWindow(error.errorCode)) {
                engine.player.seekToDefaultPosition()
                engine.player.prepare()
                return
            }
            showPlayerError(error)
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) { setupLoudness(audioSessionId) }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) { applyResume(); noteDuration() }
            if (playbackState == Player.STATE_ENDED) {
                clearCurrentPosition()
            }
        }
    }

    /** true = der Start ist gescheitert (Meldung gezeigt, Activity wird beendet); dann gibt es keine Engine zu steuern. */
    private var startFailed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            initPlayer()
        } catch (e: Exception) {
            android.util.Log.w("VideoPlayer", "Start fehlgeschlagen", e)
            failStart("Der Player konnte nicht gestartet werden. Bitte öffne die Datei noch einmal.")
        }
    }

    /** Meldung auf Deutsch zeigen und die Activity beenden, statt still zu schließen. */
    private fun failStart(message: String) {
        startFailed = true
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun initPlayer() {
        cfg = PlayerCoreConfig.load(this)
        applyOrientation(0, 0)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).let {
            it.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsetsCompat.Type.systemBars())
        }

        store = PlayerStore(this)
        keepPlayingInBackground = cfg.backgroundAudio
        val (uris, index) = readUris(intent)
        if (uris.isEmpty()) {
            failStart("Es ist keine Datei zum Abspielen da. Bitte wähle ein Video aus.")
            return
        }
        recordRecent(uris, index, intent)
        val startMs = intent.getLongExtra(EXTRA_START, 0L)
        engine = PlayerEngine(this, cfg.decoder, cfg.seekExact)
        current = engine
        androidx.core.content.ContextCompat.registerReceiver(
            this, pipReceiver, IntentFilter(ACTION_PIP_TOGGLE), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        BrightnessMemory.initial(
            sessionBrightness,
            if (cfg.rememberBrightness) savedBrightness().takeIf { it >= 0f } else null,
            cfg.rememberBrightness,
        )?.let { setBrightness(this, it) }
        boostPercent = PlayerSettings.volumeBoostPercent(this)
        engine.player.repeatMode = cfg.endBehavior.repeatMode
        engine.player.pauseAtEndOfMediaItems = cfg.endBehavior.pauseAtEnd
        engine.player.addListener(listener)
        engine.load(uris, index, startMs)
        handler.postDelayed(periodicSave, PlayerKeyLogic.SAVE_INTERVAL_MS)
        PlayerSettings.defaultSpeed(this).let { if (it != 1f) engine.speed = it }
        setupLoudness(engine.player.audioSessionId)
        lastKey = keyOf(engine.player.currentMediaItem)
        applyKeepOn(engine.player.playWhenReady)
        resumeKey = if (startMs == 0L && cfg.resume && !engine.player.isCurrentMediaItemLive) lastKey else null

        setContent {
            MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme()) {
                PlayerScreen(
                    engine = engine,
                    store = store,
                    onPip = { enterPictureInPicture(force = true) },
                    onPopup = { popUp() },
                    onRotate = { rotateManually() },
                    initialBoost = boostPercent,
                    onBoost = { setBoost(it) },
                    onBrightnessDone = { saveBrightness(it) },
                    onLockedChange = { uiLocked = it; updatePipParams() },
                )
            }
        }
    }

    override fun onPause() {
        saveNow()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        if (startFailed || !::engine.isInitialized) return
        // Dienst schon im Vordergrund starten: er besitzt die MediaSession (Medientasten, Sperrbildschirm).
        PlaybackService.start(this, keyOf(engine.player.currentMediaItem)?.let { Uri.parse(it).lastPathSegment })
        // Einstellungen live übernehmen (Schalter "Hintergrund-Audio", Fortsetzen, Bildschirm an, Endverhalten).
        reloadSettings()
    }

    /** Liest die Einstellungen neu (Start der Activity und Schnellzugriff im Player). */
    fun reloadSettings() {
        if (startFailed || !::engine.isInitialized) return
        cfg = PlayerCoreConfig.load(this).copy(orientation = cfg.orientation)
        keepPlayingInBackground = cfg.backgroundAudio
        engine.player.repeatMode = cfg.endBehavior.repeatMode
        engine.player.pauseAtEndOfMediaItems = cfg.endBehavior.pauseAtEnd
        applyKeepOn(engine.player.playWhenReady)
        updatePipParams()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (startFailed || !::engine.isInitialized) return
        val (uris, index) = readUris(intent)
        if (uris.isEmpty()) return
        recordRecent(uris, index, intent)
        saveNow()
        errorDialog?.dismiss()
        val startMs = intent.getLongExtra(EXTRA_START, 0L)
        try {
            engine.load(uris, index, startMs)
        } catch (e: Exception) {
            android.util.Log.w("VideoPlayer", "Liste nicht geladen", e)
            Toast.makeText(this, "Die Dateien konnten nicht geladen werden. Bitte öffne sie noch einmal.", Toast.LENGTH_LONG).show()
            return
        }
        lastKey = keyOf(engine.player.currentMediaItem)
        resumeKey = if (startMs == 0L && cfg.resume && !engine.player.isCurrentMediaItemLive) lastKey else null
    }

    /** Fehlerdialog mit Klartext und passenden Optionen. */
    private fun showPlayerError(error: PlaybackException) {
        if (isFinishing || isDestroyed) return
        errorDialog?.dismiss()
        val p = engine.player
        val opt = PlayerErrorLogic.options(error.errorCode, p.hasNextMediaItem(), engine.preferSoftware)
        val name = p.currentMediaItem?.localConfiguration?.uri?.let { PlayerNames.load(this, it) }
        val b = android.app.AlertDialog.Builder(this)
            .setTitle("Wiedergabe nicht möglich")
            .setMessage(PlayerErrorAdvice.dialogText(name, error.errorCode, opt.software))
            .setPositiveButton("Wiederholen") { _, _ -> p.prepare(); p.play() }
            .setOnCancelListener { }
        if (opt.next) b.setNeutralButton("Weiter zur nächsten Datei") { _, _ ->
            p.seekToNextMediaItem(); p.prepare(); p.play()
        }
        if (opt.software) b.setNegativeButton("Mit Software-Dekoder") { _, _ ->
            engine.preferSoftware = true
            p.prepare(); p.play()
        } else b.setNegativeButton("Schließen", null)
        errorDialog = b.show()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val a = PlayerKeyLogic.map(keyCode)
        if (a == null || uiLocked || !::engine.isInitialized) return super.onKeyDown(keyCode, event)
        if (event.repeatCount > 0 && !PlayerKeyLogic.repeats(a)) return true
        val p = engine.player
        val step = PlayerSettings.seekStepMs(this)
        when (a) {
            PlayerKeyLogic.Action.TOGGLE -> PlayerPlayPause.toggle(p)
            PlayerKeyLogic.Action.PLAY -> p.play()
            PlayerKeyLogic.Action.PAUSE -> p.pause()
            PlayerKeyLogic.Action.SEEK_BACK -> engine.seekBy(-step)
            PlayerKeyLogic.Action.SEEK_FORWARD -> engine.seekBy(step)
            PlayerKeyLogic.Action.NEXT -> if (p.hasNextMediaItem()) p.seekToNextMediaItem()
            PlayerKeyLogic.Action.PREVIOUS -> if (p.hasPreviousMediaItem()) p.seekToPreviousMediaItem() else p.seekTo(0L)
        }
        return true
    }

    override fun onStop() {
        super.onStop()
        if (startFailed || !::engine.isInitialized) return
        // Hintergrund-Audio: nur pausieren, wenn der Schalter aus ist; sonst Wiedergabedienst (Benachrichtigung).
        keepPlayingInBackground = PlayerSettings.backgroundPlayback(this)
        cfg = cfg.copy(backgroundAudio = keepPlayingInBackground)
        if (!keepPlayingInBackground) engine.player.pause()
        else if (engine.player.playWhenReady && !isChangingConfigurations && !isInPictureInPictureMode) {
            val t = lastKey?.let { Uri.parse(it).lastPathSegment }
            PlaybackService.start(this, t)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!cfg.backgroundAudio && !uiLocked) enterPictureInPicture(force = false)
    }

    override fun onDestroy() {
        handler.removeCallbacks(periodicSave)
        errorDialog?.dismiss()
        runCatching { loudness?.release() }
        loudness = null
        runCatching { unregisterReceiver(pipReceiver) }
        if (::engine.isInitialized) {
            runCatching { engine.player.removeListener(listener) }
            if (isFinishing) PlaybackService.stop(this)
            if (current === engine) current = null
            engine.release()
        }
        super.onDestroy()
    }

    /** Lautstärke-Verstärkung über 100 % (Einstellung) per LoudnessEnhancer an der ExoPlayer-Audio-Session. */
    private fun setupLoudness(sessionId: Int) {
        runCatching { loudness?.release() }
        loudness = null
        val gain = PlayerSettingsLogic.boostGainMb(boostPercent)
        if (gain <= 0 || sessionId == C.AUDIO_SESSION_ID_UNSET) return
        loudness = runCatching {
            LoudnessEnhancer(sessionId).also { it.setTargetGain(gain); it.setEnabled(true) }
        }.getOrNull()
    }

    /** Boost-Stufe (100..200 %) live auf den LoudnessEnhancer anwenden. */
    private fun setBoost(percent: Int) {
        boostPercent = percent
        if (loudness == null && percent > 100) setupLoudness(engine.player.audioSessionId)
        else runCatching {
            loudness?.let { it.setTargetGain(PlayerSettingsLogic.boostGainMb(percent)); it.setEnabled(percent > 100) }
        }
    }

    private fun savedBrightness(): Float =
        getSharedPreferences("player_store", Context.MODE_PRIVATE).getFloat("player_last_brightness", -1f)

    /** Helligkeit für die Sitzung merken, optional dauerhaft. */
    private fun saveBrightness(level: Float) {
        sessionBrightness = level
        if (cfg.rememberBrightness) {
            getSharedPreferences("player_store", Context.MODE_PRIVATE).edit().putFloat("player_last_brightness", level).apply()
        }
    }

    /** Dreh-Knopf: Ausrichtung wechseln (bleibt für die Dauer dieses Players). */
    private fun rotateManually() {
        manualOrientation = true
        requestedOrientation = OrientationLogic.rotated(requestedOrientation)
    }

    private fun applyOrientation(w: Int, h: Int) {
        if (manualOrientation) return
        val req = OrientationLogic.requested(cfg.orientation, w, h)
        if (requestedOrientation != req) requestedOrientation = req
    }

    /** Bildschirm nur während der Wiedergabe an lassen (wenn eingestellt). */
    private fun applyKeepOn(playing: Boolean) {
        if (cfg.keepScreenOn && playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun keyOf(item: MediaItem?): String? = item?.localConfiguration?.uri?.toString()

    /** Merkt die Dauer des laufenden Videos in „Zuletzt gespielt“ (für den Fortschrittsbalken der Startansicht). */
    private fun noteDuration() {
        if (!::engine.isInitialized) return
        val p = engine.player
        val key = keyOf(p.currentMediaItem) ?: return
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: return
        if (p.isCurrentMediaItemLive || durationNotedFor == key) return
        durationNotedFor = key
        PlayerRecents(this).setDuration(key, dur)
    }

    private fun applyResume() {
        val key = resumeKey ?: return
        resumeKey = null
        val p = engine.player
        val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        val at = store.resumePosition(key, dur, stableKeyOfCurrent())
        if (at > 0) p.seekTo(at)
    }

    private fun saveNow() {
        if (!::engine.isInitialized || !cfg.resume) return
        if (engine.player.isCurrentMediaItemLive) return
        if (resumeKey != null) return // Fortsetz-Position noch nicht angewendet, nichts überschreiben
        val p = engine.player
        val key = keyOf(p.currentMediaItem) ?: return
        if (p.playbackState == Player.STATE_ENDED) {
            clearCurrentPosition()
            return
        }
        val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        store.savePosition(key, p.currentPosition, dur, stableKeyOfCurrent())
    }

    private fun clearCurrentPosition() {
        val key = keyOf(engine.player.currentMediaItem) ?: return
        store.clearPosition(key, stableKeyOfCurrent())
    }

    /** Stabiler Schlüssel (Name+Größe+Dauer) des aktuellen Eintrags; null bei Netz-Streams oder unbekannten Werten. */
    private fun stableKeyOfCurrent(): String? {
        val p = engine.player
        val uri = p.currentMediaItem?.localConfiguration?.uri ?: return null
        if (uri.scheme == "http" || uri.scheme == "https") return null
        val ns = nameSizeCache[uri.toString()] ?: nameAndSize(uri)?.also { nameSizeCache[uri.toString()] = it } ?: return null
        val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: return null
        return PositionKeys.stable(ns.first, ns.second, dur)
    }

    private fun nameAndSize(uri: Uri): Pair<String, Long>? = runCatching {
        if (uri.scheme == "file") {
            val f = java.io.File(uri.path ?: return null)
            return f.name to f.length()
        }
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getString(0) ?: return null
                n to c.getLong(1)
            } else null
        }
    }.getOrNull()

    /** Passende Untertitel neben einem file://-Video laden (nur, solange noch keine Untertitel am Eintrag hängen). */
    private fun autoSidecar(item: MediaItem?) {
        val conf = item?.localConfiguration ?: return
        if (conf.subtitleConfigurations.isNotEmpty()) return
        if (!PlayerSettings.subtitleAutoLoad(this)) return
        PlayerTracks.autoLoadSidecarAsync(this, engine.player, conf.uri)
    }

    /** Bild-in-Bild. [force] = false: nur, wenn gerade ein Video läuft (beim Verlassen der App). */
    fun enterPictureInPicture(force: Boolean) {
        val p = engine.player
        val size = p.videoSize
        if (size.width <= 0 || size.height <= 0) {
            if (force) Toast.makeText(this, "Bild-in-Bild geht erst, wenn ein Video zu sehen ist.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!force && !p.isPlaying) return
        if (uiLocked) return
        val entered = runCatching { enterPictureInPictureMode(pipParams()) }.getOrDefault(false)
        if (force && !entered) {
            Toast.makeText(this, "Bild-in-Bild ist auf diesem Gerät nicht verfügbar oder für Orbitly ausgeschaltet.", Toast.LENGTH_LONG).show()
        }
    }

    /** PiP-Parameter: Seitenverhältnis, Play/Pause-Aktion, ab API 31 automatisches Betreten bei Wiedergabe. */
    private fun pipParams(): PictureInPictureParams {
        val p = engine.player
        val b = PictureInPictureParams.Builder()
        val size = p.videoSize
        if (size.width > 0 && size.height > 0) {
            val (n, d) = PipRatio.clamp(size.width, size.height)
            b.setAspectRatio(Rational(n, d))
        }
        val playing = p.playWhenReady
        val pi = PendingIntent.getBroadcast(
            this, 0, Intent(ACTION_PIP_TOGGLE).setPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val icon = Icon.createWithResource(
            this, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        val label = if (playing) "Pause" else "Wiedergabe"
        b.setActions(listOf(RemoteAction(icon, label, label, pi)))
        if (Build.VERSION.SDK_INT >= 31) {
            b.setAutoEnterEnabled(playing && !cfg.backgroundAudio && !uiLocked && size.width > 0)
        }
        return b.build()
    }

    private fun updatePipParams() {
        if (!::engine.isInitialized) return
        runCatching { setPictureInPictureParams(pipParams()) }
    }

    /** Als schwebendes Fenster weiterspielen und diesen Player schließen. */
    private fun popUp() {
        val p = engine.player
        val list = (0 until p.mediaItemCount).mapNotNull { p.getMediaItemAt(it).localConfiguration?.uri }
        if (list.isEmpty()) return
        if (FloatingPlayer.show(this, list, p.currentMediaItemIndex, p.currentPosition)) {
            finish()
        } else {
            Toast.makeText(this, "Für das Pop-up fehlt eine Erlaubnis: Schalte in den Android-Einstellungen „Über anderen Apps anzeigen“ für Orbitly ein.", Toast.LENGTH_LONG).show()
        }
    }

    /** Trägt das geöffnete Medium in „Zuletzt gespielt“ der Startansicht ein (r10-C). */
    private fun recordRecent(uris: List<Uri>, index: Int, i: Intent) {
        val uri = uris.getOrNull(index) ?: return
        runCatching {
            val name = if (uri.scheme == "content") {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            } else null
            val mime = i.type ?: runCatching { contentResolver.getType(uri) }.getOrNull()
            val title = PlayerHomeLogic.displayTitle(name, uri.toString())
            PlayerRecents(this).record(RecentItem(uri.toString(), title, PlayerHomeLogic.isVideo(mime, name ?: title)))
        }
    }

    /** Reihenfolge: Token (lange Playlist) -> EXTRA_URIS -> erste Uri aus ClipData (Token verloren) -> data. */
    private fun readUris(i: Intent): Pair<List<Uri>, Int> {
        PlaylistHandoff.get(i.getStringExtra(PlaylistHandoff.EXTRA_TOKEN))?.let { h ->
            if (h.uris.isNotEmpty()) return h.uris.map { Uri.parse(it) } to h.index.coerceIn(0, h.uris.size - 1)
        }
        val list = i.getParcelableArrayListExtra<Uri>(EXTRA_URIS)
        if (!list.isNullOrEmpty()) return list to i.getIntExtra(EXTRA_INDEX, 0)
        val clip = i.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (clip != null) return listOf(clip) to 0
        val data = i.data
        return if (data != null) listOf(data) to 0 else emptyList<Uri>() to 0
    }

    companion object {
        const val EXTRA_URIS = "app.orbitly.player.URIS"
        const val EXTRA_INDEX = "app.orbitly.player.INDEX"
        const val EXTRA_START = "app.orbitly.player.START"
        private const val ACTION_PIP_TOGGLE = "app.orbitly.player.PIP_TOGGLE"

        /** Helligkeit dieser App-Sitzung (null = Systemwert). */
        @Volatile
        private var sessionBrightness: Float? = null

        /** Hook für Paket 7/8/9: aktive Engine (null, wenn kein Player offen). */
        @Volatile
        var current: PlayerEngine? = null
            private set

        /** true = bei onStop nicht pausieren (Schalter "Hintergrund-Audio"). */
        @Volatile
        var keepPlayingInBackground: Boolean = false

        fun start(context: Context, uris: List<Uri>, index: Int = 0, startMs: Long = 0L) {
            val i = Intent(context, VideoPlayerActivity::class.java)
                .putExtra(EXTRA_INDEX, index)
                .putExtra(EXTRA_START, startMs)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (PlaylistHandoff.needsHandoff(uris.size)) {
                // Lange Liste: nur ein Token im Intent, ClipData nur für die erste Uri.
                i.putExtra(PlaylistHandoff.EXTRA_TOKEN, PlaylistHandoff.put(uris.map { it.toString() }, index))
                i.clipData = android.content.ClipData.newRawUri("video", uris[0])
            } else {
                i.putParcelableArrayListExtra(EXTRA_URIS, ArrayList(uris))
                if (uris.isNotEmpty()) {
                    i.clipData = android.content.ClipData.newRawUri("video", uris[0]).also { cd ->
                        uris.drop(1).forEach { cd.addItem(android.content.ClipData.Item(it)) }
                    }
                }
            }
            if (context !is android.app.Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(i)
            } catch (e: Exception) {
                android.util.Log.w("VideoPlayer", "Player nicht geöffnet", e)
                Toast.makeText(
                    context.applicationContext,
                    "Der Player konnte nicht geöffnet werden. Bitte versuche es noch einmal.",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
}

@Composable
private fun PlayerScreen(
    engine: PlayerEngine,
    store: PlayerStore,
    onPip: () -> Unit,
    onPopup: () -> Unit,
    onRotate: () -> Unit,
    initialBoost: Int,
    onBoost: (Int) -> Unit,
    onBrightnessDone: (Float) -> Unit,
    onLockedChange: (Boolean) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as ComponentActivity
    val audio = remember { activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val player = engine.player
    val slop = LocalViewConfiguration.current.touchSlop

    var size by remember { mutableStateOf(IntSize.Zero) }
    var aspect by remember { mutableStateOf(PlayerSettings.defaultAspect(context)) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var playing by remember { mutableStateOf(player.playWhenReady) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var videoW by remember { mutableStateOf(0) }
    var videoH by remember { mutableStateOf(0) }
    var mediaUri by remember { mutableStateOf(player.currentMediaItem?.localConfiguration?.uri) }
    val title = rememberPlayerName(mediaUri)
    var playState by remember { mutableIntStateOf(player.playbackState) }
    // Steuerleiste: offenes Menü, Finger auf der Leiste, letzte Berührung (startet die Ausblendzeit neu).
    var barBusy by remember { mutableStateOf(false) }
    var barTouched by remember { mutableStateOf(false) }
    var barTick by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    // Hinweis, wenn das Gerät das Bild der Datei nicht darstellen kann (der Player meldet dann keinen Fehler).
    var pictureNotice by remember { mutableStateOf<String?>(null) }
    var soundNoticeFor by remember { mutableStateOf<String?>(null) }
    var controls by remember { mutableStateOf(true) }
    var hud by remember { mutableStateOf<PlayerHudState?>(null) }
    var hudTick by remember { mutableStateOf(0) }
    var locked by remember { mutableStateOf(false) }
    var inPip by remember { mutableStateOf(false) }
    var subMenu by remember { mutableStateOf(false) }
    var subMenuAudio by remember { mutableStateOf(false) }
    var infoOpen by remember { mutableStateOf(false) }
    var subSize by remember { mutableFloatStateOf(store.subtitleSize) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    // Einstellungen (Player-Einstellungen, Paket 9)
    // Bei jedem Start der Activity neu lesen, damit geänderte Einstellungen sofort wirken.
    var settingsTick by remember { mutableIntStateOf(0) }
    DisposableEffect(activity) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_START) settingsTick++ }
        activity.lifecycle.addObserver(obs)
        onDispose { activity.lifecycle.removeObserver(obs) }
    }
    val brightnessOn = remember(settingsTick) { PlayerSettings.brightnessGestureEnabled(context) }
    val volumeOn = remember(settingsTick) { PlayerSettings.volumeGestureEnabled(context) }
    val seekOn = remember(settingsTick) { PlayerSettings.seekGestureEnabled(context) }
    val brightnessSens = remember(settingsTick) { PlayerSettings.brightnessSensitivity(context) }
    val volumeSens = remember(settingsTick) { PlayerSettings.volumeSensitivity(context) }
    val seekSens = remember(settingsTick) { PlayerSettings.seekSensitivity(context) }
    val seekStepMs = remember(settingsTick) { PlayerSettings.seekStepMs(context) }
    val handSide = remember(settingsTick) { PlayerHomePrefs(context).handSide }
    val doubleTap = remember(settingsTick) { PlayerSettings.doubleTapAction(context) }
    // Lang drücken = zeitweise 2-faches Tempo; gemerkt wird das vorherige Tempo.
    var fastRestore by remember { mutableStateOf<Float?>(null) }
    var fastNow by remember { mutableStateOf(PlayerKeyLogic.FAST_SPEED) }
    var boostNow by remember { mutableIntStateOf(initialBoost) }
    // Schlaf-Timer und A-B-Schleife laufen unabhängig von der Steuerleiste.
    val features = remember { PlayerFeatureState() }
    LaunchedEffect(player) {
        while (true) {
            if (features.tick(player)) { hud = PlayerHudState(HudKind.INFO, "Schlaf-Timer abgelaufen"); hudTick++ }
            delay(250)
        }
    }
    // Sperre: Zurück-Taste wird geschluckt, nur Entsperren beendet die Sperre.
    BackHandler(enabled = locked) {
        controls = true; barTick++
        Toast.makeText(context, "Gesperrt – unten rechts auf „Entsperren“ tippen", Toast.LENGTH_SHORT).show()
    }

    DisposableEffect(player) {
        fun checkTracks(t: Tracks) {
            val hasVideo = t.containsType(C.TRACK_TYPE_VIDEO)
            val videoOk = t.isTypeSupported(C.TRACK_TYPE_VIDEO, /* allowExceedsCapabilities= */ true)
            val text = PlayerTrackNotice.text(
                hasVideo = hasVideo, videoOk = videoOk,
                hasAudio = t.containsType(C.TRACK_TYPE_AUDIO),
                audioOk = t.isTypeSupported(C.TRACK_TYPE_AUDIO, /* allowExceedsCapabilities= */ true),
            )
            pictureNotice = if (hasVideo && !videoOk) text else null
            val key = player.currentMediaItem?.localConfiguration?.uri?.toString()
            if (text != null && pictureNotice == null && soundNoticeFor != key) {
                soundNoticeFor = key
                Toast.makeText(context, text, Toast.LENGTH_LONG).show()
            }
        }
        val l = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) { checkTracks(tracks) }
            override fun onPlaybackStateChanged(playbackState: Int) { playState = playbackState }
            override fun onPlayerError(error: PlaybackException) { controls = true }
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = player.playWhenReady }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { playing = playWhenReady }
            override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) { videoW = v.width; videoH = v.height }
            override fun onMediaItemTransition(m: androidx.media3.common.MediaItem?, reason: Int) {
                mediaUri = m?.localConfiguration?.uri
                features.loop = AbLoop()
            }
        }
        player.addListener(l)
        mediaUri = player.currentMediaItem?.localConfiguration?.uri
        playState = player.playbackState
        checkTracks(player.currentTracks)
        onDispose { player.removeListener(l) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            pos = player.currentPosition
            dur = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            inPip = activity.isInPictureInPictureMode
            delay(300)
        }
    }
    LaunchedEffect(hudTick) {
        if (hud != null) { delay(1000); hud = null }
    }
    // Ausblenden nur bei laufender Wiedergabe; nie mit offenem Menü oder unter TalkBack. Die in Android
    // eingestellte „Zeit zum Reagieren“ gilt auch hier.
    LaunchedEffect(controls, playing, playState, barBusy, barTouched, barTick) {
        if (!controls) return@LaunchedEffect
        val am = activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val wait = PlayerAutoHide.delayMs(
            active = playing && (playState == Player.STATE_READY || playState == Player.STATE_BUFFERING),
            busy = barBusy || barTouched,
            touchExploration = am.isTouchExplorationEnabled,
            recommendedMs = am.getRecommendedTimeoutMillis(
                PlayerAutoHide.DEFAULT_MS,
                AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_ICONS or
                    AccessibilityManager.FLAG_CONTENT_TEXT,
            ),
        ) ?: return@LaunchedEffect
        delay(wait)
        if (!am.isTouchExplorationEnabled) controls = false
    }
    // Ladeanzeige erst nach einer halben Sekunde, damit sie bei kurzen Sprüngen nicht flackert.
    LaunchedEffect(playState, playing) {
        loading = false
        if (playState == Player.STATE_BUFFERING && playing) { delay(500); loading = true }
    }

    fun showHud(s: PlayerHudState) { hud = s; hudTick++ }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { size = it }
    ) {
        val density = LocalDensity.current
        val edgeGuardPx = PlayerGestureMath.EDGE_GUARD_DP * density.density
        val orig = aspect == AspectMode.ORIGINAL && videoW > 0 && videoH > 0
        val videoMod = if (orig) {
            Modifier
                .align(Alignment.Center)
                .requiredSizePx(videoW, videoH, density)
        } else if (aspect.ratio != null) {
            Modifier.align(Alignment.Center).aspectRatio(aspect.ratio!!)
        } else Modifier.fillMaxSize()

        AndroidView(
            modifier = videoMod.graphicsLayer {
                scaleX = zoom; scaleY = zoom
                translationX = pan.x; translationY = pan.y
            },
            factory = { ctx ->
                val exo = player
                PlayerView(ctx).apply {
                    useController = false
                    this.player = exo
                    layoutParams = ViewGroup.LayoutParams(-1, -1)
                    setKeepContentOnPlayerReset(true)
                    SubtitleStyleStore.applyTo(ctx, this)
                    playerViewRef = this
                }
            },
            update = { v ->
                PlayerTracks.setSubtitleSize(v, subSize)
                v.resizeMode = when (aspect) {
                    AspectMode.FIT, AspectMode.ORIGINAL -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    AspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    AspectMode.STRETCH, AspectMode.R16_9, AspectMode.R4_3, AspectMode.R21_9 ->
                        AspectRatioFrameLayout.RESIZE_MODE_FILL
                }
            }
        )

        // Gestenfläche: Tippen / Doppeltippen
        Box(
            Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = "Video"
                    onClick(label = if (controls) "Bedienelemente ausblenden" else "Bedienelemente einblenden") {
                        controls = !controls
                        true
                    }
                }
                .pointerInput(size, settingsTick, locked) {
                    detectTapGestures(
                        onPress = {
                            tryAwaitRelease()
                            fastRestore?.let { engine.speed = it; fastRestore = null; hud = null }
                        },
                        onLongPress = {
                            if (!locked && fastRestore == null) {
                                fastRestore = engine.speed
                                fastNow = PlayerKeyLogic.FAST_SPEED
                                engine.speed = fastNow
                                hud = null
                            }
                        },
                        onTap = { controls = !controls },
                        onDoubleTap = { o ->
                            if (!locked) {
                                when (doubleTap) {
                                    DoubleTapAction.NONE -> {
                                        val zone = PlayerGestureMath.tapZone(o.x, size.width.toFloat())
                                        if (PlayerGestureMath.doubleTapResetsZoom(doubleTap, zone, zoom)) {
                                            zoom = 1f; pan = Offset.Zero
                                        }
                                    }
                                    DoubleTapAction.PLAY_PAUSE -> showHud(PlayerHudState(HudKind.INFO, if (PlayerPlayPause.toggle(player)) "Wiedergabe" else "Pause"))
                                    DoubleTapAction.SEEK_ZONES -> {
                                        val zone = PlayerGestureMath.tapZone(o.x, size.width.toFloat())
                                        if (zone == PlayerGestureMath.TapZone.TOGGLE) {
                                            showHud(PlayerHudState(HudKind.INFO, if (PlayerPlayPause.toggle(player)) "Wiedergabe" else "Pause"))
                                        } else {
                                            val upper = if (dur > 0) dur else Long.MAX_VALUE
                                            val cur = player.currentPosition
                                            val t = if (zone == PlayerGestureMath.TapZone.BACK) (cur - seekStepMs).coerceAtLeast(0L)
                                            else (cur + seekStepMs).coerceAtMost(upper)
                                            player.seekTo(t)
                                            showHud(PlayerHudLogic.seek(t - cur, t))
                                        }
                                    }
                                }
                            }
                        }
                    )
                }
                // Wischen (ein Finger) und Pinch-Zoom (zwei Finger)
                .pointerInput(size, locked, settingsTick) {
                    if (locked) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        var kind = PlayerGestureMath.Kind.NONE
                        val guarded = PlayerGestureMath.inEdgeGuard(
                            down.position.x, down.position.y, w, h, edgeGuardPx
                        )
                        var zooming = false
                        var total = Offset.Zero
                        val startPos = player.currentPosition
                        val startBright = currentBrightness(activity)
                        val startVol = VolumeBoostMath.combined(
                            audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                                audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1),
                            boostNow
                        )
                        var brightChanged: Float? = null
                        var seekTo = startPos
                        var fastTracking = false
                        var fastBase = 0f
                        var fastDx = 0f
                        do {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val pressed = ev.changes.count { it.pressed }
                            if (pressed >= 2) {
                                zooming = true
                                zoom = PlayerGestureMath.clampZoom(zoom * ev.calculateZoom())
                                val p = ev.calculatePan()
                                pan = Offset(
                                    PlayerGestureMath.clampPan(pan.x + p.x, zoom, w),
                                    PlayerGestureMath.clampPan(pan.y + p.y, zoom, h)
                                )
                                ev.changes.forEach { it.consume() }
                            } else if (!zooming && pressed == 1) {
                                val c = ev.changes.first { it.pressed }
                                if (fastRestore != null) {
                                    // Langes Drücken aktiv: Wischen links/rechts ändert das Tempo (0,2x..8x)
                                    if (!fastTracking) { fastTracking = true; fastBase = fastNow; fastDx = 0f }
                                    fastDx += c.positionChange().x
                                    fastNow = FastSpeedMath.afterSwipe(fastBase, fastDx, w)
                                    engine.speed = fastNow
                                    c.consume()
                                    continue
                                }
                                if (zoom > 1.01f) {
                                    // gezoomt: Ein-Finger-Ziehen verschiebt das Bild
                                    val d = c.positionChange()
                                    pan = Offset(
                                        PlayerGestureMath.clampPan(pan.x + d.x, zoom, w),
                                        PlayerGestureMath.clampPan(pan.y + d.y, zoom, h)
                                    )
                                    c.consume()
                                    continue
                                }
                                total += c.positionChange()
                                if (guarded) continue
                                if (kind == PlayerGestureMath.Kind.NONE) {
                                    kind = PlayerGestureMath.classify(total.x, total.y, down.position.x, w, slop)
                                }
                                when (kind) {
                                    PlayerGestureMath.Kind.SEEK -> if (seekOn) {
                                        seekTo = PlayerGestureMath.seekTarget(
                                            startPos, PlayerSettingsLogic.scaled(total.x, seekSens), w, dur
                                        )
                                        showHud(PlayerHudLogic.seek(seekTo - startPos, seekTo))
                                        c.consume()
                                    }
                                    PlayerGestureMath.Kind.BRIGHTNESS -> if (brightnessOn) {
                                        val l = PlayerGestureMath.levelAfterDrag(
                                            startBright, PlayerSettingsLogic.scaled(total.y, brightnessSens), h
                                        )
                                        setBrightness(activity, l)
                                        brightChanged = l
                                        showHud(PlayerHudLogic.brightness(l))
                                        c.consume()
                                    }
                                    PlayerGestureMath.Kind.VOLUME -> if (volumeOn) {
                                        val total2 = VolumeBoostMath.afterDrag(
                                            startVol, PlayerSettingsLogic.scaled(total.y, volumeSens), h
                                        )
                                        val (frac, boost) = VolumeBoostMath.split(total2)
                                        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                        val level = Math.round(frac * max)
                                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0)
                                        if (boost != boostNow) { boostNow = boost; onBoost(boost) }
                                        showHud(PlayerHudLogic.volume(level, max, boost))
                                        c.consume()
                                    }
                                    PlayerGestureMath.Kind.NONE -> {}
                                }
                            }
                        } while (ev.changes.any { it.pressed })
                        if (kind == PlayerGestureMath.Kind.SEEK && seekOn && !zooming) player.seekTo(seekTo)
                        brightChanged?.let { onBrightnessDone(it) }
                    }
                }
        )

        if (!inPip) pictureNotice?.let {
            Text(
                it,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(24.dp)
                    .widthIn(max = 420.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        if (!inPip && loading && hud == null) Box(
            Modifier.align(Alignment.Center).background(Color(0x99000000), CircleShape).padding(12.dp)
        ) {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.size(40.dp).semantics { contentDescription = "Video wird geladen" },
            )
        }

        if (controls && !inPip) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    // Dunkel genug, damit weiße Schrift auch über hellem Video gut lesbar ist.
                    .background(Color(0xCC000000))
                    // Fängt Tipper neben die Knöpfe ab (sonst schaltet das Video darunter) und meldet Berührungen.
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            barTouched = true
                            try {
                                do { val e = awaitPointerEvent(PointerEventPass.Initial) } while (e.changes.any { it.pressed })
                            } finally {
                                barTouched = false
                                barTick++
                            }
                        }
                    }
                    .navigationBarsPadding()
            ) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Column {
                        // Steuerleiste (Paket 8/11): Titel, Schnellmenü, Position, Sperre, A-B, Liste, Tempo
                        PlayerControls(
                            player = player,
                            locked = locked,
                            onLockChange = { locked = it; onLockedChange(it) },
                            title = title,
                            onBack = { activity.finish() },
                            aspectLabel = aspect.label,
                            onAspectClick = {
                                aspect = aspect.next()
                                zoom = 1f; pan = Offset.Zero
                                showHud(PlayerHudState(HudKind.INFO, aspect.label))
                            },
                            onAudioClick = { subMenuAudio = true; subMenu = true },
                            onSubtitleClick = { subMenuAudio = false; subMenu = true },
                            onHud = { showHud(it) },
                            features = features,
                            onInfoClick = { infoOpen = true },
                            onSettingsChanged = { (activity as? VideoPlayerActivity)?.reloadSettings(); settingsTick++ },
                            handSide = handSide,
                            onBusyChange = { barBusy = it },
                            onSleepChange = { m ->
                                if (m != null) showHud(PlayerHudState(HudKind.INFO, "Schlaf-Timer " + PlayerHudLogic.sleepLabel(m)))
                            },
                        )
                        if (!locked) {
                            // Einhand rechts: Leiste startet am rechten Ende (Daumen); links am linken. Knöpfe dann 56 dp.
                            val quickScroll = rememberScrollState()
                            LaunchedEffect(handSide, quickScroll.maxValue > 0) {
                                if (PlayerHomeLogic.scrollToEnd(handSide)) quickScroll.scrollTo(quickScroll.maxValue) else quickScroll.scrollTo(0)
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(quickScroll)
                                    .semantics { isTraversalGroup = true },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val big = Modifier.heightIn(min = PlayerHomeLogic.buttonMinDp(handSide).dp)
                                val white = playerBarButtonColors()
                                val stepS = (seekStepMs / 1000L).toInt()
                                TextButton(
                                    onClick = { engine.seekBy(-seekStepMs) },
                                    colors = white,
                                    modifier = big.semantics { contentDescription = PlayerHudLogic.jumpDescription(seconds = stepS, forward = false) },
                                ) { Text("-" + seekStepMs / 1000 + " s zurück") }
                                TextButton(
                                    onClick = { engine.seekBy(seekStepMs) },
                                    colors = white,
                                    modifier = big.semantics { contentDescription = PlayerHudLogic.jumpDescription(seconds = stepS, forward = true) },
                                ) { Text("+" + seekStepMs / 1000 + " s vor") }
                                TextButton(onClick = onRotate, colors = white, modifier = big) { Text("Drehen") }
                                TextButton(onClick = onPopup, colors = white, modifier = big) { Text("Pop-up") }
                                TextButton(onClick = onPip, colors = white, modifier = big) { Text("Bild-in-Bild") }
                            }
                        }
                    }
                }
            }
        }

        // Über der Steuerleiste zeichnen: im Querformat reicht sie bis in die Bildmitte und würde die Anzeige verdecken.
        if (!inPip) PlayerHudOverlay(hud, Modifier.align(Alignment.Center))
        if (!inPip && fastRestore != null) FastSpeedBar(
            fastNow,
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 12.dp),
        )

        if (infoOpen) {
            val vf = player.videoFormat
            val af = player.audioFormat
            val lines = PlayerHudLogic.infoLines(
                vf?.sampleMimeType, vf?.width ?: 0, vf?.height ?: 0, vf?.frameRate ?: 0f, maxOf(vf?.bitrate ?: 0, 0),
                af?.sampleMimeType, af?.channelCount ?: 0, af?.sampleRate ?: 0, maxOf(af?.bitrate ?: 0, 0),
                dur,
            )
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { infoOpen = false },
                confirmButton = { TextButton(onClick = { infoOpen = false }) { Text("Schließen") } },
                title = { Text("Informationen") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        if (lines.isEmpty()) Text("Keine Informationen verfügbar.")
                        lines.forEach { (k, v) -> Text("$k: $v") }
                    }
                },
            )
        }

        // Untertitel und Tonspur (Paket 12)
        if (subMenu) {
            SubtitleMenu(
                player = player,
                playerView = playerViewRef,
                onDismiss = { subMenu = false },
                audioFirst = subMenuAudio,
                initialSize = subSize,
                onSizeChange = { store.subtitleSize = it; subSize = it },
                onOffsetChange = { showHud(PlayerHudState(HudKind.INFO, "Versatz " + SubtitleSupport.formatOffset(it))) },
            )
        }
    }
}

private fun Modifier.requiredSizePx(w: Int, h: Int, d: androidx.compose.ui.unit.Density): Modifier =
    this.then(with(d) { Modifier.requiredSize(w.toDp(), h.toDp()) })

private fun currentBrightness(a: ComponentActivity): Float {
    val b = a.window.attributes.screenBrightness
    if (b >= 0f) return b
    return try {
        android.provider.Settings.System.getInt(a.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
    } catch (e: Exception) { 0.5f }
}

private fun setBrightness(a: ComponentActivity, level: Float) {
    val lp = a.window.attributes
    lp.screenBrightness = level.coerceIn(0.01f, 1f)
    a.window.attributes = lp
}
