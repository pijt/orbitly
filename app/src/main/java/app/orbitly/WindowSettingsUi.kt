package app.orbitly

import androidx.compose.foundation.layout.heightIn
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Fenster-Einstellungen (SharedPreferences, Präfix win_). Gleiche Datei und Schlüssel wie [WinPrefs]. */
object WindowPrefs {
    private const val PREFS = "orbitly_prefs"
    const val KEY_ALPHA = "win_alpha"
    const val KEY_DOCK = "win_dock"
    const val KEY_DOCK_THRESHOLD = "win_dock_threshold_dp"
    const val KEY_TITLEBAR = "win_titlebar"
    const val KEY_REMEMBER = "win_remember_bounds"
    private const val KEY_BOUNDS = "win_bounds_"

    const val TYPE_MAIN = "main"
    const val TYPE_PLAYER = "player"

    const val DEFAULT_THRESHOLD_DP = 24
    const val MIN_THRESHOLD_DP = 0
    const val MAX_THRESHOLD_DP = 80

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun alpha(c: Context) = WindowGeometry.clampAlpha(p(c).getFloat(KEY_ALPHA, 1f))
    fun setAlpha(c: Context, v: Float) = p(c).edit().putFloat(KEY_ALPHA, WindowGeometry.clampAlpha(v)).apply()

    fun dock(c: Context) = p(c).getBoolean(KEY_DOCK, true)
    fun setDock(c: Context, v: Boolean) = p(c).edit().putBoolean(KEY_DOCK, v).apply()

    fun clampThreshold(dp: Int) = dp.coerceIn(MIN_THRESHOLD_DP, MAX_THRESHOLD_DP)
    fun dockThresholdDp(c: Context) = clampThreshold(p(c).getInt(KEY_DOCK_THRESHOLD, DEFAULT_THRESHOLD_DP))
    fun setDockThresholdDp(c: Context, v: Int) = p(c).edit().putInt(KEY_DOCK_THRESHOLD, clampThreshold(v)).apply()
    fun dockThresholdPx(c: Context) = (dockThresholdDp(c) * c.resources.displayMetrics.density).roundToInt()

    fun titleBar(c: Context) = p(c).getBoolean(KEY_TITLEBAR, true)
    fun setTitleBar(c: Context, v: Boolean) = p(c).edit().putBoolean(KEY_TITLEBAR, v).apply()

    fun rememberBounds(c: Context) = p(c).getBoolean(KEY_REMEMBER, true)
    fun setRememberBounds(c: Context, v: Boolean) = p(c).edit().putBoolean(KEY_REMEMBER, v).apply()

    fun encodeBounds(x: Int, y: Int, w: Int, h: Int) = "$x,$y,$w,$h"

    /** "x,y,w,h" -> IntArray, sonst null (ungültig oder Breite/Höhe <= 0). */
    fun decodeBounds(s: String?): IntArray? {
        val parts = s?.split(",")?.map { it.trim().toIntOrNull() ?: return null } ?: return null
        if (parts.size != 4 || parts[2] <= 0 || parts[3] <= 0) return null
        return parts.toIntArray()
    }

    fun saveBounds(c: Context, type: String, x: Int, y: Int, w: Int, h: Int) {
        if (!rememberBounds(c)) return
        p(c).edit().putString(KEY_BOUNDS + type, encodeBounds(x, y, w, h)).apply()
    }

    /** Gemerkte Lage (x,y,w,h) des Fenstertyps oder null. */
    fun bounds(c: Context, type: String): IntArray? =
        if (!rememberBounds(c)) null else decodeBounds(p(c).getString(KEY_BOUNDS + type, null))

    fun clearBounds(c: Context) {
        val e = p(c).edit()
        p(c).all.keys.filter { it.startsWith(KEY_BOUNDS) }.forEach { e.remove(it) }
        e.apply()
    }
}

/** Abschnitte der Fenster-Einstellungen (Sprungziele und Suchbegriffe). */
val WindowSettingsGroups = listOf(
    SettingsGroup("transparenz", "Transparenz", listOf("durchsichtig", "alpha")),
    SettingsGroup("andocken", "Andocken", listOf("rand", "andock-abstand", "abstand")),
    SettingsGroup("titelleiste", "Titelleiste", listOf("streifen", "verschieben")),
    SettingsGroup("merken", "Größe und Position merken", listOf("fensterlage", "gemerkt", "löschen", "bounds")),
)

/** Panel für die Fenster-Einstellungen (ohne Parameter, vom Einstellungs-Gerüst aufgerufen). */
@Composable
fun WindowSettingsPanel(jumpTo: String? = null) {
    val context = LocalContext.current
    var alpha by remember { mutableStateOf(WindowPrefs.alpha(context)) }
    var dock by remember { mutableStateOf(WindowPrefs.dock(context)) }
    var threshold by remember { mutableStateOf(WindowPrefs.dockThresholdDp(context).toFloat()) }
    var titleBar by remember { mutableStateOf(WindowPrefs.titleBar(context)) }
    var rememberB by remember { mutableStateOf(WindowPrefs.rememberBounds(context)) }
    var confirmClear by remember { mutableStateOf(false) }

    fun applyAlpha(v: Float) = WindowFrame.all().forEach { it.windowAlpha = v }
    fun applyDock(on: Boolean, dp: Int) {
        val px = (dp * context.resources.displayMetrics.density).roundToInt()
        WindowFrame.all().forEach { it.dockingEnabled = on; it.dockThresholdPx = px }
    }

    val find = rememberSettingsFind(WindowSettingsGroups, jumpTo)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSearchField(find)
        Text("Gilt für das Hauptfenster und das Player-Fenster.", style = MaterialTheme.typography.bodySmall)

        SettingsGroupBlock(find, "transparenz") {
        Text("Transparenz: ${(alpha * 100).roundToInt()} %")
        Slider(
            value = alpha,
            onValueChange = { alpha = WindowGeometry.clampAlpha(it); applyAlpha(alpha) },
            onValueChangeFinished = { WindowPrefs.setAlpha(context, alpha) },
            valueRange = 0.2f..1f,
        )
        Hint("Wirkt sofort auf offene Fenster; die Kugel (verkleinertes Fenster) folgt ebenfalls.")
        ResetButton {
            alpha = 1f; WindowPrefs.setAlpha(context, 1f); applyAlpha(1f)
        }

        }
        SettingsGroupBlock(find, "andocken") {
        SwitchRow("Andocken an Bildschirmrand", dock, hint = "Fenster rasten am Rand ein, wenn du sie nah daran loslässt.") {
            dock = it; WindowPrefs.setDock(context, it); applyDock(it, threshold.roundToInt())
        }
        Text("Andock-Abstand: ${threshold.roundToInt()} dp")
        Slider(
            value = threshold,
            onValueChange = { threshold = it; applyDock(dock, it.roundToInt()) },
            onValueChangeFinished = { WindowPrefs.setDockThresholdDp(context, threshold.roundToInt()) },
            valueRange = WindowPrefs.MIN_THRESHOLD_DP.toFloat()..WindowPrefs.MAX_THRESHOLD_DP.toFloat(),
            enabled = dock,
        )
        Hint("Beim Loslassen rastet ein Fenster ein, wenn es näher als dieser Abstand an einem Rand liegt. Wirkt sofort auf offene Fenster.")
        ResetButton {
            dock = true; threshold = WindowPrefs.DEFAULT_THRESHOLD_DP.toFloat()
            WindowPrefs.setDock(context, true)
            WindowPrefs.setDockThresholdDp(context, WindowPrefs.DEFAULT_THRESHOLD_DP)
            applyDock(true, WindowPrefs.DEFAULT_THRESHOLD_DP)
        }

        }
        SettingsGroupBlock(find, "titelleiste") {
        SwitchRow("Titelleiste anzeigen", titleBar) { titleBar = it; WindowPrefs.setTitleBar(context, it) }
        Hint("Ohne Titelleiste bleibt nur ein schmaler Streifen zum Verschieben. Wirkt sofort auf offene Fenster.")
        ResetButton { titleBar = true; WindowPrefs.setTitleBar(context, true) }

        }
        SettingsGroupBlock(find, "merken") {
        SwitchRow("Größe und Position merken", rememberB) { rememberB = it; WindowPrefs.setRememberBounds(context, it) }
        Hint("Fenster öffnen sich wieder an der zuletzt benutzten Stelle, getrennt für Haupt- und Player-Fenster. Wirkt beim nächsten Öffnen.")
        ResetButton { rememberB = true; WindowPrefs.setRememberBounds(context, true) }
        OutlinedButton(onClick = { confirmClear = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Gemerkte Fensterlagen löschen") }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Gemerkte Fensterlagen löschen?") },
            text = { Text("Größe und Position von Haupt- und Player-Fenster werden vergessen. Die Fenster öffnen danach wieder in Standardgröße.") },
            confirmButton = {
                TextButton(onClick = { WindowPrefs.clearBounds(context); confirmClear = false }) { Text("Löschen") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Abbrechen") } },
        )
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ResetButton(onClick: () -> Unit) =
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) { Text("Auf Standard") }
