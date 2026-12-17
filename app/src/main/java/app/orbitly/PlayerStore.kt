package app.orbitly

import android.content.Context

/** Fortsetzen-Regel (rein, testbar): wann eine Position gemerkt bzw. verworfen wird. */
object ResumeRule {
    const val MIN_MS = 5_000L
    const val END_MARGIN_MS = 10_000L

    /** Zu speichernde Position, oder null = Eintrag löschen (Anfang bzw. Ende erreicht). */
    fun positionToSave(positionMs: Long, durationMs: Long): Long? {
        if (positionMs < MIN_MS) return null
        if (durationMs > 0 && positionMs >= durationMs - END_MARGIN_MS) return null
        return positionMs
    }

    /** Position, ab der fortgesetzt wird; 0 = von vorn. */
    fun resumeAt(savedMs: Long, durationMs: Long): Long {
        if (savedMs < MIN_MS) return 0L
        if (durationMs > 0 && savedMs >= durationMs - END_MARGIN_MS) return 0L
        return savedMs
    }
}

/** Stabiler Positions-Schlüssel und Obergrenze (rein, testbar). */
object PositionKeys {
    const val MAX_ENTRIES = 500

    /** Schlüssel aus Name+Größe+Dauer (überlebt anderen Pfad/Uri); null, wenn Name leer oder Größe/Dauer unbekannt. */
    fun stable(name: String?, sizeBytes: Long, durationMs: Long): String? {
        val n = name?.trim().orEmpty()
        if (n.isEmpty() || sizeBytes <= 0 || durationMs <= 0) return null
        return "s:$n|$sizeBytes|$durationMs"
    }

    /** Schlüssel, die entfernt werden müssen, damit höchstens [max] bleiben; älteste Zeit zuerst. */
    fun evict(times: Map<String, Long>, max: Int = MAX_ENTRIES): List<String> {
        val over = times.size - max
        if (over <= 0) return emptyList()
        return times.entries.sortedBy { it.value }.take(over).map { it.key }
    }
}

/** A-B-Wiederholung (rein, testbar). */
data class AbLoop(val startMs: Long? = null, val endMs: Long? = null) {
    val active: Boolean get() = startMs != null && endMs != null

    /** Nächster Tastendruck: A setzen, dann B setzen, dann löschen. */
    fun next(positionMs: Long): AbLoop = when {
        startMs == null -> AbLoop(startMs = positionMs)
        endMs == null -> if (positionMs > startMs) AbLoop(startMs, positionMs) else AbLoop(startMs = positionMs)
        else -> AbLoop()
    }

    /** Sprungziel, wenn B erreicht ist; sonst null. */
    fun seekTarget(positionMs: Long): Long? {
        val a = startMs ?: return null
        val b = endMs ?: return null
        return if (positionMs >= b || positionMs < a - 500) a else null
    }
}

/** Playlist-Logik (rein, testbar). */
object PlaylistLogic {
    fun next(index: Int, size: Int, repeatAll: Boolean = false): Int? = when {
        size <= 0 -> null
        index + 1 < size -> index + 1
        repeatAll -> 0
        else -> null
    }

    fun previous(index: Int, size: Int, repeatAll: Boolean = false): Int? = when {
        size <= 0 -> null
        index - 1 >= 0 -> index - 1
        repeatAll -> size - 1
        else -> null
    }
}

/** Bild-in-Bild: Seitenverhältnis muss zwischen 1:2,39 und 2,39:1 liegen. Liefert (Zähler, Nenner). */
object PipRatio {
    fun clamp(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 16 to 9
        val r = width.toDouble() / height
        return when {
            r > 2.39 -> 239 to 100
            r < 1 / 2.39 -> 100 to 239
            else -> width to height
        }
    }
}

/** Merkt Fortsetzen-Position pro Datei und die Player-Schalter (Präfix `player_`). */
class PlayerStore(context: Context) {
    private val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    /** Im Privat-Modus werden Positionen unter eigenen Schlüsseln gemerkt (getrennter Verlauf). */
    private val POS: String = if (PrivateMode.active) PrivateMode.PRIVATE_POS else "player_pos_"
    private val TS: String = if (PrivateMode.active) PrivateMode.PRIVATE_TS else "player_ts_"

    /**
     * Merkt die Position unter [key] (Uri, bleibt für die Bibliothek) und, falls angegeben, zusätzlich
     * unter [stableKey] (siehe [PositionKeys.stable]). Mehr als 500 Einträge: älteste fliegen zuerst raus.
     */
    fun savePosition(key: String, positionMs: Long, durationMs: Long, stableKey: String? = null) {
        val pos = ResumeRule.positionToSave(positionMs, durationMs)
        val e = p.edit()
        for (k in listOfNotNull(key, stableKey)) {
            if (pos == null) { e.remove(POS + k); e.remove(TS + k) }
            else { e.putLong(POS + k, pos); e.putLong(TS + k, System.currentTimeMillis()) }
        }
        e.apply()
        if (pos != null) trim()
    }

    /** Zuerst der stabile Schlüssel, sonst Rückfall auf den alten (Uri-)Schlüssel. */
    fun resumePosition(key: String, durationMs: Long, stableKey: String? = null): Long {
        // Beide Schlüssel kennen: der zuletzt gespeicherte gewinnt (der schwebende Player speichert nur unter der Uri).
        val useStable = stableKey != null && p.contains(POS + stableKey) &&
            (!p.contains(POS + key) || p.getLong(TS + stableKey, 0L) >= p.getLong(TS + key, 0L))
        val saved = if (useStable) p.getLong(POS + stableKey!!, 0L) else p.getLong(POS + key, 0L)
        return ResumeRule.resumeAt(saved, durationMs)
    }

    fun clearPosition(key: String, stableKey: String? = null) {
        val e = p.edit()
        for (k in listOfNotNull(key, stableKey)) { e.remove(POS + k); e.remove(TS + k) }
        e.apply()
    }

    private fun trim() {
        val times = HashMap<String, Long>()
        for ((k, v) in p.all) {
            if (k.startsWith(POS) && v is Long) {
                val name = k.removePrefix(POS)
                times[name] = p.getLong(TS + name, 0L) // alte Einträge ohne Zeit gelten als älteste
            }
        }
        val drop = PositionKeys.evict(times)
        if (drop.isEmpty()) return
        val e = p.edit()
        for (k in drop) { e.remove(POS + k); e.remove(TS + k) }
        e.apply()
    }

    /** Alle gemerkten Positionen (Schlüssel = Uri-String, ggf. auch stabile `s:`-Schlüssel; Wert = ms), z. B. für den Fortschritt in der Medienbibliothek. */
    fun allPositions(): Map<String, Long> {
        val out = HashMap<String, Long>()
        for ((k, v) in p.all) {
            if (k.startsWith(POS) && v is Long) out[k.removePrefix(POS)] = v
        }
        return out
    }

    var resumeEnabled: Boolean
        get() = p.getBoolean("player_resume", true)
        set(v) { p.edit().putBoolean("player_resume", v).apply() }

    var backgroundAudio: Boolean
        get() = p.getBoolean("player_background_audio", false)
        set(v) { p.edit().putBoolean("player_background_audio", v).apply() }

    /** Untertitelgröße als Anteil der Bildhöhe. */
    var subtitleSize: Float
        get() = p.getFloat("player_sub_size", 0.0533f)
        set(v) { p.edit().putFloat("player_sub_size", v).apply() }

    var repeatAll: Boolean
        get() = p.getBoolean("player_repeat_all", false)
        set(v) { p.edit().putBoolean("player_repeat_all", v).apply() }

    companion object {
        private const val PREFS = "player_store"
    }
}

/** Ausrichtung des Players (MX: Auto/Quer/Hoch/Video-abhängig). */
enum class PlayerOrientation(val label: String) {
    AUTO("Automatisch (Sensor)"),
    LANDSCAPE("Quer"),
    PORTRAIT("Hoch"),
    VIDEO("Nach Video");

    companion object {
        fun parse(s: String?): PlayerOrientation = entries.firstOrNull { it.name == s } ?: VIDEO
    }
}

/** Aktion beim Doppeltippen. */
enum class DoubleTapAction(val label: String) {
    SEEK_ZONES("Links/rechts suchen, Mitte Pause"),
    PLAY_PAUSE("Wiedergabe/Pause"),
    NONE("Keine");

    companion object {
        fun parse(s: String?): DoubleTapAction = entries.firstOrNull { it.name == s } ?: SEEK_ZONES
    }
}

/** Dekoder-Wahl: HW = Hardware, HW+ = Erweiterung (Software) bevorzugen, SW = nur Software-Erweiterung. */
enum class DecoderMode(val label: String) {
    HW("Hardware (HW)"),
    HW_PLUS("Hardware+ (Erweiterung bevorzugt)"),
    SW("Software (SW)");

    companion object {
        fun parse(s: String?): DecoderMode = entries.firstOrNull { it.name == s } ?: HW
    }
}

/** Reine Logik der Player-Einstellungen (ohne Android, testbar). */
object PlayerSettingsLogic {
    /** Anzeigename für das Verhalten am Ende. */
    fun endBehaviorLabel(b: EndBehavior): String = when (b) {
        EndBehavior.NEXT -> "Nächste Datei"
        EndBehavior.LOOP_ALL -> "Liste wiederholen"
        EndBehavior.LOOP_ONE -> "Datei wiederholen"
        EndBehavior.STOP -> "Anhalten"
    }

    val SEEK_STEPS_S = listOf(5, 10, 15, 30, 60)
    val SUB_SIZES = listOf(0.04f, 0.0533f, 0.07f, 0.09f)
    const val MAX_BOOST_PERCENT = 200
    const val MIN_SENS = 0.25f
    const val MAX_SENS = 3f

    fun speed(v: Float): Float = v.coerceIn(0.25f, 8f)
    fun seekStepMs(seconds: Int): Long = seconds.coerceIn(1, 600) * 1000L
    fun sensitivity(v: Float): Float = v.coerceIn(MIN_SENS, MAX_SENS)
    fun boostPercent(v: Int): Int = v.coerceIn(100, MAX_BOOST_PERCENT)

    /** Verstärkung in Millibel für LoudnessEnhancer.setTargetGain; 100 % = 0 mB. */
    fun boostGainMb(percent: Int): Int {
        val p = boostPercent(percent)
        if (p <= 100) return 0
        return Math.round(2000.0 * Math.log10(p / 100.0)).toInt()
    }

    /** Wischstrecke/Pegel mit Empfindlichkeit skalieren. */
    fun scaled(delta: Float, sens: Float): Float = delta * sensitivity(sens)

    /** Farbe als ARGB-Int; ungültig -> Weiß. */
    fun parseColor(s: String?): Int =
        s?.trim()?.removePrefix("#")?.toLongOrNull(16)?.let { (it or 0xFF000000L).toInt() } ?: 0xFFFFFFFF.toInt()

    /** Bildschirmrichtung aus Einstellung und Videogröße: true = quer. Null = nicht sperren (Auto). */
    fun landscapeFor(o: PlayerOrientation, videoWidth: Int, videoHeight: Int): Boolean? = when (o) {
        PlayerOrientation.AUTO -> null
        PlayerOrientation.LANDSCAPE -> true
        PlayerOrientation.PORTRAIT -> false
        PlayerOrientation.VIDEO -> if (videoWidth <= 0 || videoHeight <= 0) null else videoWidth >= videoHeight
    }
}

/** Lese-Funktionen für die Player-Einstellungen (Datei `player_store`, Schlüssel `player_*`). */
object PlayerSettings {
    private fun p(c: Context) =
        c.applicationContext.getSharedPreferences("player_store", Context.MODE_PRIVATE)

    fun defaultSpeed(c: Context): Float = PlayerSettingsLogic.speed(p(c).getFloat("player_default_speed", 1f))
    fun setDefaultSpeed(c: Context, v: Float) { p(c).edit().putFloat("player_default_speed", PlayerSettingsLogic.speed(v)).apply() }

    fun seekStepSeconds(c: Context): Int = p(c).getInt("player_seek_step_s", 10).coerceIn(1, 600)
    fun seekStepMs(c: Context): Long = PlayerSettingsLogic.seekStepMs(seekStepSeconds(c))
    fun setSeekStepSeconds(c: Context, v: Int) { p(c).edit().putInt("player_seek_step_s", v.coerceIn(1, 600)).apply() }

    fun gesturesEnabled(c: Context): Boolean = p(c).getBoolean("player_gestures", true)
    fun setGesturesEnabled(c: Context, v: Boolean) { p(c).edit().putBoolean("player_gestures", v).apply() }
    fun brightnessGestureEnabled(c: Context): Boolean = gesturesEnabled(c) && p(c).getBoolean("player_gesture_brightness", true)
    fun volumeGestureEnabled(c: Context): Boolean = gesturesEnabled(c) && p(c).getBoolean("player_gesture_volume", true)
    fun seekGestureEnabled(c: Context): Boolean = gesturesEnabled(c) && p(c).getBoolean("player_gesture_seek", true)
    fun setBrightnessGestureEnabled(c: Context, v: Boolean) { p(c).edit().putBoolean("player_gesture_brightness", v).apply() }
    fun setVolumeGestureEnabled(c: Context, v: Boolean) { p(c).edit().putBoolean("player_gesture_volume", v).apply() }
    fun setSeekGestureEnabled(c: Context, v: Boolean) { p(c).edit().putBoolean("player_gesture_seek", v).apply() }

    /** Empfindlichkeit 0,25..3 (1 = Standard). */
    fun brightnessSensitivity(c: Context): Float = PlayerSettingsLogic.sensitivity(p(c).getFloat("player_sens_brightness", 1f))
    fun volumeSensitivity(c: Context): Float = PlayerSettingsLogic.sensitivity(p(c).getFloat("player_sens_volume", 1f))
    fun seekSensitivity(c: Context): Float = PlayerSettingsLogic.sensitivity(p(c).getFloat("player_sens_seek", 1f))
    fun setBrightnessSensitivity(c: Context, v: Float) { p(c).edit().putFloat("player_sens_brightness", PlayerSettingsLogic.sensitivity(v)).apply() }
    fun setVolumeSensitivity(c: Context, v: Float) { p(c).edit().putFloat("player_sens_volume", PlayerSettingsLogic.sensitivity(v)).apply() }
    fun setSeekSensitivity(c: Context, v: Float) { p(c).edit().putFloat("player_sens_seek", PlayerSettingsLogic.sensitivity(v)).apply() }

    fun orientation(c: Context): PlayerOrientation = PlayerOrientation.parse(p(c).getString("player_orientation", null))
    fun setOrientation(c: Context, v: PlayerOrientation) { p(c).edit().putString("player_orientation", v.name).apply() }

    /** Gleicher Schlüssel wie PlayerStore.resumeEnabled / backgroundAudio. */
    fun resumeEnabled(c: Context): Boolean = p(c).getBoolean("player_resume", true)
    fun backgroundPlayback(c: Context): Boolean = p(c).getBoolean("player_background_audio", false)

    fun defaultAspect(c: Context): AspectMode =
        AspectMode.entries.firstOrNull { it.name == p(c).getString("player_aspect", null) } ?: AspectMode.FIT
    fun setDefaultAspect(c: Context, v: AspectMode) { p(c).edit().putString("player_aspect", v.name).apply() }

    fun keepScreenOn(c: Context): Boolean = p(c).getBoolean("player_keep_screen_on", true)
    fun setKeepScreenOn(c: Context, v: Boolean) { p(c).edit().putBoolean("player_keep_screen_on", v).apply() }

    /** Untertitelgröße als Anteil der Bildhöhe (gleicher Schlüssel wie PlayerStore.subtitleSize). */
    fun subtitleSize(c: Context): Float = p(c).getFloat("player_sub_size", 0.0533f)
    fun setSubtitleSize(c: Context, v: Float) { p(c).edit().putFloat("player_sub_size", v).apply() }
    /** Untertitelfarbe als ARGB-Int. */
    fun subtitleColor(c: Context): Int = p(c).getInt("player_sub_color", 0xFFFFFFFF.toInt())
    fun setSubtitleColor(c: Context, v: Int) { p(c).edit().putInt("player_sub_color", v).apply() }
    fun subtitleAutoLoad(c: Context): Boolean = p(c).getBoolean("player_sub_autoload", true)
    fun setSubtitleAutoLoad(c: Context, v: Boolean) { p(c).edit().putBoolean("player_sub_autoload", v).apply() }

    fun doubleTapAction(c: Context): DoubleTapAction = DoubleTapAction.parse(p(c).getString("player_double_tap", null))
    fun setDoubleTapAction(c: Context, v: DoubleTapAction) { p(c).edit().putString("player_double_tap", v.name).apply() }

    /** Lautstärke-Verstärkung in Prozent (100..200); mit boostGainMb() an LoudnessEnhancer.setTargetGain. */
    fun volumeBoostPercent(c: Context): Int = PlayerSettingsLogic.boostPercent(p(c).getInt("player_volume_boost", 100))
    fun setVolumeBoostPercent(c: Context, v: Int) { p(c).edit().putInt("player_volume_boost", PlayerSettingsLogic.boostPercent(v)).apply() }
    fun volumeBoostGainMb(c: Context): Int = PlayerSettingsLogic.boostGainMb(volumeBoostPercent(c))

    /** Verhalten am Ende; ohne gespeicherten Wert gilt der alte Schalter `player_repeat_all`. */
    fun endBehavior(c: Context): EndBehavior {
        val sp = p(c)
        return if (sp.contains("player_end_behavior")) EndBehavior.fromKey(sp.getString("player_end_behavior", null))
        else if (sp.getBoolean("player_repeat_all", false)) EndBehavior.LOOP_ALL else EndBehavior.NEXT
    }
    fun setEndBehavior(c: Context, v: EndBehavior) { p(c).edit().putString("player_end_behavior", v.key).apply() }

    /** Dekoder-Modus (Schlüssel `player_decoder_mode`, Standard HW). */
    fun decoderMode(c: Context): DecoderMode = DecoderMode.parse(p(c).getString("player_decoder_mode", null))
    fun setDecoderMode(c: Context, v: DecoderMode) { p(c).edit().putString("player_decoder_mode", v.name).apply() }

    /** Helligkeit dauerhaft merken (Schlüssel `player_remember_brightness`, Standard aus). */
    fun rememberBrightness(c: Context): Boolean = p(c).getBoolean("player_remember_brightness", false)
    fun setRememberBrightness(c: Context, v: Boolean) { p(c).edit().putBoolean("player_remember_brightness", v).apply() }

    /** true = genaues Suchen, false = Keyframe (Schlüssel `player_seek_exact`, Standard Keyframe). */
    fun seekExact(c: Context): Boolean = p(c).getBoolean("player_seek_exact", false)
    fun setSeekExact(c: Context, v: Boolean) { p(c).edit().putBoolean("player_seek_exact", v).apply() }
}
