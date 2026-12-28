package app.orbitly

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Bedienungshilfe von Orbitly. Sie macht drei Dinge:
 *
 * 1. Führt die Systemaktionen aus, die der Nutzer einer Geste zugeordnet hat
 *    (Zurück, Home, Übersicht, Schnelleinstellungen, schnell zur letzten App).
 * 2. Blendet den Button aus, solange eine der Apps in HIDE_PACKAGES im Vordergrund ist
 *    (Berechtigungsdialoge, Paketinstaller). Android blockiert dort Eingaben,
 *    wenn ein Overlay darüberliegt.
 * 3. Merkt sich die zuletzt geöffnete App (für das Wasserzeichen und "diese App schließen") und
 *    wischt für lange Screenshots über den Bildschirm.
 *
 * 4. Liest auf ausdrücklichen Wunsch (Geste "Text auswählen") den sichtbaren Text der Fenster.
 *
 * Ereignisse werden nur für Fensterwechsel ausgewertet. Bildschirmtext wird nur gelesen,
 * wenn die Text-Auswahl ausgelöst wird, und nicht gespeichert.
 */
class FloatAccessibilityService : AccessibilityService() {

    companion object {
        val HIDE_PACKAGES = setOf(
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
        )

        /** Wischweg beim automatischen Scrollen, als Anteil der Bildschirmhöhe. */
        const val SWIPE_FRACTION = 0.4f

        @Volatile
        var instance: FloatAccessibilityService? = null
            private set

        /** Pause zwischen den zwei Übersicht-Aufrufen für "schnell zur letzten App". */
        private const val APP_SWITCH_DELAY_MS = 250L
    }

    private val handler = Handler(Looper.getMainLooper())

    /** Paketname der App, die zuletzt im Vordergrund war (ohne Tastatur, Systemoberfläche und diese App). */
    @Volatile
    var lastApp: String? = null
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        AppSettings.load(this)
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        handler.removeCallbacksAndMessages(null)
        // Ohne Bedienungshilfe hebt niemand mehr das Ausblenden auf: Button wieder zeigen.
        OverlayService.instance?.setHiddenByRule(false)
        return super.onUnbind(intent)
    }

    fun run(action: GestureAction) {
        when (action) {
            GestureAction.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            GestureAction.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            GestureAction.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            GestureAction.QUICK_SETTINGS -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            GestureAction.APP_SWITCH -> {
                // Zweimal kurz hintereinander Übersicht wechselt auf vielen Geräten zur letzten App.
                performGlobalAction(GLOBAL_ACTION_RECENTS)
                handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_RECENTS) }, APP_SWITCH_DELAY_MS)
            }
            // Alle anderen Aktionen führt der OverlayService selbst aus.
            else -> Unit
        }
    }

    /** Wischt von unten nach oben (der Inhalt scrollt nach unten). [onDone] erhält true, wenn die Geste durchlief. */
    fun scrollDown(screenWidth: Int, screenHeight: Int, onDone: (Boolean) -> Unit) {
        val x = screenWidth / 2f
        val path = Path().apply {
            moveTo(x, screenHeight * 0.72f)
            lineTo(x, screenHeight * (0.72f - SWIPE_FRACTION))
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 450))
            .build()
        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    onDone(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onDone(false)
                }
            },
            null,
        )
        if (!accepted) onDone(false)
    }

    /** true, wenn gerade ein Tastaturfenster sichtbar ist (für „Bei Tastatur ausblenden“). */
    fun keyboardOpen(): Boolean = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

    /**
     * Kleinstes Bild-/Text-Objekt (Typ, Bounds, Text) an einem Bildschirmpunkt, ohne das eigene Fenster.
     * null, wenn dort nichts erkannt wird. Für den Auswahl-Modus; nicht auf dem Hauptthread aufrufen,
     * eine hängende App lässt die Abfrage sekundenlang warten.
     */
    fun nodeAt(x: Int, y: Int): ScreenPickTarget? {
        var anyRoot = false
        for (w in windows) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            if (!Rect().also { w.getBoundsInScreen(it) }.contains(x, y)) continue
            val root = w.root ?: continue
            if (root.packageName?.toString() == packageName) continue
            anyRoot = true
            pickIn(root, x, y)?.let { return it }
            // Dialog im Vordergrund ohne Treffer: nicht den verdeckten Inhalt dahinter nehmen.
            if (w.isFocused) return null
        }
        if (anyRoot) return null
        val active = rootInActiveWindow?.takeIf { it.packageName?.toString() != packageName } ?: return null
        return pickIn(active, x, y)
    }

    private fun pickIn(root: AccessibilityNodeInfo, x: Int, y: Int): ScreenPickTarget? {
        val found = mutableListOf<ScreenPickTarget>()
        ScreenPickNodes.collect(root, x, y, found)
        return ScreenPickLogic.chooseTarget(found, x.toFloat(), y.toFloat())
    }

    /** Sichtbarer Text aller App-Fenster außer dem eigenen. Leer, wenn die Apps nichts hergeben. */
    fun readScreenText(): List<PickBox> {
        val out = mutableListOf<PickBox>()
        val roots = windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root }
            .filter { it.packageName?.toString() != packageName }
        if (roots.isNotEmpty()) {
            roots.forEach { ScreenText.collect(it, out) }
        } else {
            rootInActiveWindow?.takeIf { it.packageName?.toString() != packageName }
                ?.let { ScreenText.collect(it, out) }
        }
        return out
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return

        OverlayService.instance?.setHiddenByRule(AppSettings.autoHide && pkg in HIDE_PACKAGES)

        if (pkg != packageName &&
            pkg !in HIDE_PACKAGES &&
            pkg != "com.android.systemui" &&
            pkg != inputMethodPackage()
        ) {
            lastApp = pkg
        }
    }

    private fun inputMethodPackage(): String? {
        val id = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: return null
        return ComponentName.unflattenFromString(id)?.packageName
    }

    override fun onInterrupt() = Unit
}
