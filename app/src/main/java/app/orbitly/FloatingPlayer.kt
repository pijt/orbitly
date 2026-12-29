@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.orbitly

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Reine Logik des schwebenden Players (ohne Android-Abhängigkeit, testbar). */
object FloatingPlayerLogic {
    data class Size(val width: Int, val height: Int)
    data class Pos(val x: Int, val y: Int)

    /**
     * Startgröße: Breite = [widthFraction] der Bildschirmbreite (mind. [minWidth]),
     * Höhe nach Seitenverhältnis des Videos plus Kopfzeile. Ohne Videogröße 16:9.
     */
    fun initialSize(
        screenW: Int, screenH: Int, videoW: Int, videoH: Int, headerPx: Int,
        minWidth: Int, widthFraction: Float = 0.6f,
    ): Size {
        val ratio = if (videoW > 0 && videoH > 0) videoW.toFloat() / videoH else 16f / 9f
        var w = max(minWidth, (screenW * widthFraction).roundToInt()).coerceAtMost(screenW)
        var h = (w / ratio).roundToInt() + headerPx
        if (h > screenH) {
            h = screenH
            w = max(minWidth, ((h - headerPx) * ratio).roundToInt()).coerceAtMost(screenW)
        }
        return Size(w, h)
    }

    /** Hält das Fenster vollständig im Bildschirm. */
    fun clampPosition(x: Int, y: Int, w: Int, h: Int, screenW: Int, screenH: Int): Pos =
        Pos(
            x.coerceIn(0, max(0, screenW - w)),
            y.coerceIn(0, max(0, screenH - h)),
        )

    /** Höhe jeder Bedienzeile (Kopfzeile, Suchleiste, Knöpfe) in dp: sicher zu treffen. */
    const val ROW_DP = 48

    /** Höhe aller Bedienzeilen zusammen in dp. */
    const val CHROME_DP = 3 * ROW_DP

    /** Mindestgröße (Breite, Höhe): Kopfzeile bleibt lesbar, und über den Bedienzeilen bleibt Platz fürs Bild. */
    fun minSize(density: Float): Size =
        Size((240 * density).roundToInt(), ((CHROME_DP + 96) * density).roundToInt())

    /** Beschriftung der Wiedergabe-Schaltfläche. */
    fun playLabel(isPlaying: Boolean): String = if (isPlaying) "Pause" else "Abspielen"

    /** Tempostufen (wie MX Player). */
    val speeds: List<Float> = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f, 6f, 8f)

    /** Nächste Tempostufe nach [current]; nach der letzten wieder die erste. */
    fun nextSpeed(current: Float): Float {
        val i = speeds.indexOfFirst { kotlin.math.abs(it - current) < 0.01f }
        return if (i < 0) 1f else speeds[(i + 1) % speeds.size]
    }

    fun speedLabel(speed: Float): String {
        val t = if (speed == speed.roundToInt().toFloat()) speed.roundToInt().toString()
        else speed.toString().trimEnd('0')
        return "${t.replace('.', ',')}x"
    }

    /** Stumm-Beschriftung. */
    fun muteLabel(muted: Boolean): String = if (muted) "Ton an" else "Stumm"

    /** Nächster Index in einer Spurliste (zyklisch); -1 bei leerer Liste. */
    fun nextIndex(current: Int, count: Int): Int = if (count <= 0) -1 else (current + 1).mod(count)

    /** Seitenverhältnis-Modi des Videobilds. */
    enum class Aspect(val label: String) { FIT("Einpassen"), FILL("Strecken"), ZOOM("Zoom") }

    fun nextAspect(a: Aspect): Aspect = Aspect.values()[(a.ordinal + 1) % Aspect.values().size]

    fun aspectFromName(name: String?): Aspect = Aspect.values().firstOrNull { it.name == name } ?: Aspect.FIT

    /** Fensterhöhe zur Breite [w] bei Videoseitenverhältnis plus Rahmen ([chromePx]). */
    fun heightForWidth(w: Int, videoW: Int, videoH: Int, chromePx: Int): Int {
        if (videoW <= 0 || videoH <= 0) return (w * 9f / 16f).roundToInt() + chromePx
        return (w.toFloat() * videoH / videoW).roundToInt() + chromePx
    }

    /**
     * Gemerkte Größe/Position anwenden: Größe auf Mindest- und Bildschirmgröße begrenzen,
     * Position im Bildschirm halten. Ohne gültige Werte (null oder <= 0) null.
     */
    fun restoreBounds(
        w: Int, h: Int, x: Int, y: Int, minW: Int, minH: Int, screenW: Int, screenH: Int,
    ): Pair<Size, Pos>? {
        if (w <= 0 || h <= 0) return null
        val sw = max(minW, min(w, screenW))
        val sh = max(minH, min(h, screenH))
        return Size(sw, sh) to clampPosition(x, y, sw, sh, screenW, screenH)
    }

    /** Springt um [deltaMs] und bleibt in [0, duration]; unbekannte Dauer (<= 0) nur nach unten begrenzt. */
    fun seekTarget(positionMs: Long, deltaMs: Long, durationMs: Long): Long {
        val t = max(0L, positionMs + deltaMs)
        return if (durationMs > 0) min(t, durationMs) else t
    }

    /** Sprungweite der Tasten −10 s / +10 s. */
    const val SKIP_MS = 10_000L

    /** Ziel in der Wiedergabeliste: [current] + [delta]; null, wenn es dort keinen Eintrag gibt (kein Umlauf). */
    fun playlistTarget(current: Int, count: Int, delta: Int): Int? {
        if (count <= 0) return null
        val t = current + delta
        return if (t in 0 until count) t else null
    }

    /** Verständliche Fehlermeldung zu einem Media3-Fehlercode. */
    fun errorText(code: Int): String = when (code) {
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "Datei nicht gefunden"
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "Kein Zugriff auf die Datei"
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Netzwerkfehler"
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "Format wird nicht unterstützt"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "Datei ist beschädigt oder wird nicht unterstützt"
        else -> "Wiedergabefehler"
    }

    /** Beschriftung des Untertitel-Schalters. */
    fun subtitleLabel(on: Boolean): String = if (on) "Untertitel an" else "Untertitel aus"

    /** Fenster-Transparenz (Deckkraft) auf den erlaubten Bereich begrenzen; Standard 1. */
    fun windowAlpha(stored: Float): Float = if (stored.isNaN()) 1f else stored.coerceIn(0.2f, 1f)

    /** Intervall, in dem die Position beim Abspielen gemerkt wird. */
    const val SAVE_INTERVAL_MS = 10_000L

    /** true, wenn seit dem letzten Speichern mindestens [SAVE_INTERVAL_MS] vergangen sind. */
    fun shouldSave(lastSavedAtMs: Long, nowMs: Long): Boolean = nowMs - lastSavedAtMs >= SAVE_INTERVAL_MS

    /**
     * Startposition: eine ausdrücklich übergebene [startMs] > 0 gewinnt (z. B. Wechsel vom Vollbild),
     * sonst die gemerkte Position (nur wenn [resumeEnabled]); Regel wie im Vollbild-Player ([ResumeRule]).
     */
    fun resumeStart(startMs: Long, savedMs: Long, durationMs: Long, resumeEnabled: Boolean): Long = when {
        startMs > 0 -> startMs
        resumeEnabled -> ResumeRule.resumeAt(savedMs, durationMs)
        else -> 0L
    }

    /** Fortschritt 0..1000 für die Suchleiste. */
    fun progress(positionMs: Long, durationMs: Long): Int =
        if (durationMs <= 0) 0 else (positionMs.coerceIn(0, durationMs) * 1000 / durationMs).toInt()

    /** Position in ms aus Suchleisten-Wert 0..1000. */
    fun positionFromProgress(progress: Int, durationMs: Long): Long =
        if (durationMs <= 0) 0L else durationMs * progress.coerceIn(0, 1000) / 1000

    /** Trennzeichen der gemerkten Wiedergabeliste (Zeilenumbruch kommt in Uri-Strings nicht vor). */
    private const val LIST_SEP = "\n"

    /** Wiedergabeliste als Text für das Merken; leere Einträge entfallen. */
    fun encodeList(items: List<String>): String = items.filter { item -> item.isNotBlank() }.joinToString(LIST_SEP)

    /** Gemerkte Wiedergabeliste zurücklesen; null/leer ergibt eine leere Liste. */
    fun decodeList(text: String?): List<String> =
        text?.split(LIST_SEP)?.filter { part -> part.isNotBlank() }.orEmpty()

    /** Gemerkten Index auf die Liste begrenzen (0 bei leerer Liste). */
    fun clampIndex(index: Int, count: Int): Int = if (count <= 0) 0 else index.coerceIn(0, count - 1)

    /**
     * Gemerkte Liste ohne die Einträge, für die [hidden] gilt, samt passendem Index.
     * Fällt der gemerkte Eintrag selbst weg, gilt der nächste sichtbare.
     */
    fun visibleList(items: List<String>, index: Int, hidden: (String) -> Boolean): Pair<List<String>, Int> {
        val flags = items.map { item -> hidden(item) }
        val list = items.filterIndexed { i, _ -> !flags[i] }
        val before = flags.take(clampIndex(index, items.size)).count { !it }
        return list to clampIndex(before, list.size)
    }

    /** Zeit als m:ss bzw. h:mm:ss. */
    fun formatTime(ms: Long): String {
        val total = max(0L, ms) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}

/** Gemerkte Einstellungen des schwebenden Players (eigene Datei, Präfix fp_). */
internal object FloatingPlayerPrefs {
    private fun p(c: Context) = c.getSharedPreferences("floating_player", Context.MODE_PRIVATE)

    fun speed(c: Context): Float = p(c).getFloat("fp_speed", 1f)
    fun saveSpeed(c: Context, v: Float) { p(c).edit().putFloat("fp_speed", v).apply() }
    fun muted(c: Context): Boolean = p(c).getBoolean("fp_muted", false)
    fun saveMuted(c: Context, v: Boolean) { p(c).edit().putBoolean("fp_muted", v).apply() }
    fun aspect(c: Context): String? = p(c).getString("fp_aspect", null)
    fun saveAspect(c: Context, v: String) { p(c).edit().putString("fp_aspect", v).apply() }
    fun subtitles(c: Context): Boolean = p(c).getBoolean("fp_subtitles", true)
    fun saveSubtitles(c: Context, v: Boolean) { p(c).edit().putBoolean("fp_subtitles", v).apply() }

    /**
     * Liste und Index des Privat-Modus: nur im Arbeitsspeicher, nie auf dem Gerät. Beim ersten Zugriff
     * im Normalbetrieb werden sie verworfen.
     */
    @Volatile private var privateLast: Pair<List<String>, Int>? = null

    /** Vergisst die im Privat-Modus gespielte Liste. */
    fun clearPrivate() { privateLast = null }

    /** Zuletzt im schwebenden Player gespielte Liste (Uri-Strings) und Index; Privat-Modus und Normalbetrieb getrennt. */
    fun lastList(c: Context): List<String> {
        if (PrivateMode.active) return privateLast?.first.orEmpty()
        clearPrivate()
        return FloatingPlayerLogic.decodeList(p(c).getString("fp_last_list", null))
    }

    fun lastIndex(c: Context): Int =
        if (PrivateMode.active) privateLast?.second ?: 0 else p(c).getInt("fp_last_index", 0)

    fun saveLast(c: Context, list: List<String>, index: Int) {
        val at = FloatingPlayerLogic.clampIndex(index, list.size)
        if (PrivateMode.active) {
            privateLast = list.toList() to at
            return
        }
        clearPrivate()
        p(c).edit().putString("fp_last_list", FloatingPlayerLogic.encodeList(list)).putInt("fp_last_index", at).apply()
    }

    /**
     * Merkt den Index zur laufenden Liste. [startedPrivate] sagt, in welchem Modus die Liste gestartet wurde:
     * Hat der Modus seitdem gewechselt, gehört der Index nicht zur gemerkten Liste und wird nicht gespeichert.
     */
    fun saveLastIndex(c: Context, index: Int, startedPrivate: Boolean = PrivateMode.active) {
        if (startedPrivate != PrivateMode.active) return
        val at = index.coerceAtLeast(0)
        if (startedPrivate) privateLast = privateLast?.copy(second = at)
        else p(c).edit().putInt("fp_last_index", at).apply()
    }
}

/**
 * Schwebender Videoplayer (wie MX Pop-up-Player): Video in einem verschieb- und
 * größenveränderlichen Overlay-Fenster mit Wiedergabe/Pause, Schließen und
 * Rückkehr zum Vollbild-Player. Verschieben/Größe: [WindowFrame].
 * Benötigt die Overlay-Berechtigung (wie der Flow-Button).
 */
object FloatingPlayer {
    private var frame: WindowFrame? = null
    private var player: ExoPlayer? = null
    private var engine: PlayerEngine? = null
    private var store: PlayerStore? = null
    private var resumeOn = true
    private var wm: WindowManager? = null
    private var uris: List<Uri> = emptyList()
    private var ticker: Runnable? = null
    /** Im Privat-Modus gestartet: dann endet das Fenster mit dem Privat-Modus. */
    private var startedPrivate = false
    private val handler = Handler(Looper.getMainLooper())

    val isShowing: Boolean get() = frame != null

    /** Zeigt den Player. Gibt false zurück, wenn die Overlay-Berechtigung fehlt. */
    fun show(context: Context, uris: List<Uri>, index: Int = 0, startMs: Long = 0L): Boolean {
        val app = context.applicationContext
        if (uris.isEmpty() || !Settings.canDrawOverlays(app)) return false
        close()
        this.uris = uris
        startedPrivate = PrivateMode.active
        FloatingPlayerPrefs.saveLast(app, uris.map { uri -> uri.toString() }, index)
        val manager = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm = manager
        val dm = app.resources.displayMetrics
        val d = dm.density
        val headerPx = (FloatingPlayerLogic.ROW_DP * d).roundToInt()
        val seekPx = headerPx
        val btnRowPx = headerPx
        val bottomPx = seekPx + btnRowPx
        val chromePx = headerPx + bottomPx
        val min = FloatingPlayerLogic.minSize(d)
        val size = FloatingPlayerLogic.initialSize(
            dm.widthPixels, dm.heightPixels, 0, 0, chromePx, min.width,
        )
        // Gemerkte Lage kommt aus den Fenster-Einstellungen (WindowPrefs, Typ "player"): [x, y, w, h]
        val saved = WindowPrefs.bounds(app, WindowPrefs.TYPE_PLAYER)?.let {
            FloatingPlayerLogic.restoreBounds(
                it[2], it[3], it[0], it[1], min.width, min.height, dm.widthPixels, dm.heightPixels,
            )
        }
        val restored = saved != null
        val startSize = saved?.first ?: size
        val lp = WindowManager.LayoutParams(
            startSize.width, startSize.height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = saved?.second?.x ?: ((dm.widthPixels - size.width) / 2)
            y = saved?.second?.y ?: ((dm.heightPixels - size.height) / 4)
        }

        // Gleiche Grundlage wie der Vollbild-Player: Audiofokus, „Becoming noisy“, Dekoder-Modus.
        val cfg = PlayerCoreConfig.load(app)
        val eng = PlayerEngine(app, cfg.decoder, cfg.seekExact)
        engine = eng
        val exo = eng.player
        player = exo
        val st = PlayerStore(app)
        store = st
        resumeOn = cfg.resume
        exo.repeatMode = cfg.endBehavior.repeatMode
        exo.pauseAtEndOfMediaItems = cfg.endBehavior.pauseAtEnd
        exo.setMediaItems(uris.map { StreamUri.mediaItem(it) }, index.coerceIn(0, uris.size - 1), 0L)
        // Fortsetzen: erst bei STATE_READY (Dauer bekannt); ausdrückliche startMs gilt nur für den ersten Eintrag.
        var pendingResume = true
        var explicitStart = startMs
        var speed = FloatingPlayerLogic.speeds.firstOrNull { kotlin.math.abs(it - FloatingPlayerPrefs.speed(app)) < 0.01f } ?: 1f
        exo.playbackParameters = PlaybackParameters(speed)
        var muted = FloatingPlayerPrefs.muted(app)
        exo.volume = if (muted) 0f else 1f
        var aspect = FloatingPlayerLogic.aspectFromName(FloatingPlayerPrefs.aspect(app))
        exo.prepare()

        val root = WindowFrame(
            app, lp, manager, headerPx, (32 * d).roundToInt(), min.width, min.height,
            dockThresholdPx = WindowPrefs.dockThresholdPx(app),
            windowType = WindowPrefs.TYPE_PLAYER,
        )
        root.titleBarVisible = WindowPrefs.titleBar(app)
        root.dockingEnabled = WindowPrefs.dock(app)
        root.setBackgroundColor(Color.BLACK)
        root.windowAlpha = FloatingPlayerLogic.windowAlpha(WindowPrefs.alpha(app))

        fun modeFor(a: FloatingPlayerLogic.Aspect) = when (a) {
            FloatingPlayerLogic.Aspect.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            FloatingPlayerLogic.Aspect.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            FloatingPlayerLogic.Aspect.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        }

        val view = PlayerView(app).apply {
            useController = false
            player = exo
            resizeMode = modeFor(aspect)
            layoutParams = FrameLayout.LayoutParams(-1, -1).apply {
                topMargin = headerPx
                bottomMargin = bottomPx
            }
        }
        root.addView(view)

        val errorText = TextView(app).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            setBackgroundColor(0xCC000000.toInt())
            setPadding((12 * d).roundToInt(), (8 * d).roundToInt(), (12 * d).roundToInt(), (8 * d).roundToInt())
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        root.addView(
            errorText,
            FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
                topMargin = headerPx
                bottomMargin = bottomPx
            },
        )

        fun button(text: String, desc: String? = null, onClick: (TextView) -> Unit) = TextView(app).apply {
            this.text = text
            contentDescription = desc
            minWidth = (FloatingPlayerLogic.ROW_DP * d).roundToInt()
            maxLines = 1
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.Button"
                }
            }
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding((10 * d).roundToInt(), 0, (10 * d).roundToInt(), 0)
            setOnClickListener { onClick(this) }
        }

        val playBtn = button(FloatingPlayerLogic.playLabel(true)) {
            PlayerPlayPause.toggle(exo)
        }
        val header = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xCC202020.toInt())
            // Gleich breite Knöpfe, Schrift passt sich an: „Schließen“ bleibt auch im kleinsten Fenster sichtbar.
            val maxText = (13 * app.resources.configuration.fontScale).roundToInt().coerceIn(13, 26)
            for (b in listOf(playBtn, button("Vollbild") { toFullscreen(app) }, button("Schließen") { close() })) {
                b.setPadding((4 * d).roundToInt(), 0, (4 * d).roundToInt(), 0)
                b.setAutoSizeTextTypeUniformWithConfiguration(9, maxText, 1, TypedValue.COMPLEX_UNIT_DIP)
                addView(b, LinearLayout.LayoutParams(0, -1, 1f))
            }
        }
        root.addView(header, FrameLayout.LayoutParams(-1, headerPx, Gravity.TOP))

        // Suchleiste mit Zeitanzeige
        val posText = TextView(app).apply {
            setTextColor(Color.WHITE); textSize = 11f; text = "0:00"
            setPadding((6 * d).roundToInt(), 0, (4 * d).roundToInt(), 0)
        }
        val durText = TextView(app).apply {
            setTextColor(Color.WHITE); textSize = 11f; text = "0:00"
            setPadding((4 * d).roundToInt(), 0, (6 * d).roundToInt(), 0)
        }
        var dragging = false
        val seek = SeekBar(app).apply {
            max = 1000
            contentDescription = "Zeitleiste"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val dur = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0L
                    posText.text = FloatingPlayerLogic.formatTime(FloatingPlayerLogic.positionFromProgress(progress, dur))
                    // TalkBack und Tastatur ändern den Wert, ohne zu ziehen: dann gleich springen.
                    if (!dragging && dur > 0) {
                        exo.seekTo(FloatingPlayerLogic.positionFromProgress(progress, dur))
                        PlayerPlayPause.wake(exo)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar) { dragging = true }
                override fun onStopTrackingTouch(sb: SeekBar) {
                    dragging = false
                    val dur = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0L
                    if (dur > 0) {
                        exo.seekTo(FloatingPlayerLogic.positionFromProgress(sb.progress, dur))
                        PlayerPlayPause.wake(exo)
                    }
                }
            })
        }
        val seekRow = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(posText)
            addView(seek, LinearLayout.LayoutParams(0, -1, 1f))
            addView(durText)
        }

        // Tempo, Ton, Tonspur, Seitenverhältnis
        val speedBtn = button(FloatingPlayerLogic.speedLabel(speed), "Tempo " + FloatingPlayerLogic.speedLabel(speed)) {
            speed = FloatingPlayerLogic.nextSpeed(speed)
            exo.playbackParameters = PlaybackParameters(speed)
            FloatingPlayerPrefs.saveSpeed(app, speed)
            it.text = FloatingPlayerLogic.speedLabel(speed)
            it.contentDescription = "Tempo " + FloatingPlayerLogic.speedLabel(speed)
        }
        val muteBtn = button(FloatingPlayerLogic.muteLabel(muted)) {
            muted = !muted
            exo.volume = if (muted) 0f else 1f
            FloatingPlayerPrefs.saveMuted(app, muted)
            it.text = FloatingPlayerLogic.muteLabel(muted)
        }
        val trackBtn = button("Tonspur", "Tonspur wechseln") { cycleAudioTrack(app, exo) }
        val aspectBtn = button(aspect.label, "Bildgröße: " + aspect.label) {
            aspect = FloatingPlayerLogic.nextAspect(aspect)
            view.resizeMode = modeFor(aspect)
            FloatingPlayerPrefs.saveAspect(app, aspect.name)
            it.text = aspect.label
            it.contentDescription = "Bildgröße: " + aspect.label
        }

        // Sprung ±10 s, Playlist vor/zurück, Untertitel an/aus
        var subsOn = FloatingPlayerPrefs.subtitles(app)
        fun applySubs() {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subsOn)
                .build()
            view.subtitleView?.visibility = if (subsOn) View.VISIBLE else View.GONE
        }
        applySubs()
        val prevBtn = button("⏮", "Vorheriger Titel") {
            FloatingPlayerLogic.playlistTarget(exo.currentMediaItemIndex, exo.mediaItemCount, -1)
                ?.let {
                    exo.seekTo(it, 0L)
                    PlayerPlayPause.wake(exo)
                }
        }
        val backBtn = button("−10 s", PlayerHudLogic.jumpDescription(seconds = 10, forward = false)) {
            exo.seekTo(FloatingPlayerLogic.seekTarget(exo.currentPosition, -FloatingPlayerLogic.SKIP_MS, exo.duration.takeIf { d -> d != C.TIME_UNSET } ?: 0L))
            PlayerPlayPause.wake(exo)
        }
        val fwdBtn = button("+10 s", PlayerHudLogic.jumpDescription(seconds = 10, forward = true)) {
            exo.seekTo(FloatingPlayerLogic.seekTarget(exo.currentPosition, FloatingPlayerLogic.SKIP_MS, exo.duration.takeIf { d -> d != C.TIME_UNSET } ?: 0L))
            PlayerPlayPause.wake(exo)
        }
        val nextBtn = button("⏭", "Nächster Titel") {
            FloatingPlayerLogic.playlistTarget(exo.currentMediaItemIndex, exo.mediaItemCount, 1)
                ?.let {
                    exo.seekTo(it, 0L)
                    PlayerPlayPause.wake(exo)
                }
        }
        val subBtn = button(FloatingPlayerLogic.subtitleLabel(subsOn)) {
            subsOn = !subsOn
            FloatingPlayerPrefs.saveSubtitles(app, subsOn)
            applySubs()
            it.text = FloatingPlayerLogic.subtitleLabel(subsOn)
        }
        // Eine seitlich verschiebbare Zeile: jeder Knopf bleibt groß genug und seine Beschriftung vollständig.
        val btnRow = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            for (b in listOf(backBtn, fwdBtn, prevBtn, nextBtn, subBtn, muteBtn, speedBtn, trackBtn, aspectBtn)) {
                addView(b, LinearLayout.LayoutParams(-2, -1))
            }
        }
        val btnScroll = HorizontalScrollView(app).apply {
            isFillViewport = true
            isScrollbarFadingEnabled = false
            addView(btnRow, FrameLayout.LayoutParams(-2, -1))
        }
        val bottom = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC202020.toInt())
            addView(seekRow, LinearLayout.LayoutParams(-1, seekPx))
            addView(btnScroll, LinearLayout.LayoutParams(-1, btnRowPx))
        }
        root.addView(bottom, FrameLayout.LayoutParams(-1, bottomPx, Gravity.BOTTOM))

        fun showPlayState() {
            val label = FloatingPlayerLogic.playLabel(PlayerPlayPause.showsPause(exo))
            if (playBtn.text.toString() != label) playBtn.text = label
        }
        /** Vor/Zurück ausgrauen, wenn es in der Liste dort nichts gibt. */
        fun showListState() {
            for ((b, delta) in listOf(prevBtn to -1, nextBtn to 1)) {
                val on = FloatingPlayerLogic.playlistTarget(exo.currentMediaItemIndex, exo.mediaItemCount, delta) != null
                b.isEnabled = on
                b.alpha = if (on) 1f else 0.4f
            }
        }
        showListState()

        exo.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { showPlayState() }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { showPlayState() }
            override fun onPlayerError(error: PlaybackException) {
                errorText.text = FloatingPlayerLogic.errorText(error.errorCode) + ".\n" + PlayerErrorAdvice.advice(error.errorCode)
                errorText.visibility = View.VISIBLE
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                errorText.visibility = View.GONE
                showListState()
                FloatingPlayerPrefs.saveLastIndex(app, exo.currentMediaItemIndex, startedPrivate)
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) pendingResume = true
            }
            override fun onPlaybackStateChanged(state: Int) {
                showPlayState()
                // Neuer Versuch (Laden) oder es läuft wieder: die alte Meldung stimmt dann nicht mehr.
                if (state == Player.STATE_READY || state == Player.STATE_BUFFERING) errorText.visibility = View.GONE
                if (state == Player.STATE_READY && pendingResume) {
                    pendingResume = false
                    val dur = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0L
                    val saved = keyOf(exo.currentMediaItem)?.let { st.resumePosition(it, dur) } ?: 0L
                    val at = FloatingPlayerLogic.resumeStart(explicitStart, saved, dur, resumeOn)
                    explicitStart = 0L
                    if (at > 0) exo.seekTo(at)
                }
                if (state == Player.STATE_ENDED) keyOf(exo.currentMediaItem)?.let { st.clearPosition(it) }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width <= 0 || videoSize.height <= 0) return
                val s = if (restored) {
                    // gemerkte Breite behalten, Höhe ans Seitenverhältnis anpassen
                    FloatingPlayerLogic.Size(
                        lp.width,
                        FloatingPlayerLogic.heightForWidth(lp.width, videoSize.width, videoSize.height, chromePx)
                            .coerceAtMost(dm.heightPixels),
                    )
                } else {
                    FloatingPlayerLogic.initialSize(
                        dm.widthPixels, dm.heightPixels, videoSize.width, videoSize.height,
                        chromePx, min.width,
                    )
                }
                val p = FloatingPlayerLogic.clampPosition(
                    lp.x, lp.y, s.width, s.height, dm.widthPixels, dm.heightPixels,
                )
                lp.width = s.width
                lp.height = s.height
                lp.x = p.x
                lp.y = p.y
                if (frame === root) manager.updateViewLayout(root, lp)
            }
        })

        var lastSaved = android.os.SystemClock.elapsedRealtime()
        val tick = object : Runnable {
            override fun run() {
                if (frame !== root) return
                if (privateModeLeft()) { close(); return }
                val dur = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0L
                if (!dragging) {
                    seek.progress = FloatingPlayerLogic.progress(exo.currentPosition, dur)
                    posText.text = FloatingPlayerLogic.formatTime(exo.currentPosition)
                }
                durText.text = FloatingPlayerLogic.formatTime(dur)
                val now = android.os.SystemClock.elapsedRealtime()
                if (exo.isPlaying && FloatingPlayerLogic.shouldSave(lastSaved, now)) {
                    lastSaved = now
                    savePosition()
                }
                handler.postDelayed(this, 500)
            }
        }
        ticker = tick

        manager.addView(root, lp)
        frame = root
        exo.playWhenReady = true
        handler.post(tick)
        return true
    }

    /**
     * Startet den schwebenden Player mit der zuletzt dort gespielten Liste (Einstieg für das Flow-Menü).
     * Läuft er schon, wird er geschlossen (Umschalten). Gibt false zurück, wenn nichts gemerkt ist
     * oder die Overlay-Berechtigung fehlt.
     */
    fun toggleLast(context: Context): Boolean {
        if (isShowing) { close(); return true }
        val app = context.applicationContext
        // Im Normalbetrieb erscheint nichts, was ausgeblendet ist (auch keine Reste aus älteren Versionen).
        val rules = !HideRules.current().isEmpty || PrivateAreas.all().isNotEmpty()
        val (list, index) = FloatingPlayerLogic.visibleList(
            items = FloatingPlayerPrefs.lastList(app),
            index = FloatingPlayerPrefs.lastIndex(app),
            hidden = { uri -> rules && HideRules.isHiddenUri(app, uri) },
        )
        if (list.isEmpty()) return false
        return show(app, list.map { text -> Uri.parse(text) }, index)
    }

    /** true = im Privat-Modus gestartet, der inzwischen beendet ist. */
    private fun privateModeLeft(): Boolean = startedPrivate && !PrivateMode.active

    private fun keyOf(item: MediaItem?): String? = item?.localConfiguration?.uri?.toString()

    /** Merkt die aktuelle Position (nicht bei Live-Streams, nicht vor dem Fortsetzen). */
    private fun savePosition() {
        val exo = player ?: return
        val st = store ?: return
        if (!resumeOn || exo.isCurrentMediaItemLive || exo.playbackState != Player.STATE_READY) return
        val key = keyOf(exo.currentMediaItem) ?: return
        val dur = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        st.savePosition(key, exo.currentPosition, dur)
    }

    /** Schaltet auf die nächste Audiospur (zyklisch). */
    private fun cycleAudioTrack(context: Context, exo: ExoPlayer) {
        val groups = exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }
        if (groups.size < 2) {
            val text = if (groups.isEmpty()) "Keine abspielbare Tonspur vorhanden" else "Es gibt nur eine Tonspur"
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            return
        }
        val current = groups.indexOfFirst { it.isSelected }
        val next = FloatingPlayerLogic.nextIndex(current, groups.size)
        if (next < 0) return
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(groups[next].mediaTrackGroup, 0))
            .build()
        val f = groups[next].getTrackFormat(0)
        val name = SubtitleSupport.trackLabel(f.label, f.language, null, f.channelCount, next + 1)
        Toast.makeText(context, "Tonspur ${next + 1} von ${groups.size}: $name", Toast.LENGTH_SHORT).show()
    }

    /** Schließt das Overlay und gibt den Player frei. */
    fun close() {
        ticker?.let { handler.removeCallbacks(it) }
        ticker = null
        savePosition()
        // Größe und Position speichert der WindowFrame beim Entfernen selbst (WindowPrefs).
        frame?.let { runCatching { wm?.removeView(it) } }
        frame = null
        engine?.release()
        engine = null
        player = null
        store = null
        uris = emptyList()
        startedPrivate = false
    }

    /** Beendet das Overlay und öffnet den Vollbild-Player mit der aktuellen Wiedergabeliste. */
    private fun toFullscreen(context: Context) {
        // Der Vollbild-Player würde den Titel sonst in den normalen Verlauf schreiben.
        if (privateModeLeft()) { close(); return }
        val list = uris
        val index = player?.currentMediaItemIndex ?: 0
        val position = player?.currentPosition ?: 0L
        close()
        if (list.isNotEmpty()) VideoPlayerActivity.start(context, list, index, position)
    }
}
