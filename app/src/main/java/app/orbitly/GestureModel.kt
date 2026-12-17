package app.orbitly

/** Gesten, die am schwebenden Button erkannt werden. */
enum class Gesture(val label: String) {
    TAP("Tippen"),
    DOUBLE_TAP("Doppeltippen"),
    LONG_PRESS("Lange drücken"),
    SWIPE_UP("Nach oben wischen"),
    SWIPE_DOWN("Nach unten wischen"),
    SWIPE_LEFT("Nach links wischen"),
    SWIPE_RIGHT("Nach rechts wischen"),
    SWIPE_UP_LEFT("Nach links oben wischen"),
    SWIPE_UP_RIGHT("Nach rechts oben wischen"),
    SWIPE_DOWN_LEFT("Nach links unten wischen"),
    SWIPE_DOWN_RIGHT("Nach rechts unten wischen");

    /** Diagonale Wischrichtungen gibt es nur im 8-Richtungen-Modus. */
    val isDiagonal: Boolean
        get() = this == SWIPE_UP_LEFT || this == SWIPE_UP_RIGHT ||
            this == SWIPE_DOWN_LEFT || this == SWIPE_DOWN_RIGHT

    companion object {
        /** Gesten, die im jeweiligen Modus belegbar sind. */
        fun available(eightDirections: Boolean): List<Gesture> =
            entries.filter { eightDirections || !it.isDiagonal }

        /**
         * Wischrichtung aus Verschiebung (dx, dy in Bildschirmkoordinaten, y zeigt nach unten).
         * 4 Richtungen: Sektoren von 90 Grad; 8 Richtungen: Sektoren von 45 Grad.
         */
        fun swipe(dx: Float, dy: Float, eightDirections: Boolean): Gesture {
            // Winkel 0 = rechts, gegen den Uhrzeigersinn positiv (dy invertiert, weil y nach unten wächst).
            var deg = Math.toDegrees(Math.atan2(-dy.toDouble(), dx.toDouble()))
            if (deg < 0) deg += 360.0
            if (!eightDirections) {
                return when {
                    deg >= 315.0 || deg < 45.0 -> SWIPE_RIGHT
                    deg < 135.0 -> SWIPE_UP
                    deg < 225.0 -> SWIPE_LEFT
                    else -> SWIPE_DOWN
                }
            }
            return when {
                deg >= 337.5 || deg < 22.5 -> SWIPE_RIGHT
                deg < 67.5 -> SWIPE_UP_RIGHT
                deg < 112.5 -> SWIPE_UP
                deg < 157.5 -> SWIPE_UP_LEFT
                deg < 202.5 -> SWIPE_LEFT
                deg < 247.5 -> SWIPE_DOWN_LEFT
                deg < 292.5 -> SWIPE_DOWN
                else -> SWIPE_DOWN_RIGHT
            }
        }
    }
}

/** Aktionen, die einer Geste zugeordnet werden können. */
enum class GestureAction(val label: String, val needsAccessibility: Boolean) {
    NONE("Keine Aktion", false),
    TOGGLE_WINDOW("Hauptfenster öffnen/schließen", false),
    NEW_WINDOW("Neues Fenster öffnen", false),
    NEXT_WINDOW("Zum nächsten Fenster wechseln", false),
    CLOSE_ALL_WINDOWS("Alle Fenster schließen", false),
    BACK("Zurück", true),
    HOME("Home", true),
    RECENTS("Übersicht (Recents)", true),
    APP_SWITCH("Schnell zur letzten App wechseln", true),
    QUICK_SETTINGS("Schnelleinstellungen öffnen", true),
    SCREENSHOT_FULL("Screenshot: ganzer Bildschirm", false),
    SCREENSHOT_CROP("Screenshot: Bereich wählen", false),
    SCREENSHOT_LONG("Screenshot: langer Screenshot (scrollt automatisch)", false),
    RECORD_TOGGLE("Bildschirmaufnahme starten/stoppen", false),
    VOICE_INPUT("Spracheingabe (Text anzeigen)", false),
    CLOSE_THIS_APP("Diese App schließen (Shizuku)", false),
    CLOSE_OTHER_APPS("Andere Apps schließen (Shizuku)", false),
    OPEN_CLIPBOARD("Zwischenablage-Verlauf öffnen (mit Suche)", false),
    TEXT_PICKER("Text auf dem Bildschirm auswählen und kopieren", false),
    FLOATING_PLAYER("Schwebender Player", false),
    BURST_SCREENSHOT("Screenshot-Serie", false),
    OPEN_VIDEO_PLAYER("Videoplayer öffnen", false),
    OPEN_FILE_MANAGER("Dateimanager öffnen", false),
    OPEN_GALLERY("Galerie öffnen", false),
    OPEN_MUSIC_PLAYER("Musikplayer öffnen", false),
    OPEN_PRIVATE("Privaten Bereich öffnen", false),
    FLOW_MENU("Flow-Menü öffnen", false);

    /** Kurzbeschreibung je Aktion für die Auswahl. */
    val description: String
        get() = when (this) {
            NONE -> "Die Geste tut nichts."
            TOGGLE_WINDOW -> "Öffnet das Hauptfenster oder schließt es wieder."
            NEW_WINDOW -> "Öffnet ein weiteres Fenster (höchstens sechs)."
            NEXT_WINDOW -> "Holt das nächste Fenster nach vorn."
            CLOSE_ALL_WINDOWS -> "Schließt alle offenen Fenster."
            BACK -> "Wie die Zurück-Taste (Bedienungshilfe nötig)."
            HOME -> "Wie die Home-Taste (Bedienungshilfe nötig)."
            RECENTS -> "Öffnet die Übersicht der letzten Apps (Bedienungshilfe nötig)."
            APP_SWITCH -> "Wechselt direkt zur zuletzt benutzten App (Bedienungshilfe nötig)."
            QUICK_SETTINGS -> "Zieht die Schnelleinstellungen auf (Bedienungshilfe nötig)."
            SCREENSHOT_FULL -> "Speichert den ganzen Bildschirm als Bild."
            SCREENSHOT_CROP -> "Du ziehst einen Bereich auf, nur dieser wird gespeichert."
            SCREENSHOT_LONG -> "Scrollt automatisch und fügt die Teile zu einem langen Bild zusammen."
            RECORD_TOGGLE -> "Startet oder beendet die Bildschirmaufnahme."
            VOICE_INPUT -> "Wandelt Gesprochenes in Text um und zeigt ihn an."
            CLOSE_THIS_APP -> "Beendet die gerade geöffnete App (nur mit Shizuku)."
            CLOSE_OTHER_APPS -> "Beendet alle anderen Apps im Hintergrund (nur mit Shizuku)."
            OPEN_CLIPBOARD -> "Zeigt den Zwischenablage-Verlauf mit Suche."
            TEXT_PICKER -> "Wählt Text vom Bildschirm aus und kopiert ihn."
            FLOATING_PLAYER -> "Startet den schwebenden Player mit der zuletzt gespielten Liste oder schließt ihn wieder."
            BURST_SCREENSHOT -> "Macht eine Serie von Screenshots mit Anzahl und Abstand aus den Aufnahme-Einstellungen."
            OPEN_VIDEO_PLAYER -> "Öffnet die Startansicht des Videoplayers."
            OPEN_FILE_MANAGER -> "Öffnet den Dateimanager."
            OPEN_GALLERY -> "Öffnet die Galerie."
            OPEN_MUSIC_PLAYER -> "Öffnet den Musikplayer."
            OPEN_PRIVATE -> "Öffnet den privaten Bereich und schaltet den Privat-Modus ein."
            FLOW_MENU -> "Öffnet das Flow-Menü am Button."
        }

    /** Gruppe für die gegliederte Auswahl. */
    val group: ActionGroup
        get() = when (this) {
            NONE -> ActionGroup.GENERAL
            TOGGLE_WINDOW, NEW_WINDOW, NEXT_WINDOW, CLOSE_ALL_WINDOWS, FLOW_MENU -> ActionGroup.GENERAL
            BACK, HOME, RECENTS, APP_SWITCH, QUICK_SETTINGS -> ActionGroup.SYSTEM
            SCREENSHOT_FULL, SCREENSHOT_CROP, SCREENSHOT_LONG, RECORD_TOGGLE, BURST_SCREENSHOT -> ActionGroup.CAPTURE
            VOICE_INPUT, OPEN_CLIPBOARD, TEXT_PICKER -> ActionGroup.TEXT
            FLOATING_PLAYER, OPEN_VIDEO_PLAYER, OPEN_FILE_MANAGER, OPEN_GALLERY, OPEN_MUSIC_PLAYER, OPEN_PRIVATE -> ActionGroup.GENERAL
            CLOSE_THIS_APP, CLOSE_OTHER_APPS -> ActionGroup.APPS
        }

    companion object {
        /** Aktionen nach Gruppen, in Anzeige-Reihenfolge; leere Gruppen entfallen. */
        fun grouped(): List<Pair<ActionGroup, List<GestureAction>>> =
            ActionGroup.entries.map { g -> g to entries.filter { it.group == g } }
                .filter { it.second.isNotEmpty() }
    }
}

/** Gruppen der Aktionsauswahl. */
enum class ActionGroup(val label: String) {
    GENERAL("Allgemein"),
    SYSTEM("System"),
    CAPTURE("Bildschirm aufnehmen"),
    TEXT("Text und Eingabe"),
    APPS("Apps beenden (Shizuku)"),
}

/** Gruppen der Gesten für die Einstellungen. */
enum class GestureGroup(val label: String) {
    TAPS("Tippen und Halten"),
    SWIPES("Wischen"),
}

/** Reine Rechenlogik für die einstellbaren Zeiten und die Empfindlichkeit. */
object GestureTuning {
    const val DOUBLE_TAP_MIN_MS = 150
    const val DOUBLE_TAP_MAX_MS = 600
    const val DOUBLE_TAP_DEFAULT_MS = 300
    const val LONG_PRESS_MIN_MS = 200
    const val LONG_PRESS_MAX_MS = 1000
    const val LONG_PRESS_DEFAULT_MS = 400
    const val SENSITIVITY_MIN = 50
    const val SENSITIVITY_MAX = 200
    const val SENSITIVITY_DEFAULT = 100

    fun clampDoubleTapMs(v: Int) = v.coerceIn(DOUBLE_TAP_MIN_MS, DOUBLE_TAP_MAX_MS)
    fun clampLongPressMs(v: Int) = v.coerceIn(LONG_PRESS_MIN_MS, LONG_PRESS_MAX_MS)
    fun clampSensitivity(v: Int) = v.coerceIn(SENSITIVITY_MIN, SENSITIVITY_MAX)

    /**
     * Mindestweg in Pixeln, ab dem eine Bewegung als Wischen gilt.
     * Empfindlichkeit 100 = Standard (doppelter touchSlop); höher = kürzerer Weg, niedriger = längerer Weg.
     * Nie unter touchSlop (sonst würde jedes Zittern zum Wischen).
     */
    fun swipeThresholdPx(touchSlopPx: Int, sensitivityPercent: Int): Float =
        (touchSlopPx * 2f * 100f / clampSensitivity(sensitivityPercent)).coerceAtLeast(touchSlopPx.toFloat())

    /** Wirksamer Wisch-Mindestweg in Pixeln (Regler, aber nie unter dem Touch-Slop). Gleiche Rechnung wie im Service. */
    fun effectiveSwipePx(touchSlopPx: Int, sensitivityPercent: Int): Float =
        FlowButtonLogic.swipeMin(touchSlopPx, swipeThresholdPx(touchSlopPx, sensitivityPercent))

    /**
     * Ergebnis beim Loslassen: die Wisch-Geste, wenn der Weg den Mindestweg erreicht, sonst null
     * (zählt dann als Tippen). Gemeinsam genutzt von Service und Vorschau, damit beide gleich entscheiden.
     */
    fun classifyRelease(dx: Float, dy: Float, touchSlopPx: Int, sensitivityPercent: Int, eightDirections: Boolean): Gesture? {
        val dist = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
        return if (dist >= effectiveSwipePx(touchSlopPx, sensitivityPercent)) Gesture.swipe(dx, dy, eightDirections) else null
    }

    /** Empfohlene Belegung: Tippen = Text wählen, Doppeltippen = Flow-Menü, Halten = Hauptfenster. */
    val RECOMMENDED: Map<Gesture, GestureAction> = mapOf(
        Gesture.TAP to GestureAction.TEXT_PICKER,
        Gesture.DOUBLE_TAP to GestureAction.FLOW_MENU,
        Gesture.LONG_PRESS to GestureAction.TOGGLE_WINDOW,
    )

    /** Gesten, deren aktuelle Belegung von der empfohlenen abweicht und nicht leer ist (würden überschrieben). */
    fun recommendedConflicts(actions: Map<Gesture, GestureAction>): List<Gesture> =
        Gesture.entries.filter { g ->
            val cur = actions[g] ?: GestureAction.NONE
            val rec = RECOMMENDED[g] ?: GestureAction.NONE
            cur != GestureAction.NONE && cur != rec
        }

    /** Belegung nach "Nur unbelegte füllen": belegte Gesten bleiben, leere bekommen die Empfehlung. */
    fun fillUnassigned(actions: Map<Gesture, GestureAction>): Map<Gesture, GestureAction> =
        Gesture.entries.associateWith { g ->
            val cur = actions[g] ?: GestureAction.NONE
            if (cur == GestureAction.NONE) RECOMMENDED[g] ?: GestureAction.NONE else cur
        }

    /** Hinweis zum Verschieben, abhängig von der Belegung "Lange drücken". */
    fun dragHint(longPress: GestureAction): String =
        if (longPress == GestureAction.NONE) {
            "Kurz halten (Vibration) und dann ziehen verschiebt den Button. Sofort wischen, tippen oder doppeltippen löst die zugeordnete Aktion aus."
        } else {
            "Kurz halten (Vibration) und sofort ziehen verschiebt den Button. Halten und ohne Bewegung loslassen löst „${longPress.label}“ aus. Sofort wischen, tippen oder doppeltippen löst die jeweils zugeordnete Aktion aus."
        }

    /** Gesten (im aktuellen Modus) mit einer Systemaktion, die die Bedienungshilfe braucht. */
    fun gesturesNeedingAccessibility(actions: Map<Gesture, GestureAction>, eightDirections: Boolean): List<Gesture> =
        Gesture.available(eightDirections).filter { actions[it]?.needsAccessibility == true }

    /** Hinweistext, wenn Systemaktionen belegt sind, die Bedienungshilfe aber aus ist; sonst null. */
    fun accessibilityWarning(actions: Map<Gesture, GestureAction>, eightDirections: Boolean, accessibilityOn: Boolean): String? {
        if (accessibilityOn) return null
        val list = gesturesNeedingAccessibility(actions, eightDirections)
        if (list.isEmpty()) return null
        return "Hinweis: " + list.joinToString(", ") { it.label } +
            " ist mit einer Systemaktion belegt, die nur mit aktiver Bedienungshilfe funktioniert. Ohne sie passiert nichts."
    }

    /** Ist Doppeltippen belegt? Dann wartet Tippen kurz, ob ein zweites Tippen folgt. */
    fun tapWaitsForDoubleTap(actions: Map<Gesture, GestureAction>): Boolean =
        (actions[Gesture.DOUBLE_TAP] ?: GestureAction.NONE) != GestureAction.NONE

    fun doubleTapWaitHint(actions: Map<Gesture, GestureAction>, doubleTapMs: Int): String? =
        if (tapWaitsForDoubleTap(actions)) {
            "Hinweis: Weil Doppeltippen belegt ist, wartet Tippen bis zu $doubleTapMs ms, ob ein zweites Tippen folgt. Ohne Belegung von Doppeltippen reagiert Tippen sofort."
        } else null

    /** Ist FLOW_MENU einer im aktuellen Modus belegbaren Geste zugeordnet? */
    fun flowMenuAssigned(actions: Map<Gesture, GestureAction>, eightDirections: Boolean): Boolean =
        Gesture.available(eightDirections).any { actions[it] == GestureAction.FLOW_MENU }
}

/** Gruppe einer Geste. */
val Gesture.group: GestureGroup
    get() = when (this) {
        Gesture.TAP, Gesture.DOUBLE_TAP, Gesture.LONG_PRESS -> GestureGroup.TAPS
        else -> GestureGroup.SWIPES
    }

/** Kurzbeschreibung, wie die Geste ausgelöst wird. */
val Gesture.description: String
    get() = when (this) {
        Gesture.TAP -> "Kurz auf den Button tippen."
        Gesture.DOUBLE_TAP -> "Zweimal schnell tippen; bei Belegung wartet das Tippen kurz."
        Gesture.LONG_PRESS -> "Halten, bis es vibriert, dann loslassen ohne zu ziehen."
        else -> "Vom Button aus sofort in diese Richtung wischen."
    }

/** Welche Haptik-Ereignisse es am Flow-Button gibt. */
enum class HapticEvent { ARMED, SWIPE_RECOGNIZED }

/** Reine Logik: ob ein Haptik-Ereignis vibrieren soll. Der Hauptschalter „Vibration“ gilt immer zuerst. */
object GestureHaptics {
    fun shouldVibrate(event: HapticEvent, masterOn: Boolean, swipeTickOn: Boolean): Boolean {
        if (!masterOn) return false
        return when (event) {
            HapticEvent.ARMED -> true
            HapticEvent.SWIPE_RECOGNIZED -> swipeTickOn
        }
    }
}
