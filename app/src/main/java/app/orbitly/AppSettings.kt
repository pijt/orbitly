package app.orbitly

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Hell"),
    DARK("Dunkel"),
}

enum class Accent(val label: String, val argb: Long) {
    BLUE("Blau", 0xFF1E6FD9),
    GREEN("Grün", 0xFF2E9E5B),
    ORANGE("Orange", 0xFFE8842A),
    PURPLE("Violett", 0xFF7B4FD1),
}

/** Einstellungen als Compose-State: Activity und Overlay-Service laufen im selben Prozess und teilen sich den Zustand. */
object AppSettings {
    private const val PREFS = "orbitly_prefs"
    private var loaded = false

    var themeMode by mutableStateOf(ThemeMode.SYSTEM)
        private set
    var accent by mutableStateOf(Accent.BLUE)
        private set
    var autoHide by mutableStateOf(true)
        private set
    var watermark by mutableStateOf(false)
        private set
    var confirmScreenshot by mutableStateOf(false)
        private set
    var hideDuringRecording by mutableStateOf(true)
        private set

    /** Auswahl-Modus beim sofortigen Ziehen des Flow-Buttons (Schlüssel screenpick_enabled). */
    var screenPickEnabled by mutableStateOf(true)
        private set

    /** Wartezeit ohne Erkennung bis zum Bereichsmodus in ms (Schlüssel screenpick_dwell_ms). */
    var screenPickDwellMs by mutableStateOf(ScreenPickLogic.DWELL_DEFAULT_MS)
        private set

    /** Nachaktions-Leiste nach der Bereichsauswahl (Schlüssel region_post_bar_enabled). Aus = sofort speichern. */
    var regionPostBarEnabled by mutableStateOf(true)
        private set

    /** Wischen in 8 statt 4 Richtungen (Schlüssel flow_eight_directions). */
    var flowEightDirections by mutableStateOf(false)
        private set

    /** Doppeltipp-Intervall in ms (Schlüssel flow_double_tap_ms). */
    var doubleTapMs by mutableStateOf(GestureTuning.DOUBLE_TAP_DEFAULT_MS)
        private set

    /** Halte-Dauer bis zum Verschieben/langen Drücken in ms (Schlüssel flow_long_press_ms). */
    var longPressMs by mutableStateOf(GestureTuning.LONG_PRESS_DEFAULT_MS)
        private set

    /** Wisch-Empfindlichkeit in Prozent (Schlüssel flow_swipe_sensitivity), 100 = Standard. */
    var swipeSensitivity by mutableStateOf(GestureTuning.SENSITIVITY_DEFAULT)
        private set

    /** Kurzes Vibrieren, sobald ein Wischen erkannt ist (Schlüssel flow_haptic_swipe); gilt nur bei eingeschalteter Vibration. */
    var swipeHaptic by mutableStateOf(true)
        private set

    /** Handschrift-Gesten am Flow-Button (Schlüssel hw_enabled), Standard aus. */
    var handwritingEnabled by mutableStateOf(false)
        private set

    /** Eigene aufgenommene Zeichen (Schlüssel hw_glyphs). */
    val userGlyphs = mutableStateListOf<HwGlyph>()

    /** Zuordnung Zeichen (key) -> Aktion (Schlüssel hw_action_<key>); Standard NONE. */
    val handwritingActions = mutableStateMapOf<String, GestureAction>()

    fun handwritingGlyphs(): List<HwGlyph> = HandwritingBuiltins.all + userGlyphs
    fun handwritingAction(key: String): GestureAction = handwritingActions[key] ?: GestureAction.NONE

    /** Lese-Funktionen für OverlayService. */
    fun doubleTapTimeoutMs(): Long = doubleTapMs.toLong()
    fun longPressTimeoutMs(): Long = longPressMs.toLong()
    fun swipeThresholdPx(touchSlopPx: Int): Float =
        GestureTuning.swipeThresholdPx(touchSlopPx, swipeSensitivity)

    /** Zuordnung Geste -> Aktion. Standard: Tippen startet die Text-Auswahl, Doppeltippen öffnet das Flow-Menü, langes Drücken öffnet das Hauptfenster. */
    val gestureActions = mutableStateMapOf<Gesture, GestureAction>()

    fun actionFor(gesture: Gesture): GestureAction =
        gestureActions[gesture] ?: defaultAction(gesture)

    private fun defaultAction(gesture: Gesture): GestureAction =
        when (gesture) {
            Gesture.TAP -> GestureAction.TEXT_PICKER
            Gesture.DOUBLE_TAP -> GestureAction.FLOW_MENU
            Gesture.LONG_PRESS -> GestureAction.TOGGLE_WINDOW
            else -> GestureAction.NONE
        }

    /**
     * Liest alle Werte noch einmal aus dem Speicher, z. B. nach dem Wiederherstellen einer Sicherung.
     * Vom Hauptthread aufrufen: Die Oberflächen lesen diese Werte.
     */
    fun reload(context: Context) {
        loaded = false
        // Zuordnungen zu Zeichen, die es nicht mehr gibt, blieben sonst stehen.
        handwritingActions.clear()
        load(context)
    }

    fun load(context: Context) {
        FileSettings.attach(context)
        if (loaded) return
        PrivateAreas.init(context)
        HideRules.init(context)
        Forget.purgeOnStart(context)
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        themeMode = runCatching { ThemeMode.valueOf(p.getString("theme", "") ?: "") }
            .getOrDefault(ThemeMode.SYSTEM)
        accent = runCatching { Accent.valueOf(p.getString("accent", "") ?: "") }
            .getOrDefault(Accent.BLUE)
        autoHide = p.getBoolean("auto_hide", true)
        watermark = p.getBoolean("watermark", false)
        confirmScreenshot = p.getBoolean("confirm_screenshot", false)
        hideDuringRecording = p.getBoolean("hide_during_recording", true)
        regionPostBarEnabled = p.getBoolean("region_post_bar_enabled", true)
        Gesture.entries.forEach { g ->
            gestureActions[g] = runCatching {
                GestureAction.valueOf(p.getString("gesture_${g.name}", "") ?: "")
            }.getOrDefault(defaultAction(g))
        }
        flowEightDirections = p.getBoolean("flow_eight_directions", false)
        doubleTapMs = GestureTuning.clampDoubleTapMs(p.getInt("flow_double_tap_ms", GestureTuning.DOUBLE_TAP_DEFAULT_MS))
        longPressMs = GestureTuning.clampLongPressMs(p.getInt("flow_long_press_ms", GestureTuning.LONG_PRESS_DEFAULT_MS))
        swipeSensitivity = GestureTuning.clampSensitivity(p.getInt("flow_swipe_sensitivity", GestureTuning.SENSITIVITY_DEFAULT))
        swipeHaptic = p.getBoolean("flow_haptic_swipe", true)
        screenPickEnabled = p.getBoolean("screenpick_enabled", true)
        screenPickDwellMs = ScreenPickLogic.clampDwellMs(p.getInt("screenpick_dwell_ms", ScreenPickLogic.DWELL_DEFAULT_MS))
        handwritingEnabled = p.getBoolean("hw_enabled", false)
        userGlyphs.clear()
        userGlyphs.addAll(HandwritingLogic.parse(p.getString("hw_glyphs", "") ?: ""))
        handwritingGlyphs().forEach { g ->
            handwritingActions[g.key] = runCatching {
                GestureAction.valueOf(p.getString("hw_action_${g.key}", "") ?: "")
            }.getOrDefault(GestureAction.NONE)
        }
        loaded = true
    }

    fun setThemeMode(context: Context, value: ThemeMode) {
        themeMode = value
        prefs(context).edit().putString("theme", value.name).apply()
    }

    fun setAccent(context: Context, value: Accent) {
        accent = value
        prefs(context).edit().putString("accent", value.name).apply()
    }

    fun setAutoHide(context: Context, value: Boolean) {
        autoHide = value
        prefs(context).edit().putBoolean("auto_hide", value).apply()
    }

    fun setWatermark(context: Context, value: Boolean) {
        watermark = value
        prefs(context).edit().putBoolean("watermark", value).apply()
    }

    fun setConfirmScreenshot(context: Context, value: Boolean) {
        confirmScreenshot = value
        prefs(context).edit().putBoolean("confirm_screenshot", value).apply()
    }

    fun setHideDuringRecording(context: Context, value: Boolean) {
        hideDuringRecording = value
        prefs(context).edit().putBoolean("hide_during_recording", value).apply()
    }

    fun setRegionPostBarEnabled(context: Context, value: Boolean) {
        regionPostBarEnabled = value
        prefs(context).edit().putBoolean("region_post_bar_enabled", value).apply()
    }

    fun setGestureAction(context: Context, gesture: Gesture, action: GestureAction) {
        gestureActions[gesture] = action
        prefs(context).edit().putString("gesture_${gesture.name}", action.name).apply()
    }

    fun setFlowEightDirections(context: Context, value: Boolean) {
        flowEightDirections = value
        prefs(context).edit().putBoolean("flow_eight_directions", value).apply()
    }

    fun setScreenPickEnabled(context: Context, value: Boolean) {
        screenPickEnabled = value
        prefs(context).edit().putBoolean("screenpick_enabled", value).apply()
    }

    fun setScreenPickDwellMs(context: Context, value: Int) {
        screenPickDwellMs = ScreenPickLogic.clampDwellMs(value)
        prefs(context).edit().putInt("screenpick_dwell_ms", screenPickDwellMs).apply()
    }

    fun setDoubleTapMs(context: Context, value: Int) {
        doubleTapMs = GestureTuning.clampDoubleTapMs(value)
        prefs(context).edit().putInt("flow_double_tap_ms", doubleTapMs).apply()
    }

    fun setLongPressMs(context: Context, value: Int) {
        longPressMs = GestureTuning.clampLongPressMs(value)
        prefs(context).edit().putInt("flow_long_press_ms", longPressMs).apply()
    }

    fun setSwipeSensitivity(context: Context, value: Int) {
        swipeSensitivity = GestureTuning.clampSensitivity(value)
        prefs(context).edit().putInt("flow_swipe_sensitivity", swipeSensitivity).apply()
    }

    fun setSwipeHaptic(context: Context, value: Boolean) {
        swipeHaptic = value
        prefs(context).edit().putBoolean("flow_haptic_swipe", value).apply()
    }

    fun setHandwritingEnabled(context: Context, value: Boolean) {
        handwritingEnabled = value
        prefs(context).edit().putBoolean("hw_enabled", value).apply()
    }

    fun setHandwritingAction(context: Context, key: String, action: GestureAction) {
        handwritingActions[key] = action
        prefs(context).edit().putString("hw_action_$key", action.name).apply()
    }

    /** Nimmt ein eigenes Zeichen auf; false bei leerem Namen oder unbrauchbarer Spur. */
    fun addUserGlyph(context: Context, name: String, points: List<HwPoint>): Boolean {
        val g = HandwritingLogic.newUserGlyph(name, points, "user:" + System.currentTimeMillis()) ?: return false
        userGlyphs.add(g)
        prefs(context).edit().putString("hw_glyphs", HandwritingLogic.serialize(userGlyphs.toList())).apply()
        return true
    }

    fun deleteUserGlyph(context: Context, key: String) {
        userGlyphs.removeAll { it.key == key }
        handwritingActions.remove(key)
        prefs(context).edit()
            .putString("hw_glyphs", HandwritingLogic.serialize(userGlyphs.toList()))
            .remove("hw_action_$key").apply()
    }

    /** Setzt alle Gesten auf die empfohlene Belegung (Wischen frei). */
    fun applyRecommendedGestures(context: Context) {
        Gesture.entries.forEach { g ->
            setGestureAction(context, g, GestureTuning.RECOMMENDED[g] ?: GestureAction.NONE)
        }
    }

    /** Füllt nur unbelegte Gesten mit der Empfehlung; belegte bleiben. */
    fun fillRecommendedUnassigned(context: Context) {
        val target = GestureTuning.fillUnassigned(Gesture.entries.associateWith { actionFor(it) })
        target.forEach { (g, a) -> if (actionFor(g) != a) setGestureAction(context, g, a) }
    }

    /** Ist das Flow-Menü einer belegbaren Geste zugeordnet? */
    fun flowMenuAssigned(): Boolean =
        GestureTuning.flowMenuAssigned(Gesture.entries.associateWith { actionFor(it) }, flowEightDirections)

    fun resetGestureTuning(context: Context) {
        setDoubleTapMs(context, GestureTuning.DOUBLE_TAP_DEFAULT_MS)
        setLongPressMs(context, GestureTuning.LONG_PRESS_DEFAULT_MS)
        setSwipeSensitivity(context, GestureTuning.SENSITIVITY_DEFAULT)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
