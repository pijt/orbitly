package app.orbitly

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/** Reine Logik für den Privat-Modus des Dateimanagers (ohne Android, getestet in FilePrivateLogicTest). */
object FilePrivateLogic {
    /**
     * Reiter, die einen privaten Ordner (oder darin liegende Ordner) zeigen, werden auf [startPath] zurückgesetzt.
     * Netzwerk-Reiter und alle anderen bleiben unverändert.
     */
    fun resetTabs(tabs: List<FmTab>, privateRoots: List<String>, startPath: String): List<FmTab> =
        tabs.map { t ->
            if (t.netId == null && privateRoots.any { PrivateLogic.inside(t.path, it) }) FmTab(false, startPath) else t
        }

    /** true, wenn [path] genau einer der privaten Ordner ist. */
    fun isMarked(path: String, privateRoots: List<String>): Boolean =
        privateRoots.any { PrivateLogic.norm(it) == PrivateLogic.norm(path) }

    /** Text der Kontextmenüzeile eines Ordners; null im Normalbetrieb (dort erscheint die Zeile nicht). */
    fun menuLabel(privateActive: Boolean, marked: Boolean): String? = when {
        !privateActive -> null
        marked -> "Nicht mehr privat"
        else -> "Als privat markieren"
    }

    /** Neuer Index des aktuellen Reiters, in den Bereich der Liste gezwungen. */
    fun clampCurrent(current: Int, size: Int): Int = current.coerceIn(0, (size - 1).coerceAtLeast(0))
}

/** Getrennte Speicher des Dateimanagers im Privat-Modus. */
object FilePrivateStore {
    /** Löscht, was der Dateimanager im Privat-Modus gemerkt hat: offene Reiter und die private Zwischenablage. Lesezeichen bleiben. */
    fun clearHistory(context: Context) {
        val app = context.applicationContext
        app.getSharedPreferences("fm_prefs", Context.MODE_PRIVATE).edit()
            .remove("fm_open_tabs_priv").remove("fm_open_current_priv").apply()
        app.deleteSharedPreferences("file_clipboard_priv")
    }
}

/**
 * Meldet dem Dateimanager, wenn sich [PrivateMode.active] geändert hat (z. B. Beenden im privaten Bereich):
 * Prüfung bei jedem Fortsetzen der Activity. [onChanged] bekommt den neuen Zustand.
 */
@Composable
fun FilePrivateWatch(onChanged: (Boolean) -> Unit) {
    val owner = LocalLifecycleOwner.current
    val latest = rememberUpdatedState(onChanged)
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) latest.value(PrivateMode.active)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
}

/** Dezente Leiste oben im Dateimanager, solange der Privat-Modus aktiv ist. */
@Composable
fun FilePrivateBar(onLeave: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Privat-Modus",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.weight(1f).semantics { contentDescription = "Privat-Modus ist aktiv" },
        )
        TextButton(
            onClick = onLeave,
            // Akzentfarbe auf secondaryContainer ist je nach Wahl kaum lesbar: Textfarbe der Leiste nehmen
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer),
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).semantics { contentDescription = "Privat-Modus beenden" },
        ) { Text("Beenden") }
    }
}
