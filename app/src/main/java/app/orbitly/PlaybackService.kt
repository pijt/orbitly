package app.orbitly

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import android.provider.OpenableColumns
import androidx.media3.common.Player

/** Reine Logik des Wiedergabedienstes (testbar). */
object PlaybackLogic {
    const val ACTION_PLAY_PAUSE = "app.orbitly.playback.PLAY_PAUSE"
    const val ACTION_NEXT = "app.orbitly.playback.NEXT"
    const val ACTION_PREV = "app.orbitly.playback.PREV"
    const val ACTION_STOP = "app.orbitly.playback.STOP"

    /** Framework-PlaybackState-Konstante aus dem Player-Zustand. */
    fun sessionState(playerState: Int, playWhenReady: Boolean): Int = when (playerState) {
        Player.STATE_BUFFERING -> PlaybackState.STATE_BUFFERING
        Player.STATE_READY -> if (playWhenReady) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        Player.STATE_ENDED -> PlaybackState.STATE_STOPPED
        else -> PlaybackState.STATE_NONE
    }

    /** Zielposition für die Zeitleiste: negativ -> 0, hinter dem Ende -> Ende (Dauer unbekannt <= 0: nur nicht negativ). */
    fun clampSeek(positionMs: Long, durationMs: Long): Long {
        val p = positionMs.coerceAtLeast(0L)
        return if (durationMs > 0) p.coerceAtMost(durationMs) else p
    }

    /** Dauer für die Sitzungs-Metadaten; unbekannt (C.TIME_UNSET, negativ) -> -1. */
    fun metaDuration(durationMs: Long): Long = if (durationMs > 0) durationMs else -1L

    /** Titel für die Benachrichtigung; leer -> Ersatztext. */
    fun title(t: String?): String = t?.trim().takeUnless { it.isNullOrEmpty() } ?: "Wiedergabe"

    /** Titel des laufenden Eintrags: Titel aus der Datei, sonst Dateiname, sonst aus der Adresse. Reine Nummern (MediaStore-Ids) sagen nichts aus. */
    fun itemTitle(metaTitle: String?, fileName: String?, uri: String): String {
        metaTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        fileName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val fromUri = PlayerHomeLogic.titleFromUri(uri)
        return if (fromUri.all { it.isDigit() }) title(null) else title(fromUri)
    }

    /** true = Knopf zeigt „Pause“; auch während des Nachladens, damit sich die Wiedergabe dann anhalten lässt. */
    fun showsPause(isPlaying: Boolean, playerState: Int, playWhenReady: Boolean): Boolean =
        isPlaying || (playerState == Player.STATE_BUFFERING && playWhenReady)

    fun showsPause(p: Player): Boolean = showsPause(p.isPlaying, p.playbackState, p.playWhenReady)

    /** Startet die Wiedergabe auch nach dem Ende (von vorn) und nach einem Fehler (neuer Versuch). */
    fun play(p: Player) {
        when (p.playbackState) {
            Player.STATE_ENDED -> p.seekToDefaultPosition()
            Player.STATE_IDLE -> p.prepare()
            else -> Unit
        }
        p.play()
    }

    fun toggle(p: Player) { if (showsPause(p)) p.pause() else play(p) }

    /** Tasten der Sitzung; „Vorheriger/Nächster Titel“ nur, wenn es einen gibt. */
    fun sessionActions(hasPrevious: Boolean, hasNext: Boolean): Long {
        var a = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO
        if (hasPrevious) a = a or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (hasNext) a = a or PlaybackState.ACTION_SKIP_TO_NEXT
        return a
    }
}

/** Anzeigename des laufenden Eintrags; der Dateiname wird je Eintrag nur einmal nachgeschlagen. Nur im Hauptthread nutzen. */
internal object PlaybackTitles {
    private var uri: String? = null
    private var fileName: String? = null
    private var hidden = false

    /** [outsideApp] = Text ist außerhalb der App sichtbar (Benachrichtigung, Sperrbildschirm): dort im Privat-Modus nur neutral. */
    fun of(context: Context, p: Player, outsideApp: Boolean): String {
        val u = p.currentMediaItem?.localConfiguration?.uri ?: return PlaybackLogic.title(null)
        val key = u.toString()
        if (key != uri) {
            fileName = if (u.scheme != "content") null else runCatching {
                context.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
            HideRules.init(context)
            hidden = HideRules.matchesUriResolvedRaw(context, key, fileName)
            uri = key
        }
        val neutral = if (PrivateMode.active) outsideApp else hidden
        return if (neutral) PlaybackLogic.title(null) else PlaybackLogic.itemTitle(p.mediaMetadata.title?.toString(), fileName, key)
    }
}

/** Vordergrunddienst für Hintergrund-Wiedergabe (Framework-MediaSession, Notification.MediaStyle). */
class PlaybackService : Service() {
    private var session: MediaSession? = null
    private var attached: Player? = null
    private var title: String = "Wiedergabe"

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { refresh() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Wiedergabe", NotificationManager.IMPORTANCE_LOW)
        )
        session = MediaSession(this, "OrbitlyPlayback").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { player()?.let { PlaybackLogic.play(it) }; refresh() }
                override fun onPause() { player()?.pause(); refresh() }
                override fun onSkipToNext() { player()?.seekToNextMediaItem() }
                override fun onSkipToPrevious() { player()?.seekToPreviousMediaItem() }
                override fun onSeekTo(pos: Long) {
                    player()?.let { it.seekTo(PlaybackLogic.clampSeek(pos, it.duration)); refresh() }
                }
                // Ohne Pause liefe der Ton weiter, während die Steuerung verschwindet.
                override fun onStop() { player()?.pause(); stopSelf() }
            })
            isActive = true
        }
    }

    private fun player(): Player? = VideoPlayerActivity.current?.player

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            PlaybackLogic.ACTION_PLAY_PAUSE -> player()?.let { PlaybackLogic.toggle(it) }
            PlaybackLogic.ACTION_NEXT -> player()?.seekToNextMediaItem()
            PlaybackLogic.ACTION_PREV -> player()?.seekToPreviousMediaItem()
            PlaybackLogic.ACTION_STOP -> { player()?.pause(); stopSelf(); return START_NOT_STICKY }
            else -> intent?.getStringExtra(EXTRA_TITLE)?.let { title = PlaybackLogic.title(it) }
        }
        val p = player()
        if (p == null) {
            // Ohne Player gibt es nichts zu steuern; Pflicht-Benachrichtigung zeigen, dann beenden.
            startForegroundCompat(build(null))
            stopSelf()
            return START_NOT_STICKY
        }
        if (attached !== p) {
            attached?.removeListener(listener)
            p.addListener(listener)
            attached = p
        }
        title = PlaybackTitles.of(this, p, outsideApp = true)
        if (!startForegroundCompat(build(p))) return START_NOT_STICKY
        refresh()
        return START_NOT_STICKY
    }

    /** false = Vordergrundstart verweigert (dann beendet sich der Dienst; der Player läuft weiter). */
    private fun startForegroundCompat(n: Notification): Boolean = try {
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        true
    } catch (e: Exception) {
        stopSelf()
        false
    }

    /** Aktualisiert Sitzung und Benachrichtigung; beendet den Dienst, wenn der Player weg ist. */
    private fun refresh() {
        val p = player()
        if (p == null) { stopSelf(); return }
        title = PlaybackTitles.of(this, p, outsideApp = true)
        session?.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, PlaybackLogic.metaDuration(p.duration))
                .build()
        )
        session?.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackLogic.sessionActions(p.hasPreviousMediaItem(), p.hasNextMediaItem()))
                .setState(
                    PlaybackLogic.sessionState(p.playbackState, p.playWhenReady),
                    p.currentPosition.coerceAtLeast(0L),
                    p.playbackParameters.speed
                )
                .build()
        )
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, build(p))
    }

    private fun pending(action: String, code: Int): PendingIntent =
        PendingIntent.getService(
            this, code, Intent(this, PlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun action(icon: Int, label: String, act: String, code: Int): Notification.Action =
        Notification.Action.Builder(Icon.createWithResource(this, icon), label, pending(act, code)).build()

    private fun build(p: Player?): Notification {
        val playing = p != null && PlaybackLogic.showsPause(p)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, VideoPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(playing)
            .addAction(action(android.R.drawable.ic_media_previous, "Vorheriger Titel", PlaybackLogic.ACTION_PREV, 1))
            .addAction(
                if (playing) action(android.R.drawable.ic_media_pause, "Pause", PlaybackLogic.ACTION_PLAY_PAUSE, 2)
                else action(android.R.drawable.ic_media_play, "Wiedergabe", PlaybackLogic.ACTION_PLAY_PAUSE, 2)
            )
            .addAction(action(android.R.drawable.ic_media_next, "Nächster Titel", PlaybackLogic.ACTION_NEXT, 3))
        val style = Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2)
        session?.let { style.setMediaSession(it.sessionToken) }
        b.setStyle(style)
        return b.build()
    }

    override fun onDestroy() {
        attached?.removeListener(listener)
        attached = null
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "playback"
        private const val NOTIF_ID = 4711
        private const val EXTRA_TITLE = "app.orbitly.playback.TITLE"

        fun start(context: Context, title: String?) {
            val i = Intent(context, PlaybackService::class.java).putExtra(EXTRA_TITLE, PlaybackLogic.title(title))
            // Der Dienst ist nur Beigabe (Benachrichtigung, Medientasten): ein verweigerter Start darf den Player nicht beenden.
            runCatching { context.applicationContext.startForegroundService(i) }
        }

        fun stop(context: Context) {
            runCatching { context.applicationContext.stopService(Intent(context, PlaybackService::class.java)) }
        }
    }
}
