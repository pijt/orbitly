package app.orbitly

import android.content.Intent
import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Reine Logik des Flow-Buttons (ohne Android-Abhängigkeit, getestet in FlowDockTest). */
object FlowDock {
    const val DEFAULT_SIZE_DP = 56
    const val MIN_SIZE_DP = 32
    const val MAX_SIZE_DP = 96

    fun clampSizeDp(dp: Int): Int = dp.coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)

    /** true, wenn der Button näher am linken Rand liegt. */
    fun isLeft(x: Int, viewW: Int, screenW: Int): Boolean = x + viewW / 2 < screenW / 2

    /** Andock-X: ganz links oder ganz rechts. */
    fun dockX(x: Int, viewW: Int, screenW: Int): Int =
        if (isLeft(x, viewW, screenW)) 0 else maxOf(0, screenW - viewW)

    fun clampY(y: Int, viewH: Int, screenH: Int): Int = y.coerceIn(0, maxOf(0, screenH - viewH))

    /** X im Leerlauf: der Anteil [hideFraction] (0..0,6) des Buttons ragt über den Rand hinaus. */
    fun idleX(left: Boolean, viewW: Int, screenW: Int, hideFraction: Float): Int {
        val off = (viewW * hideFraction.coerceIn(0f, 0.6f)).toInt()
        return if (left) -off else maxOf(0, screenW - viewW) + off
    }

    /** Position ohne Andocken: im Bildschirm halten. */
    fun clampX(x: Int, viewW: Int, screenW: Int): Int = x.coerceIn(0, maxOf(0, screenW - viewW))

    const val MIN_ACTIVE_ALPHA = 0.3f
    const val MIN_VIBRATE_MS = 5
    const val MAX_VIBRATE_MS = 100
    const val DEFAULT_VIBRATE_MS = 20

    fun clampActiveAlpha(a: Float): Float = a.coerceIn(MIN_ACTIVE_ALPHA, 1f)
    fun clampVibrateMs(ms: Int): Int = ms.coerceIn(MIN_VIBRATE_MS, MAX_VIBRATE_MS)

    /** Deckkraft des Buttons: im Leerlauf nie über der aktiven Deckkraft. */
    fun alphaFor(idle: Boolean, activeAlpha: Float, idleAlpha: Float): Float {
        val a = clampActiveAlpha(activeAlpha)
        return if (idle) minOf(a, idleAlpha.coerceIn(0.1f, 1f)) else a
    }

    /** Leerlauf (Transparenz/Randversteck) nur, wenn das Flow-Menü nicht offen ist. */
    fun mayGoIdle(menuShown: Boolean): Boolean = !menuShown

    /** Ein Schritt der Andock-Animation: t in 0..1, linear von [from] nach [to]. */
    fun snapStep(from: Int, to: Int, t: Float): Int = from + ((to - from) * t.coerceIn(0f, 1f)).toInt()

    /** Ob der Button sichtbar sein soll (Tastatur offen und Option „bei Tastatur ausblenden“). */
    fun visible(hideOnKeyboard: Boolean, keyboardOpen: Boolean): Boolean = !(hideOnKeyboard && keyboardOpen)
}

/** Form des Flow-Buttons. Schlüssel werden gespeichert, Reihenfolge der Namen darf sich nicht ändern. */
enum class FlowShape(val key: String, val label: String, val cornerPercent: Int) {
    CIRCLE("circle", "Kreis", 50),
    ROUNDED("rounded", "Abgerundet", 28),
    SQUARE("square", "Quadrat", 0);

    companion object {
        fun fromKey(k: String?): FlowShape = values().firstOrNull { it.key == k } ?: CIRCLE
    }
}

/** Symbol in der Mitte des Flow-Buttons. */
enum class FlowSymbol(val key: String, val label: String) {
    DOT("dot", "Punkt"),
    RING("ring", "Ring"),
    PLUS("plus", "Plus"),
    NONE("none", "Keins");

    companion object {
        fun fromKey(k: String?): FlowSymbol = values().firstOrNull { it.key == k } ?: DOT
    }
}

/** Einstellungen des Flow-Buttons (SharedPreferences, Präfix flow_). */
object FlowPrefs {
    private const val PREFS = "orbitly_prefs"
    const val KEY_SIZE_DP = "flow_size_dp"
    const val KEY_DOCK = "flow_dock"
    const val KEY_IDLE_ALPHA = "flow_idle_alpha"
    const val KEY_IDLE_DELAY_MS = "flow_idle_delay_ms"
    const val KEY_IDLE_HIDE = "flow_idle_hide"
    const val KEY_REMEMBER = "flow_remember_pos"
    const val KEY_POS_LEFT = "flow_pos_left"
    const val KEY_POS_Y = "flow_pos_y"
    const val KEY_POS_X = "flow_pos_x"
    const val KEY_ALPHA = "flow_alpha"
    const val KEY_SHAPE = "flow_shape"
    const val KEY_SYMBOL = "flow_symbol"
    const val KEY_VIBRATE = "flow_vibrate"
    const val KEY_VIBRATE_MS = "flow_vibrate_ms"
    const val KEY_HIDE_KEYBOARD = "flow_hide_keyboard"

    private fun p(c: android.content.Context) =
        c.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)

    fun sizeDp(c: android.content.Context) = FlowDock.clampSizeDp(p(c).getInt(KEY_SIZE_DP, FlowDock.DEFAULT_SIZE_DP))
    fun dock(c: android.content.Context) = p(c).getBoolean(KEY_DOCK, true)
    fun idleAlpha(c: android.content.Context) = p(c).getFloat(KEY_IDLE_ALPHA, 0.4f).coerceIn(0.1f, 1f)
    fun idleDelayMs(c: android.content.Context) = p(c).getInt(KEY_IDLE_DELAY_MS, 3000).coerceAtLeast(500)
    /** Anteil des Buttons, der im Leerlauf über den Rand ragt (0 = aus). */
    fun idleHide(c: android.content.Context) = p(c).getFloat(KEY_IDLE_HIDE, 0.5f).coerceIn(0f, 0.6f)
    fun remember(c: android.content.Context) = p(c).getBoolean(KEY_REMEMBER, true)
    fun posLeft(c: android.content.Context) = p(c).getBoolean(KEY_POS_LEFT, true)
    fun posY(c: android.content.Context, default: Int) = p(c).getInt(KEY_POS_Y, default)
    fun posX(c: android.content.Context, default: Int) = p(c).getInt(KEY_POS_X, default)

    fun savePos(c: android.content.Context, left: Boolean, x: Int, y: Int) {
        p(c).edit().putBoolean(KEY_POS_LEFT, left).putInt(KEY_POS_X, x).putInt(KEY_POS_Y, y).apply()
    }

    /** Deckkraft im aktiven Zustand (0,3..1). */
    fun alpha(c: android.content.Context) = FlowDock.clampActiveAlpha(p(c).getFloat(KEY_ALPHA, 1f))
    fun shape(c: android.content.Context) = FlowShape.fromKey(p(c).getString(KEY_SHAPE, null))
    fun symbol(c: android.content.Context) = FlowSymbol.fromKey(p(c).getString(KEY_SYMBOL, null))
    fun vibrate(c: android.content.Context) = p(c).getBoolean(KEY_VIBRATE, true)
    fun vibrateMs(c: android.content.Context) = FlowDock.clampVibrateMs(p(c).getInt(KEY_VIBRATE_MS, FlowDock.DEFAULT_VIBRATE_MS))
    fun hideOnKeyboard(c: android.content.Context) = p(c).getBoolean(KEY_HIDE_KEYBOARD, false)

    fun setAlpha(c: android.content.Context, v: Float) = p(c).edit().putFloat(KEY_ALPHA, FlowDock.clampActiveAlpha(v)).apply()
    fun setShape(c: android.content.Context, v: FlowShape) = p(c).edit().putString(KEY_SHAPE, v.key).apply()
    fun setSymbol(c: android.content.Context, v: FlowSymbol) = p(c).edit().putString(KEY_SYMBOL, v.key).apply()
    fun setVibrate(c: android.content.Context, v: Boolean) = p(c).edit().putBoolean(KEY_VIBRATE, v).apply()
    fun setVibrateMs(c: android.content.Context, v: Int) = p(c).edit().putInt(KEY_VIBRATE_MS, FlowDock.clampVibrateMs(v)).apply()
    fun setHideOnKeyboard(c: android.content.Context, v: Boolean) = p(c).edit().putBoolean(KEY_HIDE_KEYBOARD, v).apply()

    /** Meldet Änderungen an flow_*-Werten ohne Neustart. Rückgabe zum Abmelden mit [unregister]. */
    fun register(c: android.content.Context, onChange: () -> Unit): android.content.SharedPreferences.OnSharedPreferenceChangeListener {
        val l = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key != null && key.startsWith("flow_") && key != KEY_POS_X && key != KEY_POS_Y && key != KEY_POS_LEFT) onChange()
        }
        p(c).registerOnSharedPreferenceChangeListener(l)
        return l
    }

    fun unregister(c: android.content.Context, l: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        p(c).unregisterOnSharedPreferenceChangeListener(l)
    }

    fun setSizeDp(c: android.content.Context, v: Int) = p(c).edit().putInt(KEY_SIZE_DP, FlowDock.clampSizeDp(v)).apply()
    fun setDock(c: android.content.Context, v: Boolean) = p(c).edit().putBoolean(KEY_DOCK, v).apply()
    fun setIdleAlpha(c: android.content.Context, v: Float) = p(c).edit().putFloat(KEY_IDLE_ALPHA, v.coerceIn(0.1f, 1f)).apply()
    fun setIdleDelayMs(c: android.content.Context, v: Int) = p(c).edit().putInt(KEY_IDLE_DELAY_MS, v.coerceAtLeast(500)).apply()
    fun setIdleHide(c: android.content.Context, v: Float) = p(c).edit().putFloat(KEY_IDLE_HIDE, v.coerceIn(0f, 0.6f)).apply()
    fun setRemember(c: android.content.Context, v: Boolean) = p(c).edit().putBoolean(KEY_REMEMBER, v).apply()
}

/** Einstellungen des Hauptfensters: gemeinsame Quelle ist [WindowPrefs] (Präfix win_). */
object WinPrefs {
    const val KEY_ALPHA = WindowPrefs.KEY_ALPHA
    const val KEY_DOCK = WindowPrefs.KEY_DOCK

    /** Deckkraft 0.2..1.0 (1 = undurchsichtig). */
    fun alpha(c: android.content.Context) = WindowPrefs.alpha(c)
    /** Fenster nach dem Verschieben an den Bildschirmrand andocken. */
    fun dock(c: android.content.Context) = WindowPrefs.dock(c)

    fun setAlpha(c: android.content.Context, v: Float) = WindowPrefs.setAlpha(c, v)
    fun setDock(c: android.content.Context, v: Boolean) = WindowPrefs.setDock(c, v)
}

/** Der schwebende Button. Touch (Tippen/Ziehen) wird im Service über einen OnTouchListener behandelt. */
@Composable
fun FloatingButtonVisual(
    sizeDp: Int = FlowDock.DEFAULT_SIZE_DP,
    shape: FlowShape = FlowShape.CIRCLE,
    symbol: FlowSymbol = FlowSymbol.DOT,
) {
    val primary = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(sizeDp.dp)) {
        val r = size.minDimension * shape.cornerPercent / 100f
        drawRoundRect(primary.copy(alpha = 0.92f), size = size, cornerRadius = CornerRadius(r, r))
        val white = Color.White.copy(alpha = 0.92f)
        val c = center
        val m = size.minDimension
        when (symbol) {
            FlowSymbol.DOT -> drawCircle(white, radius = m * 0.22f)
            FlowSymbol.RING -> drawCircle(white, radius = m * 0.24f, style = Stroke(width = m * 0.07f))
            FlowSymbol.PLUS -> {
                val w = m * 0.08f
                drawLine(white, Offset(c.x - m * 0.22f, c.y), Offset(c.x + m * 0.22f, c.y), w, StrokeCap.Round)
                drawLine(white, Offset(c.x, c.y - m * 0.22f), Offset(c.x, c.y + m * 0.22f), w, StrokeCap.Round)
            }
            FlowSymbol.NONE -> Unit
        }
    }
}

/** Reine Logik: Wird die Kopfzeile samt Tab-Reihe gezeigt? */
object WindowChromeLogic {
    fun showChrome(titleBarPref: Boolean, tempShown: Boolean, barsShown: Boolean): Boolean =
        barsShown && (titleBarPref || tempShown)

    /** Schmale Fenster oder große Schrift: Symbole statt Text, Titel entfällt. */
    fun compactHeader(widthDp: Float, fontScale: Float = 1f): Boolean = widthDp < 360f * maxOf(1f, fontScale)
}

@Composable
fun MainWindowContent(
    fullscreen: Boolean,
    /** Freizuhaltender Rand im Vollbild: Leisten und Kamera-Ausschnitt. */
    insets: PaddingValues,
    browser: BrowserController,
    /** 0 = Browser, 1 = Zwischenablage; gilt nur für dieses Fenster. */
    reiter: Int,
    onReiter: (Int) -> Unit,
    /** Hängt der Browser gerade in diesem Fenster? Sonst steht dort, wo er ist. */
    browserHere: Boolean,
    hasOwnPage: Boolean,
    onTakeBrowser: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onClose: () -> Unit,
    onMinimize: (() -> Unit)? = null,
    /** null = live aus [WindowPrefs.titleBar] lesen. */
    titleBarVisible: Boolean? = null,
) {
    val ctx = LocalContext.current
    val shape = if (fullscreen) RectangleShape else RoundedCornerShape(16.dp)
    val titleBarPref by produceState(titleBarVisible ?: WindowPrefs.titleBar(ctx), titleBarVisible) {
        if (titleBarVisible != null) {
            value = titleBarVisible
        } else {
            while (true) {
                value = WindowPrefs.titleBar(ctx)
                delay(500)
            }
        }
    }
    var tempShown by remember { mutableStateOf(false) }
    // Ausgeblendete Browser-Leisten gelten nur für das Fenster, das den Browser gerade zeigt.
    val showsBrowser = reiter == 0 && browserHere
    val barsShown = !showsBrowser || BarLogic.barsShown(browser.barsVisible, BarPrefs.autohide(ctx), browser.fullscreen)
    val chrome = WindowChromeLogic.showChrome(titleBarPref, tempShown, barsShown)
    // Rahmen über die Sichtbarkeit der Kopfzeile informieren (Verschiebezone)
    val hostView = LocalView.current
    LaunchedEffect(chrome, hostView) { windowFrameOfR18(hostView)?.titleVisibleNow = chrome }
    val framePadding = if (fullscreen) insets else PaddingValues(0.dp)
    Surface(
        modifier = Modifier.fillMaxSize(),
        shape = shape,
        tonalElevation = 6.dp,
    ) {
        Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(framePadding),
        ) {
            if (chrome) {
            // Kopfzeile: mindestens 48 dp, bei großer Schrift höher; der Rahmen erfährt die echte Höhe (Verschiebezone).
            BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = WindowChromeLogic.compactHeader(maxWidth.value, LocalDensity.current.fontScale)
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .onSizeChanged { size -> windowFrameOfR18(hostView)?.headerHeightPx = size.height }
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (compact) {
                    Spacer(Modifier.weight(1f))
                } else Text(
                    "Orbitly",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = 16.dp)
                        .weight(1f),
                )
                TextButton(
                    onClick = {
                        ctx.startActivity(
                            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Einstellungen" },
                ) { Text("\u2699") }
                if (!fullscreen && onMinimize != null) {
                    TextButton(
                        onClick = onMinimize,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Minimieren" },
                    ) { Text(if (compact) "\u2013" else "Minimieren") }
                }
                TextButton(
                    onClick = onToggleFullscreen,
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = if (fullscreen) "Verkleinern" else "Vollbild" },
                ) {
                    Text(
                        if (compact) (if (fullscreen) "\u2921" else "\u26F6")
                        else (if (fullscreen) "Verkleinern" else "Vollbild"),
                    )
                }
                TextButton(
                    onClick = onClose,
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Schließen" },
                ) { Text(if (compact) "\u2715" else "Schließen") }
            }
            }

            TabRow(selectedTabIndex = reiter) {
                Tab(
                    selected = reiter == 0,
                    onClick = { onReiter(0) },
                    text = { Text("Browser") },
                )
                Tab(
                    selected = reiter == 1,
                    onClick = { onReiter(1) },
                    text = { Text("Zwischenablage") },
                )
            }
            }

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (showsBrowser) {
                    BrowserScreen(browser)
                } else if (reiter == 0) {
                    BrowserElsewhereR18(hasOwnPage, onTakeBrowser)
                } else {
                    Box(Modifier.fillMaxSize().padding(16.dp)) {
                        ClipboardHistory(showSearch = false, limit = 100)
                    }
                }
            }
        }

        // Schmaler Streifen oben: Antippen zeigt/versteckt die Kopfzeile (Ziehen verschiebt das Fenster).
        // Nur wenn die Leisten sichtbar sind; bei Auto-Hide/Lesemodus übernimmt der Streifen in BrowserUi.
        if (barsShown && (!chrome || (tempShown && !titleBarPref))) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(framePadding)
                    .fillMaxWidth()
                    .height(14.dp)
                    .clickable { tempShown = !tempShown }
                    .semantics { contentDescription = "Titelleiste ein- oder ausblenden" },
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(
                    Modifier
                        .padding(top = 3.dp)
                        .size(width = 36.dp, height = 4.dp)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f), RoundedCornerShape(2.dp)),
                )
            }
        }

        if (!fullscreen) {
            // Griffe zum Ändern der Größe (die Geste selbst erkennt WindowFrame, die Trefferfläche ist 48 dp groß)
            ResizeMarkR18(left = true, Modifier.align(Alignment.BottomStart))
            ResizeMarkR18(left = false, Modifier.align(Alignment.BottomEnd))
        }
        }
    }
}

private fun windowFrameOfR18(view: View): WindowFrame? {
    var v: View? = view
    while (v != null && v !is WindowFrame) v = v.parent as? View
    return v as? WindowFrame
}

/** Zwei schräge Striche mit hellem oder dunklem Saum, damit sie auf jeder Seite zu sehen sind. */
@Composable
private fun ResizeMarkR18(left: Boolean, modifier: Modifier) {
    val line = MaterialTheme.colorScheme.onSurface
    val halo = MaterialTheme.colorScheme.surface
    Canvas(modifier.size(28.dp)) {
        fun x(f: Float) = size.width * (if (left) 1f - f else f)
        for ((color, stroke) in listOf(halo to 5.dp.toPx(), line to 2.dp.toPx())) {
            drawLine(color, Offset(x(0.85f), size.height * 0.25f), Offset(x(0.25f), size.height * 0.85f), stroke, StrokeCap.Round)
            drawLine(color, Offset(x(0.85f), size.height * 0.6f), Offset(x(0.6f), size.height * 0.85f), stroke, StrokeCap.Round)
        }
    }
}

/** Steht im Reiter „Browser“, solange ein anderes Fenster den Browser zeigt. */
@Composable
private fun BrowserElsewhereR18(hasOwnPage: Boolean, onTake: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(
            "Der Browser ist gerade in einem anderen Fenster offen.",
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        if (hasOwnPage) {
            Text(
                "Die Seite aus diesem Fenster bleibt als Tab erhalten.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        Button(onClick = onTake, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(if (hasOwnPage) "Seite zurückholen" else "Browser hier öffnen", textAlign = TextAlign.Center)
        }
    }
}
