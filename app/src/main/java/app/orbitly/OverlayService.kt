package app.orbitly

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Reine Logik des Flow-Buttons (ohne Android, testbar). */
object FlowButtonLogic {
    /** Wisch-Mindestweg: der Regler wirkt voll, aber nie unter dem Touch-Slop. */
    fun swipeMin(touchSlopPx: Int, thresholdPx: Float): Float = maxOf(touchSlopPx.toFloat(), thresholdPx)

    /**
     * Versatz für weitere Fenster: das erste (index 0) bleibt an (x, y), jedes weitere
     * wird um index * stepPx nach rechts unten versetzt und in den Bildschirm geklemmt.
     */
    fun cascade(x: Int, y: Int, w: Int, h: Int, index: Int, stepPx: Int, screenW: Int, screenH: Int): Pair<Int, Int> {
        val off = max(0, index) * stepPx
        return (x + off).coerceIn(0, max(0, screenW - w)) to (y + off).coerceIn(0, max(0, screenH - h))
    }
}

/** Fenster-Container, der Zurück (Taste/Geste) abfängt. */
private class BackCatcher(context: android.content.Context, private val onBack: () -> Boolean) : FrameLayout(context) {
    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && onBack()) return true
            if (event.action == KeyEvent.ACTION_DOWN) return true
        }
        return super.dispatchKeyEvent(event)
    }
}

/**
 * Kategorie 1: Overlay.
 * Schwebender Button über allen Apps, schwebendes Hauptfenster mit Kopfzeile,
 * automatisches Ausblenden (gesteuert vom FloatAccessibilityService), Themes.
 */
class OverlayService : Service(), LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {

    companion object {
        const val ACTION_STOP = "app.orbitly.action.STOP"

        /** Per startService senden: Flow-/Fenster-Einstellungen sofort neu einlesen. */
        const val ACTION_REFRESH_FLOW = "app.orbitly.action.REFRESH_FLOW"
        private const val PREFS_FILE = "orbitly_prefs"
        private const val MAX_WINDOWS = 6
        private const val CHANNEL_ID = "overlay"
        private const val NOTIFICATION_ID = 1

        /** Text-Auswahl: so lange darf das Lesen über die Bedienungshilfe höchstens dauern. */
        private const val READ_SCREEN_LIMIT_MS = 3000L
        private const val READ_SCREEN_ATTEMPTS = 3
        private const val READ_SCREEN_PAUSE_MS = 250L
        private const val KEY_OCR_HINT_SHOWN = "textpicker_ocr_hint_shown"

        @Volatile
        var instance: OverlayService? = null
            private set
    }

    // --- Lifecycle-Besitzer, damit ComposeView außerhalb einer Activity funktioniert ---
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    private lateinit var wm: WindowManager

    private var buttonView: View? = null

    /** Ein offenes Hauptfenster samt eigenem Zustand (hinterstes zuerst, wie WindowFrame.registry). */
    private class Win(
        val frame: WindowFrame,
        val pane: WindowPaneR18,
    ) {
        var fullscreen by mutableStateOf(false)
        var insets by mutableStateOf(PaddingValues(0.dp))
    }

    private val windows = mutableListOf<Win>()
    private var buttonSizeDp by mutableStateOf(FlowDock.DEFAULT_SIZE_DP)
    private var buttonShape by mutableStateOf(FlowShape.CIRCLE)
    private var buttonSymbol by mutableStateOf(FlowSymbol.DOT)
    private var hiddenByKeyboard = false
    private var destroyed = false
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && (key.startsWith("flow_") || key.startsWith("win_") || key == "accent")) {
            handler.post { if (!destroyed) refreshFlowSettings() }
        }
    }
    private var hiddenByRule = false
    private var hiddenForCapture = false
    private var hiddenForRecording = false
    private var clipboardWatcher: ClipboardWatcher? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED

        AppSettings.load(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        createChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )

        if (!Settings.canDrawOverlays(this)) {
            overlayDenied()
            stopSelf()
            return
        }

        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        if (!addButton()) {
            stopSelf()
            return
        }
        ClipboardStore.init(this)
        clipboardWatcher = ClipboardWatcher(this, wm, handler).also { it.start() }
        getSharedPreferences(PREFS_FILE, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(prefsListener)
        instance = this
        OverlayBus.running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REFRESH_FLOW && buttonView != null) refreshFlowSettings()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        destroyed = true
        snapAnimator?.cancel()
        instance = null
        OverlayBus.running = false
        runCatching {
            getSharedPreferences(PREFS_FILE, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(prefsListener)
        }
        handler.removeCallbacksAndMessages(null)
        pendingTap = null
        runCatching { picker?.dismiss() }
        picker = null
        runCatching { screenPick?.close() }
        screenPick = null
        runCatching { RegionSelect.shutdown() }
        runCatching { OcrEngine.release() }
        runCatching { FlowMenu.dismiss() }
        clipboardWatcher?.stop()
        clipboardWatcher = null
        closeAllWindows()
        browser?.destroy()
        browser = null
        if (::wm.isInitialized) buttonView?.let { runCatching { wm.removeView(it) } }
        buttonView = null
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        store.clear()
        super.onDestroy()
    }

    /** Wird vom FloatAccessibilityService aufgerufen (Hauptthread). */
    fun setHiddenByRule(hidden: Boolean) {
        if (destroyed || hiddenByRule == hidden) return
        hiddenByRule = hidden
        applyVisibility()
    }

    private fun applyVisibility() {
        if (destroyed) return
        val v = if (hiddenByRule || hiddenForCapture || hiddenForRecording) View.GONE else View.VISIBLE
        if (v == View.GONE || hiddenByKeyboard) {
            runCatching { FlowMenu.dismiss() }
            // Der Button verliert mit dem Fenster auch den Finger: Auswahl sauber beenden statt hängen lassen.
            runCatching { screenPick?.cancel() }
        }
        buttonView?.visibility = if (v == View.GONE || hiddenByKeyboard) View.GONE else View.VISIBLE
        windows.toList().forEach { it.frame.visibility = v }
    }

    // --- Schwebender Button ---

    /** false, wenn das Fenster nicht angelegt werden konnte (z. B. Überlagerungs-Recht entzogen). */
    private fun addButton(): Boolean {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val dm = resources.displayMetrics
            val size = dp(FlowPrefs.sizeDp(this@OverlayService))
            if (FlowPrefs.remember(this@OverlayService)) {
                val left = FlowPrefs.posLeft(this@OverlayService)
                x = if (FlowPrefs.dock(this@OverlayService)) {
                    if (left) 0 else max(0, dm.widthPixels - size)
                } else {
                    FlowDock.clampX(FlowPrefs.posX(this@OverlayService, 0), size, dm.widthPixels)
                }
                y = FlowDock.clampY(FlowPrefs.posY(this@OverlayService, dp(240)), size, dm.heightPixels)
            } else {
                x = 0
                y = dp(240)
            }
        }

        buttonSizeDp = FlowPrefs.sizeDp(this)
        buttonShape = FlowPrefs.shape(this)
        buttonSymbol = FlowPrefs.symbol(this)
        val view = ComposeView(this).apply {
            attachOwners(this)
            setContent { FloatTheme { FloatingButtonVisual(buttonSizeDp, buttonShape, buttonSymbol) } }
        }

        attachButtonTouch(view, params)
        // TalkBack: Beschreibung und Klickaktion (Touch läuft über den Touch-Listener, performClick nur für Bedienungshilfen).
        view.contentDescription = "Orbitly Flow-Button"
        view.setOnClickListener { handleTap() }

        try {
            wm.addView(view, params)
        } catch (e: WindowManager.BadTokenException) {
            overlayDenied()
            return false
        } catch (e: SecurityException) {
            overlayDenied()
            return false
        } catch (e: RuntimeException) {
            overlayDenied()
            return false
        }
        buttonView = view
        lastScreenSize = realScreenSize()
        view.alpha = FlowDock.alphaFor(false, FlowPrefs.alpha(this), FlowPrefs.idleAlpha(this))
        applyVisibility()
        scheduleIdle()
        handler.post(keyboardRunnable)
        return true
    }

    /** Überlagerung nicht möglich: Hinweis und Dienst sauber beenden. */
    private fun overlayDenied() {
        Toast.makeText(
            this,
            "Der schwebende Button kann nicht angezeigt werden. Bitte \"Über anderen Apps einblenden\" erlauben.",
            Toast.LENGTH_LONG,
        ).show()
    }

    /** Rotation/Größenänderung: Button neu begrenzen und andocken, Fenster in den Bildschirm holen. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (destroyed || !::wm.isInitialized) return
        runCatching { FlowMenu.dismiss() }
        handler.post {
            if (destroyed) return@post
            refitAfterConfigChange()
            cancelSelectionAfterRotation()
        }
    }

    private var lastScreenSize: Pair<Int, Int>? = null

    /** Nach dem Drehen passen gemerkte Punkte und Rahmen nicht mehr. Andere Änderungen (z. B. dunkles Design) stören nicht. */
    private fun cancelSelectionAfterRotation() {
        val size = realScreenSize()
        if (size == lastScreenSize) return
        lastScreenSize = size
        runCatching { screenPick?.cancel() }
        runCatching { RegionSelect.onScreenChanged() }
        runCatching { picker?.dismiss() }
        picker = null
    }

    private fun refitAfterConfigChange() {
        val dm = resources.displayMetrics
        val v = buttonView
        val params = v?.layoutParams as? WindowManager.LayoutParams
        if (v != null && params != null) {
            val size = if (v.width > 0) v.width else dp(buttonSizeDp)
            val h = if (v.height > 0) v.height else size
            params.x = if (FlowPrefs.dock(this)) FlowDock.dockX(params.x, size, dm.widthPixels)
            else FlowDock.clampX(params.x, size, dm.widthPixels)
            params.y = FlowDock.clampY(params.y, h, dm.heightPixels)
            runCatching { wm.updateViewLayout(v, params) }
        }
        windows.toList().forEach { it.frame.refit() }
    }

    /** „Bei Tastatur ausblenden“: prüft regelmäßig, ob ein Tastaturfenster offen ist (Bedienungshilfe nötig). */
    private val keyboardRunnable = object : Runnable {
        override fun run() {
            if (destroyed) return
            val open = FlowPrefs.hideOnKeyboard(this@OverlayService) &&
                FloatAccessibilityService.instance?.keyboardOpen() == true
            val hide = !FlowDock.visible(true, open)
            if (hide != hiddenByKeyboard) {
                hiddenByKeyboard = hide
                applyVisibility()
            }
            handler.postDelayed(this, 600)
        }
    }

    /** Kurzes Vibrieren bei Berührung (Einstellung „Vibration“). */
    @Suppress("DEPRECATION")
    private fun vibrateButton() {
        if (!GestureHaptics.shouldVibrate(HapticEvent.ARMED, FlowPrefs.vibrate(this), AppSettings.swipeHaptic)) return
        val ms = FlowPrefs.vibrateMs(this).toLong()
        runCatching {
            val vib = getSystemService(Vibrator::class.java) ?: return
            vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    /** Kurzer Tick, wenn ein Wischen erkannt ist. */
    private fun vibrateSwipeTick() {
        if (!GestureHaptics.shouldVibrate(HapticEvent.SWIPE_RECOGNIZED, FlowPrefs.vibrate(this), AppSettings.swipeHaptic)) return
        runCatching {
            val vib = getSystemService(Vibrator::class.java) ?: return
            vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        }
    }

    /** Liest Flow- und Fenster-Einstellungen neu ein und wendet sie ohne Neustart an. */
    fun refreshFlowSettings() {
        val v = buttonView
        if (v != null) {
            buttonSizeDp = FlowPrefs.sizeDp(this)
            buttonShape = FlowPrefs.shape(this)
            buttonSymbol = FlowPrefs.symbol(this)
            val params = v.layoutParams as? WindowManager.LayoutParams
            if (params != null) {
                val dm = resources.displayMetrics
                val size = dp(buttonSizeDp)
                params.x = if (FlowPrefs.dock(this)) FlowDock.dockX(params.x, size, dm.widthPixels)
                else FlowDock.clampX(params.x, size, dm.widthPixels)
                params.y = FlowDock.clampY(params.y, size, dm.heightPixels)
                runCatching { wm.updateViewLayout(v, params) }
            }
            if (screenPick?.isActive != true) {
                v.alpha = FlowDock.alphaFor(false, FlowPrefs.alpha(this), FlowPrefs.idleAlpha(this))
                scheduleIdle()
            }
        }
        val alpha = WindowPrefs.alpha(this)
        val dock = WindowPrefs.dock(this)
        val titleBar = WindowPrefs.titleBar(this)
        windows.forEach {
            it.frame.windowAlpha = alpha
            it.frame.dockingEnabled = dock
            it.frame.titleBarVisible = titleBar
        }
        WindowFrame.refreshBubbles()
    }

    // --- Leerlauf: Transparenz / teilweise ausblenden am Rand ---

    private val idleRunnable = Runnable {
        // Bei offenem Flow-Menü nicht ausblenden, später erneut prüfen.
        if (FlowDock.mayGoIdle(FlowMenu.isShown())) applyIdle(true) else scheduleIdle()
    }

    private fun scheduleIdle() {
        handler.removeCallbacks(idleRunnable)
        handler.postDelayed(idleRunnable, FlowPrefs.idleDelayMs(this).toLong())
    }

    private fun applyIdle(idle: Boolean) {
        val v = buttonView ?: return
        val params = v.layoutParams as? WindowManager.LayoutParams ?: return
        val dm = resources.displayMetrics
        v.alpha = FlowDock.alphaFor(idle, FlowPrefs.alpha(this), FlowPrefs.idleAlpha(this))
        if (FlowPrefs.dock(this)) {
            val left = FlowDock.isLeft(params.x, v.width, dm.widthPixels)
            params.x = if (idle) {
                FlowDock.idleX(left, v.width, dm.widthPixels, FlowPrefs.idleHide(this))
            } else {
                FlowDock.dockX(params.x, v.width, dm.widthPixels)
            }
            runCatching { wm.updateViewLayout(v, params) }
        }
    }

    private enum class TouchState { PENDING, ARMED, SWIPING, MOVING, PICKING, IGNORED }

    // --- Auswahl-Modus (sofort ziehen) ---

    private var screenPick: ScreenPickController? = null

    private val screenPickHost = object : ScreenPickHost {
        override fun setButtonHidden(hidden: Boolean) {
            if (destroyed) return
            if (hidden) {
                buttonView?.alpha = 0f
            } else {
                applyIdle(false)
                scheduleIdle()
            }
        }
        override fun hideForCapture(hide: Boolean) = setHiddenForCapture(hide)
        override fun realScreenSize() = this@OverlayService.realScreenSize()
        override fun captureOrExplain(boundsMatter: Boolean, resume: () -> Unit) =
            this@OverlayService.captureOrExplain(boundsMatter, resume)
        override fun vibrateRegionReady() = vibrateButton()
    }

    private fun startScreenPick(x: Float, y: Float): Boolean {
        val c = screenPick ?: ScreenPickController(this, wm, handler, screenPickHost).also { screenPick = it }
        return c.begin(x, y)
    }

    /**
     * Gestenerkennung am Button über Bildschirmkoordinaten (kein Ruckeln beim Verschieben):
     * - kurz tippen: Tippen
     * - halten ohne Bewegung, dann loslassen: Lange drücken
     * - halten (Vibration), dann ziehen: Button verschieben; Loslassen ohne Bewegung: Lange drücken
     * - sofort wischen: Wischen in die jeweilige Richtung
     */
    private fun attachButtonTouch(view: View, params: WindowManager.LayoutParams) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var state = TouchState.PENDING
        var startRawX = 0f
        var startRawY = 0f
        var startX = 0
        var startY = 0
        var fingerId = 0
        val stroke = ArrayList<HwPoint>()

        val arm = Runnable {
            vibrateButton()
            // Auch bei Lange drücken = Flow-Menü bleibt der Button verschiebbar:
            // Ziehen verschiebt, Loslassen ohne Bewegung öffnet das Menü (runGesture bei ARMED).
            state = TouchState.ARMED
        }

        view.setOnTouchListener { v, e ->
            // Immer dem Finger folgen, der die Geste begonnen hat (rawX/rawY gälte nur für den ersten im Ereignis).
            if (e.actionMasked == MotionEvent.ACTION_DOWN) fingerId = e.getPointerId(0)
            val finger = e.findPointerIndex(fingerId).coerceAtLeast(0)
            val rawX = e.getRawX(finger)
            val rawY = e.getRawY(finger)
            val dx = rawX - startRawX
            val dy = rawY - startRawY
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    handler.removeCallbacks(arm)
                    handler.removeCallbacks(idleRunnable)
                    snapAnimator?.cancel()
                    applyIdle(false)
                    startRawX = rawX
                    startRawY = rawY
                    startX = params.x
                    startY = params.y
                    stroke.clear()
                    stroke.add(HwPoint(rawX, rawY))
                    state = TouchState.PENDING
                    handler.postDelayed(arm, AppSettings.longPressTimeoutMs())
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    // Zweiter Finger: Geste verwerfen (kein Tippen/Wischen/Halten aus Versehen). Verschieben läuft weiter.
                    handler.removeCallbacks(arm)
                    if (state != TouchState.MOVING && state != TouchState.PICKING) state = TouchState.IGNORED
                    true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    // Der führende Finger geht zuerst: Geste hier beenden, der andere übernimmt nicht.
                    if (e.getPointerId(e.actionIndex) == fingerId) {
                        val ended = state
                        state = TouchState.IGNORED
                        if (ended == TouchState.PICKING) screenPick?.release(rawX, rawY)
                        if (ended == TouchState.MOVING) snapToEdge(v, params)
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val moved = hypot(dx, dy) > slop
                    if (state == TouchState.PENDING || state == TouchState.SWIPING) stroke.add(HwPoint(rawX, rawY))
                    when (state) {
                        TouchState.PENDING -> if (hypot(dx, dy) >= GestureTuning.effectiveSwipePx(slop, AppSettings.swipeSensitivity)) {
                            handler.removeCallbacks(arm)
                            // Sofort ziehen: Auswahl-Modus, wenn die Richtung keine belegte Wischgeste hat.
                            val dir = Gesture.swipe(dx, dy, AppSettings.flowEightDirections)
                            val pick = ScreenPickLogic.shouldStart(
                                enabled = AppSettings.screenPickEnabled,
                                handwritingEnabled = AppSettings.handwritingEnabled,
                                swipeDirectionAssigned = AppSettings.actionFor(dir) != GestureAction.NONE,
                            )
                            if (pick && startScreenPick(rawX, rawY)) {
                                state = TouchState.PICKING
                            } else {
                                state = TouchState.SWIPING
                                vibrateSwipeTick()
                            }
                        }
                        TouchState.PICKING -> screenPick?.move(rawX, rawY)
                        TouchState.ARMED -> if (moved) state = TouchState.MOVING
                        TouchState.MOVING -> {
                            params.x = startX + dx.toInt()
                            params.y = startY + dy.toInt()
                            runCatching { wm.updateViewLayout(v, params) }
                        }
                        TouchState.SWIPING, TouchState.IGNORED -> Unit
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(arm)
                    scheduleIdle()
                    when (state) {
                        TouchState.PENDING -> handleTap()
                        TouchState.ARMED -> {
                            flushPendingTap()
                            runGesture(Gesture.LONG_PRESS)
                        }
                        TouchState.SWIPING -> {
                            stroke.add(HwPoint(rawX, rawY))
                            // Handschrift zuerst (nur belegte Zeichen, nur nicht-gerade Spuren); sonst normales Wischen.
                            val hw = if (AppSettings.handwritingEnabled) {
                                HandwritingLogic.match(stroke, AppSettings.handwritingGlyphs(), AppSettings::handwritingAction)
                            } else null
                            if (hw != null) {
                                flushPendingTap()
                                perform(hw.second)
                                return@setOnTouchListener true
                            }
                            // Kurzes Zucken ohne echte Wischstrecke zählt als Tippen.
                            val swipe = GestureTuning.classifyRelease(
                                dx, dy, slop, AppSettings.swipeSensitivity, AppSettings.flowEightDirections,
                            )
                            if (swipe != null) {
                                flushPendingTap()
                                runGesture(swipe)
                            } else {
                                handleTap()
                            }
                        }
                        TouchState.MOVING -> snapToEdge(v, params)
                        TouchState.PICKING -> screenPick?.release(rawX, rawY)
                        TouchState.IGNORED -> Unit
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(arm)
                    scheduleIdle()
                    if (state == TouchState.MOVING) snapToEdge(v, params)
                    if (state == TouchState.PICKING) screenPick?.cancel()
                    state = TouchState.IGNORED
                    true
                }
                else -> false
            }
        }
    }

    private var pendingTap: Runnable? = null
    private var pendingTapTime = 0L

    /**
     * Tippen: Ist Doppeltippen belegt, wird das Tippen um das Doppeltipp-Zeitfenster verzögert.
     * Ein zweiter Tipp in dieser Zeit löst Doppeltippen aus, sonst läuft Tippen.
     * Die Belegung wird bei jedem Tippen neu gelesen (Einstellung ohne Neustart).
     */
    private fun handleTap() {
        if (AppSettings.actionFor(Gesture.DOUBLE_TAP) == GestureAction.NONE) {
            flushPendingTap()
            runGesture(Gesture.TAP)
            return
        }
        val now = android.os.SystemClock.uptimeMillis()
        val pending = pendingTap
        if (pending != null && now - pendingTapTime <= AppSettings.doubleTapTimeoutMs()) {
            handler.removeCallbacks(pending)
            pendingTap = null
            runGesture(Gesture.DOUBLE_TAP)
        } else {
            flushPendingTap()
            val r = object : Runnable {
                override fun run() {
                    if (pendingTap === this) pendingTap = null
                    runGesture(Gesture.TAP)
                }
            }
            pendingTap = r
            pendingTapTime = now
            handler.postDelayed(r, AppSettings.doubleTapTimeoutMs())
        }
    }

    /** Wartendes Tippen sofort ausführen (z. B. weil eine andere Geste folgt). */
    private fun flushPendingTap() {
        val p = pendingTap ?: return
        handler.removeCallbacks(p)
        pendingTap = null
        runGesture(Gesture.TAP)
    }

    /** Öffnet das Flow-Menü am Mittelpunkt des Buttons. */
    private fun openFlowMenu() {
        val v = buttonView ?: return
        val p = v.layoutParams as? WindowManager.LayoutParams ?: return
        FlowMenu.show(this, p.x + v.width / 2, p.y + v.height / 2)
    }

    private fun runGesture(gesture: Gesture) = perform(AppSettings.actionFor(gesture))

    internal fun perform(action: GestureAction) {
        if (action.needsAccessibility) {
            val a11y = FloatAccessibilityService.instance
            if (a11y == null) {
                Toast.makeText(
                    this,
                    "Dafür die Bedienungshilfe von Orbitly einschalten (Einstellungen, Berechtigungen).",
                    Toast.LENGTH_LONG,
                ).show()
            } else {
                a11y.run(action)
            }
            return
        }
        when (action) {
            GestureAction.TOGGLE_WINDOW -> toggleWindow()
            GestureAction.NEW_WINDOW -> openNewWindow()
            GestureAction.NEXT_WINDOW -> focusNextWindow()
            GestureAction.CLOSE_ALL_WINDOWS -> closeAllWindows()
            GestureAction.SCREENSHOT_FULL -> takeScreenshot(crop = false)
            GestureAction.SCREENSHOT_CROP -> takeScreenshot(crop = true)
            GestureAction.SCREENSHOT_LONG -> takeLongScreenshot()
            GestureAction.RECORD_TOGGLE -> toggleRecording()
            GestureAction.VOICE_INPUT -> startVoiceInput()
            GestureAction.CLOSE_THIS_APP -> closeThisApp()
            GestureAction.CLOSE_OTHER_APPS -> closeOtherApps()
            GestureAction.OPEN_CLIPBOARD -> startActivity(
                Intent(this, ClipboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            GestureAction.TEXT_PICKER -> startTextPicker()
            GestureAction.FLOATING_PLAYER -> {
                if (!FloatingPlayer.toggleLast(context = this)) {
                    Toast.makeText(
                        this,
                        "Noch nichts gespielt bzw. Overlay-Berechtigung fehlt",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            GestureAction.BURST_SCREENSHOT -> {
                if (captureOrExplain { perform(action) } != null && !BurstScreenshot.start(
                        context = this,
                        count = RecordingSettings.burstCount,
                        intervalMs = RecordingSettings.burstIntervalMs,
                    )
                ) {
                    Toast.makeText(
                        this,
                        "Es läuft schon eine Serie. Bitte warten, bis sie fertig ist.",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            GestureAction.OPEN_VIDEO_PLAYER,
            GestureAction.OPEN_FILE_MANAGER,
            GestureAction.OPEN_GALLERY,
            GestureAction.OPEN_MUSIC_PLAYER -> {
                val target = AppLaunchLogic.targetFor(action = action)
                if (target != null && !AppLaunch.open(context = this, target = target)) {
                    Toast.makeText(this, AppLaunchLogic.failureMessage(target = target), Toast.LENGTH_SHORT).show()
                }
            }
            GestureAction.OPEN_PRIVATE -> PrivateHome.open(this)
            GestureAction.FLOW_MENU -> openFlowMenu()
            else -> Unit
        }
    }

    /**
     * Blendet Button und Fenster kurz aus, damit sie nicht im Bild landen, und holt dann das
     * neueste Bild vom CaptureService. Das Ausblenden löst ein neues Bild aus.
     */
    private fun takeScreenshot(crop: Boolean) {
        val capture = captureOrExplain { takeScreenshot(crop) } ?: return
        ScreenshotStore.watermarkPackage = FloatAccessibilityService.instance?.lastApp
        hiddenForCapture = true
        applyVisibility()
        handler.postDelayed({
            val bitmap = runCatching { capture.grab() }.getOrNull()
            hiddenForCapture = false
            applyVisibility()
            if (bitmap == null) {
                Toast.makeText(this, "Noch kein Bild verfügbar, bitte nochmal versuchen", Toast.LENGTH_SHORT).show()
                return@postDelayed
            }
            if (crop || AppSettings.confirmScreenshot) {
                CropOverlay(this, wm, bitmap).show()
            } else {
                ScreenshotStore.saveAsync(this, bitmap, recycle = true) { uri ->
                    Toast.makeText(
                        this,
                        if (uri != null) "Screenshot gespeichert in Bilder/Orbitly" else ScreenshotStore.SAVE_FAILED,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }, 300)
    }

    private val pickerHost = object : PickerHost {
        override fun captureReady() = CaptureService.instance?.isRecording == false
        override fun grab(): Bitmap? = CaptureService.instance?.grab()
        override fun hideButton(hide: Boolean) = setHiddenForCapture(hide)
        override fun requestCapture(resume: () -> Unit) {
            captureOrExplain(boundsMatter = true, resume = resume)
        }
        override fun ocrWholeScreen() = ocrTextPicker()
    }

    private var picker: TextPickerOverlay? = null

    /**
     * Liest den Text über die Bedienungshilfe. Fehlt sie, findet sie nichts oder antwortet die App nicht rechtzeitig,
     * wird per Texterkennung gelesen.
     */
    private fun startTextPicker() {
        val a11y = FloatAccessibilityService.instance
        if (a11y == null) {
            ocrTextPicker(withoutAccessibility = true)
            return
        }
        if (readingScreen) return
        readingScreen = true
        val done = AtomicBoolean(false)
        // Genau einmal weiter: mit dem Ergebnis oder nach Ablauf der Zeit. Eine späte Antwort zählt nicht mehr.
        fun proceed(boxes: List<PickBox>) {
            if (!done.compareAndSet(false, true)) return
            readingScreen = false
            if (destroyed) return
            if (boxes.isEmpty()) ocrTextPicker() else openPicker(boxes)
        }
        handler.postDelayed({ proceed(emptyList()) }, READ_SCREEN_LIMIT_MS)
        // Nicht auf dem Hauptthread: Eine App, die nicht antwortet, würde sonst den Button blockieren.
        Thread {
            val boxes = ScreenPickLogic.readUntilFound(
                attempts = READ_SCREEN_ATTEMPTS,
                stopped = { done.get() },
                pause = { Thread.sleep(READ_SCREEN_PAUSE_MS) },
                read = { runCatching { a11y.readScreenText() }.getOrDefault(emptyList()) },
            )
            handler.post { proceed(boxes) }
        }.start()
    }

    private var readingScreen = false

    private fun openPicker(boxes: List<PickBox>) {
        if (boxes.isEmpty()) {
            Toast.makeText(this, "Kein Text gefunden", Toast.LENGTH_SHORT).show()
            return
        }
        picker?.dismiss()
        picker = TextPickerOverlay(this, wm, boxes, pickerHost).also { it.show() }
    }

    /** Texterkennung auf einem Bildschirmfoto. Braucht die Bildschirmaufnahme-Erlaubnis. */
    private fun ocrTextPicker(withoutAccessibility: Boolean = false) {
        val capture = captureOrExplain { ocrTextPicker(withoutAccessibility) } ?: return
        // Eine noch offene Auswahl läge sonst mit im Bild.
        picker?.dismiss()
        hiddenForCapture = true
        applyVisibility()
        handler.postDelayed({
            val bitmap = runCatching { capture.grab() }.getOrNull()
            hiddenForCapture = false
            applyVisibility()
            if (bitmap == null) {
                Toast.makeText(this, "Noch kein Bild verfügbar, bitte nochmal versuchen", Toast.LENGTH_SHORT).show()
                return@postDelayed
            }
            // Fenster = ganzer Bildschirm (Overlay mit FLAG_LAYOUT_NO_LIMITS): echte Größe statt displayMetrics
            val (winW, winH) = realScreenSize()
            // Bildpunkte → Bildschirmpunkte, deshalb Bildschirm durch Bild.
            ScreenText.recognize(bitmap, OcrGeometry.scale(winW, bitmap.width), OcrGeometry.scale(winH, bitmap.height)) {
                bitmap.recycle()
                if (destroyed) return@recognize
                openPicker(it)
                // Erst jetzt, sonst stünde der Hinweis mit im Bildschirmfoto.
                if (withoutAccessibility && it.isNotEmpty()) hintOcrOnce()
            }
        }, 300)
    }

    /** Einmaliger Hinweis, dass die Text-Auswahl mit Bedienungshilfe genauer ist. */
    private fun hintOcrOnce() {
        val prefs = getSharedPreferences(PREFS_FILE, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_OCR_HINT_SHOWN, false)) return
        prefs.edit().putBoolean(KEY_OCR_HINT_SHOWN, true).apply()
        Toast.makeText(
            this,
            "Text aus dem Bild erkannt. Genauer geht es mit der Bedienungshilfe von Orbitly (Einstellungen, Berechtigungen).",
            Toast.LENGTH_LONG,
        ).show()
    }

    private fun realScreenSize(): Pair<Int, Int> = ScreenPickWindow.screenSize(wm)

    /** Fragt nach der Erlaubnis; [resume] läuft danach von selbst, sobald das erste Bild da ist. */
    private fun requestCapturePermission(boundsMatter: Boolean = false, resume: (() -> Unit)? = null) {
        val id = ScreenPickResume.remember(
            context = this,
            screen = if (boundsMatter) realScreenSize() else null,
            action = resume,
        )
        startActivity(
            Intent(this, CaptureRequestActivity::class.java)
                .putExtra(CaptureRequestActivity.EXTRA_RESUME_ID, id)
                // Eigene Aufgabe: Sonst käme ein offenes Orbitly-Fenster mit nach vorn und stünde danach im Bild.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
        )
    }

    /**
     * Aufnahme-Dienst für ein Bildschirmfoto; fehlt er oder läuft eine Videoaufnahme, kommt ein Hinweis und null.
     * Fehlt nur die Erlaubnis, wird [resume] gemerkt und nach dem Erlauben ausgeführt. [boundsMatter]: Die Aktion
     * gehört zu einer Stelle auf dem Bildschirm und verfällt, wenn inzwischen gedreht wurde.
     */
    internal fun captureOrExplain(boundsMatter: Boolean = false, resume: (() -> Unit)? = null): CaptureService? {
        val capture = CaptureService.instance
        if (capture == null) {
            requestCapturePermission(boundsMatter, resume)
            return null
        }
        if (capture.isRecording) {
            Toast.makeText(
                this,
                "Während einer Bildschirmaufnahme sind keine Screenshots möglich. Bitte erst die Aufnahme beenden.",
                Toast.LENGTH_LONG,
            ).show()
            return null
        }
        return capture
    }

    /** Button und Fenster für ein Bildschirmfoto aus- und wieder einblenden. */
    internal fun setHiddenForCapture(hidden: Boolean) {
        hiddenForCapture = hidden
        applyVisibility()
    }

    /** Scrollt automatisch durch die aktuelle Seite und setzt die Bilder zusammen. Braucht die Bedienungshilfe. */
    private fun takeLongScreenshot() {
        val a11y = FloatAccessibilityService.instance
        if (a11y == null) {
            Toast.makeText(this, "Für lange Screenshots die Bedienungshilfe von Orbitly einschalten (Einstellungen, Berechtigungen).", Toast.LENGTH_LONG).show()
            return
        }
        // Erst nach der Prüfung oben: sonst fragt Android umsonst nach der Aufnahme-Erlaubnis.
        val capture = captureOrExplain { takeLongScreenshot() } ?: return
        ScreenshotStore.watermarkPackage = a11y.lastApp
        val shot = LongScreenshot(
            context = this,
            capture = capture,
            a11y = a11y,
            isAlive = { !destroyed },
            onCaptured = { setHiddenForCapture(false) },
        )
        setHiddenForCapture(true)
        try {
            shot.start()
        } catch (e: RuntimeException) {
            setHiddenForCapture(false)
            Toast.makeText(this, LongShotText.nothing(LongShotEnd.FAILED), Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleRecording() {
        val capture = CaptureService.instance
        if (capture == null) {
            requestCapturePermission { toggleRecording() }
            return
        }
        if (capture.isRecording) {
            capture.stopRecording()
            return
        }
        if (!AppSettings.hideDuringRecording) {
            startRecordingSoon(capture)
            return
        }
        setHiddenForRecording(true)
        // Der Button ist gleich weg: vorher sagen, wo gestoppt wird. Der Hinweis verschwindet vor dem ersten Bild.
        CaptureBarOverlay(this).showFor(
            text = RecordingLogic.startHint(CaptureService.notificationsVisible(this)),
            durationMs = 2500,
            onGone = { startRecordingSoon(capture) },
        )
    }

    /** Kurz warten, bis Button und Hinweis vom Bildschirm sind. */
    private fun startRecordingSoon(capture: CaptureService) {
        handler.postDelayed({
            if (!destroyed && !capture.startRecording()) {
                setHiddenForRecording(false)
                Toast.makeText(this, "Aufnahme konnte nicht gestartet werden", Toast.LENGTH_SHORT).show()
            }
        }, 300)
    }

    /** Wird auch vom CaptureService aufgerufen, wenn eine Aufnahme endet. */
    fun setHiddenForRecording(hidden: Boolean) {
        hiddenForRecording = hidden
        applyVisibility()
    }

    fun showText(text: String, title: String) {
        TextResultOverlay(this, wm, title, text).show()
    }

    private fun startVoiceInput() {
        startActivity(Intent(this, VoiceInputActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun closeThisApp() {
        val pkg = FloatAccessibilityService.instance?.lastApp
        if (pkg == null) {
            Toast.makeText(this, "Die aktuelle App ist unbekannt (Bedienungshilfe aktiv?)", Toast.LENGTH_LONG).show()
            return
        }
        runWithShizuku { ShizukuBridge.closeApp(this, pkg) }
    }

    private fun closeOtherApps() {
        val keep = FloatAccessibilityService.instance?.lastApp
        runWithShizuku { ShizukuBridge.closeOthers(this, keep) }
    }

    private fun runWithShizuku(block: () -> String) {
        if (!ShizukuBridge.hasPermission()) {
            Toast.makeText(
                this,
                "Shizuku läuft nicht oder der Zugriff ist nicht erlaubt (in der App prüfen)",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        Thread {
            val message = block()
            handler.post { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
        }.start()
    }

    private var snapAnimator: android.animation.ValueAnimator? = null

    private fun snapToEdge(v: View, params: WindowManager.LayoutParams) {
        val dm = resources.displayMetrics
        val dock = FlowPrefs.dock(this)
        val left = FlowDock.isLeft(params.x, v.width, dm.widthPixels)
        val toX = if (dock) FlowDock.dockX(params.x, v.width, dm.widthPixels)
        else FlowDock.clampX(params.x, v.width, dm.widthPixels)
        val toY = FlowDock.clampY(params.y, v.height, dm.heightPixels)
        if (FlowPrefs.remember(this)) FlowPrefs.savePos(this, left, toX, toY)
        val fromX = params.x
        val fromY = params.y
        snapAnimator?.cancel()
        if (fromX == toX && fromY == toY) {
            runCatching { wm.updateViewLayout(v, params) }
            return
        }
        // Weiches Andocken wie bei fooView; Endposition steht schon fest.
        snapAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 160
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                params.x = FlowDock.snapStep(fromX, toX, t)
                params.y = FlowDock.snapStep(fromY, toY, t)
                if (!destroyed) runCatching { wm.updateViewLayout(v, params) }
            }
            start()
        }
    }

    // --- Hauptfenster (mehrere gleichzeitig) ---

    /** Anzahl offener Hauptfenster. */
    val windowCount: Int get() = windows.size

    /** Ohne Fenster: eines öffnen. Sonst alle schließen (bisheriges Verhalten der Geste). */
    private fun toggleWindow() {
        if (windows.isEmpty()) addWindow() else closeAllWindows()
    }

    private var browser: BrowserController? = null

    /** Öffnet ein weiteres Hauptfenster (höchstens MAX_WINDOWS) und bringt es nach vorn. */
    fun openNewWindow() {
        if (destroyed || !::wm.isInitialized) return
        if (windows.size >= MAX_WINDOWS) {
            Toast.makeText(this, "Es sind höchstens $MAX_WINDOWS Fenster möglich", Toast.LENGTH_SHORT).show()
            return
        }
        addWindow()
    }

    /** Das Fenster nach dem aktuell vordersten nach vorn holen (Fenster-Wechsel). */
    fun focusNextWindow() {
        if (windows.size < 2) return
        focusWindow(windows.first().frame)
    }

    /** Ein Fenster nach vorn holen; ein minimiertes wird wiederhergestellt. */
    fun focusWindow(frame: WindowFrame) {
        val win = windows.firstOrNull { it.frame === frame } ?: return
        if (frame.minimized) frame.restore()
        frame.takeFocus()
        if (windows.lastOrNull() === win) return
        // Nicht mitten in einer Geste umhängen.
        handler.post {
            if (destroyed || win !in windows) return@post
            runCatching { frame.raiseToFront() }
            windows.remove(win)
            windows.add(win)
        }
    }

    /** Verteilt den Browser auf die Fenster; lebt so lange wie [browser]. */
    private var browserShare: WindowBrowserShareR18? = null

    /** Wechselt der Privat-Modus, dürfen die Kugeln nichts vom vorigen Inhalt zeigen. */
    private val bubblePrivacyListener: (Boolean) -> Unit = { handler.post { if (!destroyed) refreshBubbleContent() } }

    /** Kürzel und Vorlesetext aller Kugeln neu bestimmen. */
    private fun refreshBubbleContent() {
        val share = browserShare ?: return
        val open = windows.toList()
        val labels = WindowBubbleLogicR18.labels(
            open.map { w ->
                w.pane.number to WindowBubbleLogicR18.base(w.pane.onBrowser, share.host(w.pane), share.secret(w.pane))
            },
        )
        open.forEachIndexed { i, w ->
            val pane = w.pane
            w.frame.setBubbleContent(
                labels[i],
                WindowBubbleLogicR18.description(pane.number, pane.onBrowser, share.title(pane), share.secret(pane)),
            )
        }
    }

    private fun fullscreenInsets(): PaddingValues {
        val (w, h) = realScreenSize()
        val a = ScreenPickWindow.safeArea(this, wm)
        val d = resources.displayMetrics.density
        fun pad(px: Int) = (max(0, px) / d).dp
        return PaddingValues.Absolute(pad(a.left), pad(a.top), pad(w - a.right), pad(h - a.bottom))
    }

    /** Lage des Flow-Buttons: Gesten daran nehmen dem Fenster die Tastatur nicht weg. */
    private fun buttonArea(): IntArray? {
        val v = buttonView ?: return null
        val p = v.layoutParams as? WindowManager.LayoutParams ?: return null
        return intArrayOf(p.x, p.y, p.x + v.width, p.y + v.height)
    }

    private fun addWindow() {
        val area = ScreenPickWindow.safeArea(this, wm)
        val w = min((area.width * 0.9f).toInt(), dp(420))
        val h = (area.height * 0.6f).toInt()
        val params = WindowManager.LayoutParams(
            w,
            h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            x = area.left + (area.width - w) / 2
            y = min(max(area.top, dp(120)), area.bottom - h)
        }

        val frame = WindowFrame(
            context = this,
            params = params,
            wm = wm,
            headerPx = dp(48),
            cornerPx = dp(48),
            minWidthPx = dp(240),
            minHeightPx = dp(200),
            dockThresholdPx = WindowPrefs.dockThresholdPx(this),
            windowType = WindowPrefs.TYPE_MAIN,
        )
        frame.titleBarVisible = WindowPrefs.titleBar(this)
        frame.applySavedBounds()
        // Erst die gemerkte Lage, dann ab dem 2. Fenster der Versatz (nicht übereinander).
        if (windows.isNotEmpty()) {
            val (cx, cy) = FlowButtonLogic.cascade(
                params.x - area.left, params.y - area.top, params.width, params.height,
                windows.size, dp(28), area.width, area.height,
            )
            params.x = area.left + cx
            params.y = area.top + cy
        }
        frame.windowAlpha = WindowPrefs.alpha(this)
        frame.dockingEnabled = WindowPrefs.dock(this)
        frame.keepFocusArea = { buttonArea() }
        attachOwners(frame)

        val browserController = browser ?: BrowserController(this).also { browser = it }
        val share = browserShare ?: WindowBrowserShareR18(browserController).also { browserShare = it }
        browserController.resume()

        val number = (1..MAX_WINDOWS).firstOrNull { n -> windows.none { it.pane.number == n } } ?: (windows.size + 1)
        val pane = WindowPaneR18(number, OverlayBus.windowTab)
        val win = Win(frame, pane)
        frame.onRefit = { win.insets = fullscreenInsets() }
        frame.onMinimizedChanged = { small ->
            refreshBubbleContent()
            if (!small) focusWindow(frame)
        }

        val compose = ComposeView(this).apply {
            attachOwners(this)
            setContent {
                FloatTheme {
                    MainWindowContent(
                        fullscreen = win.fullscreen,
                        insets = win.insets,
                        browser = browserController,
                        reiter = pane.reiter,
                        onReiter = { share.selectReiter(pane, it) },
                        browserHere = share.shows(pane),
                        hasOwnPage = share.hasOwnPage(pane),
                        onTakeBrowser = { share.take(pane) },
                        onToggleFullscreen = { toggleFullscreen(win) },
                        onClose = { closeWindow(win) },
                        onMinimize = { frame.minimize() },
                    )
                }
            }
        }
        // Zurück: erst der Browser dieses Fensters; hat er nichts mehr zurückzugehen, wird das Fenster minimiert.
        val backCatcher = BackCatcher(this) {
            if (!share.back(pane)) frame.minimize()
            true
        }
        backCatcher.addView(
            compose,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        frame.addView(
            backCatcher,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        // Antippen eines hinteren Fensters holt es nach vorn (erst nach Ende der Geste).
        // Eine Kugel entscheidet selbst: Ziehen verschiebt sie nur, Tippen öffnet sie.
        frame.setOnTouchListener { _, e ->
            if (frame.minimized) return@setOnTouchListener false
            if (e.actionMasked == MotionEvent.ACTION_DOWN && !backCatcher.hasFocus()) backCatcher.requestFocus()
            if (e.actionMasked == MotionEvent.ACTION_UP && windows.lastOrNull()?.frame !== frame) {
                focusWindow(frame)
            }
            false
        }

        try {
            wm.addView(frame, params)
        } catch (e: RuntimeException) {
            // BadTokenException/SecurityException: Überlagerungs-Recht fehlt (z. B. zur Laufzeit entzogen).
            WindowFrame.registry.remove(frame)
            overlayDenied()
            if (windows.isEmpty()) browser?.pause()
            if (!Settings.canDrawOverlays(this)) stopSelf()
            return
        }
        if (windows.isEmpty()) PrivateMode.addListener(bubblePrivacyListener)
        windows.add(win)
        share.open(pane)
        refreshBubbleContent()
        applyVisibility()
        backCatcher.requestFocus()
    }

    private fun closeWindow(win: Win) {
        if (!windows.remove(win)) return
        val heir = WindowShareLogicR18.heir(windows.toList(), { it.pane.onBrowser }, { it.frame.minimized })
        runCatching { wm.removeView(win.frame) }
        browserShare?.close(win.pane, heir?.pane)
        win.fullscreen = false
        if (windows.isEmpty()) allWindowsClosed() else refreshBubbleContent()
    }

    /** Schließt alle Hauptfenster sofort. */
    fun closeAllWindows() {
        val all = windows.toList()
        windows.clear()
        if (::wm.isInitialized) all.forEach { runCatching { wm.removeView(it.frame) } }
        all.forEach {
            it.fullscreen = false
            browserShare?.close(it.pane, null)
        }
        allWindowsClosed()
    }

    private fun allWindowsClosed() {
        PrivateMode.removeListener(bubblePrivacyListener)
        browser?.pause()
    }

    private fun toggleFullscreen(win: Win) {
        if (win !in windows) return
        win.insets = fullscreenInsets()
        // Einzige Umsetzung: WindowFrame.toggleFullscreen (setzt Sperre und Geometrie).
        win.frame.toggleFullscreen()
        win.fullscreen = win.frame.fullscreen
    }

    // --- Hilfsfunktionen ---

    private fun attachOwners(view: View) {
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
        view.setViewTreeViewModelStoreOwner(this)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Schwebender Button",
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val stop = PendingIntent.getService(
            this,
            0,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Orbitly läuft")
            .setContentText("Der schwebende Button ist aktiv")
            .setContentIntent(open)
            .addAction(0, "Beenden", stop)
            .setOngoing(true)
            .build()
    }
}
