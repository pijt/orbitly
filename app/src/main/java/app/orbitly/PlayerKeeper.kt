@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.orbitly

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks

/** Reine Logik: Wem gehört die Wiedergabe, wenn das Player-Fenster zugeht oder wieder aufgeht? */
object PlayerHandover {
    /** So lange darf eine angehaltene Wiedergabe ohne Player-Fenster warten, dann endet der Dienst. */
    const val IDLE_LIMIT_MS = 10 * 60_000L

    /** Spanne, in der eine ausdrückliche Startposition noch „dieselbe Stelle“ meint (die gemerkte ist bis zu 10 s alt). */
    const val SAME_SPOT_MS = 15_000L

    /** true = nach „Zurück“ spielt der Dienst weiter; nur mit eingeschalteter Option und laufender (oder ladender) Wiedergabe. */
    fun keepsPlaying(backgroundOn: Boolean, playWhenReady: Boolean, state: Int, privateEnded: Boolean): Boolean =
        backgroundOn && !privateEnded && playWhenReady && (state == Player.STATE_READY || state == Player.STATE_BUFFERING)

    /** true = im Privat-Modus begonnen, der inzwischen beendet ist: Die Wiedergabe muss aufhören. */
    fun privateEnded(startedPrivate: Boolean, privateNow: Boolean): Boolean = startedPrivate && !privateNow

    /** true = das neue Player-Fenster übernimmt die laufende Wiedergabe, statt neu zu laden. Leere Anfrage = „Player öffnen“. */
    fun adopts(
        asked: List<String>, askedIndex: Int, startMs: Long,
        loaded: List<String>, loadedIndex: Int, positionMs: Long,
    ): Boolean = asked.isEmpty() || (
        asked == loaded && askedIndex.coerceIn(0, asked.size - 1) == loadedIndex &&
            (startMs == 0L || Math.abs(startMs - positionMs) <= SAME_SPOT_MS)
        )

    /** true = der Dienst ohne Player-Fenster soll enden. [idleMs] = seit wann nichts mehr spielt (0 = spielt). */
    fun serviceEnds(backgroundOn: Boolean, idleMs: Long): Boolean = !backgroundOn || idleMs >= IDLE_LIMIT_MS
}

/** Reine Logik: Welcher Titel steht in „Zuletzt gespielt“? */
object PlayerRecentTitle {
    /**
     * Ein schon gemerkter Titel (z. B. aus der Musikbibliothek) bleibt. Der Dateiname gilt nur, wenn noch nichts
     * gemerkt ist oder das Gemerkte selbst ein Dateiname bzw. nur der letzte Teil der Adresse war.
     */
    fun choose(known: String?, fileName: String?, uri: String): String {
        val fallback = PlayerHomeLogic.displayTitle(fileName, uri)
        val k = known?.takeIf { it.isNotBlank() } ?: return fallback
        if (k == PlayerHomeLogic.titleFromUri(uri)) return fallback
        val ext = fileName?.substringAfterLast('.', "").orEmpty()
        return if (ext.isNotEmpty() && k.endsWith(".$ext", ignoreCase = true)) fallback else k
    }
}

/**
 * Buchführung zu einem Player, die auch ohne Player-Fenster weiterläuft: Fortsetz-Positionen, Dauer in „Zuletzt“,
 * gemerkte Spuren, Schlaf-Timer. Lebt so lange wie die geladene Liste. Nur im Hauptthread nutzen.
 */
class PlayerKeeper(context: Context, private val engine: PlayerEngine, var resume: Boolean) {
    private val app = context.applicationContext

    /** Im Privat-Modus begonnen; die Speicher unten gehören dann zum getrennten privaten Verlauf. */
    val startedPrivate: Boolean = PrivateMode.active
    private val store = PlayerStore(app)
    private val recents = PlayerRecents(app)

    /** Schlüssel des Eintrags, dessen Fortsetz-Position beim nächsten STATE_READY angewendet wird. */
    private var resumeKey: String? = null
    private var lastKey: String? = null
    private var durationNotedFor: String? = null
    private var tracksRestored = false
    private val nameSizeCache = HashMap<String, Pair<String, Long>>()
    private val handler = Handler(Looper.getMainLooper())

    val privateEnded: Boolean get() = PlayerHandover.privateEnded(startedPrivate, PrivateMode.active)

    private val periodicSave = object : Runnable {
        override fun run() {
            val p = engine.player
            if (PlayerKeyLogic.periodicSaveDue(p.isPlaying, resume, p.isCurrentMediaItemLive)) save()
            handler.postDelayed(this, PlayerKeyLogic.SAVE_INTERVAL_MS)
        }
    }

    /** Schlaf-Timer und A-B-Schleife ohne Player-Fenster; mit Fenster erledigt das die Oberfläche. */
    private val featureTick = object : Runnable {
        override fun run() {
            if (engine.owner != null) return
            engine.features.tick(engine.player)
            handler.postDelayed(this, 250)
        }
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val key = keyOf(mediaItem)
            if (key != lastKey) {
                lastKey = key
                resumeKey = if (resume && !engine.player.isCurrentMediaItemLive) key else null
            }
            tracksRestored = false
            if (engine.owner == null) engine.features.loop = AbLoop()
        }

        override fun onTracksChanged(tracks: Tracks) {
            // Gemerkte Ton-/Untertitelwahl genau einmal pro Datei anwenden (danach gilt die Wahl des Nutzers).
            if (tracksRestored || tracks.groups.isEmpty()) return
            val key = keyOf(engine.player.currentMediaItem) ?: return
            tracksRestored = true
            PlayerTracks.restoreChoice(app, engine.player, key)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            val oldKey = keyOf(oldPosition.mediaItem) ?: return
            if (oldKey == keyOf(newPosition.mediaItem)) return
            if (!resume || privateEnded) return
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                store.clearPosition(oldKey)
            } else {
                store.savePosition(oldKey, oldPosition.positionMs, 0L)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (PlayerErrorLogic.isBehindLiveWindow(error.errorCode)) {
                engine.player.seekToDefaultPosition()
                engine.player.prepare()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) { applyResume(); noteDuration() }
            if (playbackState == Player.STATE_ENDED) clearCurrentPosition()
        }
    }

    init {
        engine.player.addListener(listener)
        handler.postDelayed(periodicSave, PlayerKeyLogic.SAVE_INTERVAL_MS)
    }

    /** Nach dem Laden einer Liste aufrufen. [explicitStart] = feste Startposition, die gemerkte gilt dann nicht. */
    fun loaded(explicitStart: Boolean) {
        lastKey = keyOf(engine.player.currentMediaItem)
        resumeKey = if (!explicitStart && resume && !engine.player.isCurrentMediaItemLive) lastKey else null
    }

    fun handedOver() {
        handler.removeCallbacks(featureTick)
        handler.post(featureTick)
    }

    fun close() {
        handler.removeCallbacksAndMessages(null)
        engine.player.removeListener(listener)
    }

    fun save() {
        if (!resume || privateEnded) return
        val p = engine.player
        if (p.isCurrentMediaItemLive) return
        if (resumeKey != null) return // Fortsetz-Position noch nicht angewendet, nichts überschreiben
        val key = keyOf(p.currentMediaItem) ?: return
        if (p.playbackState == Player.STATE_ENDED) {
            clearCurrentPosition()
            return
        }
        val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        store.savePosition(key, p.currentPosition, dur, stableKeyOfCurrent())
    }

    private fun keyOf(item: MediaItem?): String? = item?.localConfiguration?.uri?.toString()

    /** Merkt die Dauer des laufenden Videos in „Zuletzt gespielt“ (für den Fortschrittsbalken der Startansicht). */
    private fun noteDuration() {
        val p = engine.player
        val key = keyOf(p.currentMediaItem) ?: return
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: return
        if (p.isCurrentMediaItemLive || durationNotedFor == key || privateEnded) return
        durationNotedFor = key
        recents.setDuration(key, dur)
    }

    private fun applyResume() {
        val key = resumeKey ?: return
        resumeKey = null
        val p = engine.player
        val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        val at = store.resumePosition(key, dur, stableKeyOfCurrent())
        if (at > 0) p.seekTo(at)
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
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getString(0) ?: return null
                n to c.getLong(1)
            } else null
        }
    }.getOrNull()
}
