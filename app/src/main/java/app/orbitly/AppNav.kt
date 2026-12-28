package app.orbitly

import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.composed
import android.widget.Toast
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Nächster Zurück-Schritt, einheitlich für alle Apps: Auswahl, Suche, Unterebene, andere Ansicht, Ende. */
enum class AppNavBackStep { END_SELECTION, LEAVE_SEARCH, LEAVE_SUBLEVEL, TO_START_VIEW, EXIT }

/** Reine Navigationslogik (ohne Android, getestet in AppNavLogicTest). */
object AppNavLogic {
    /** Mindestweg einer waagerechten Wischgeste in Pixeln. */
    const val SWIPE_MIN_PX = 120f

    fun backStep(selecting: Boolean, searching: Boolean, inSublevel: Boolean, onStartView: Boolean): AppNavBackStep = when {
        selecting -> AppNavBackStep.END_SELECTION
        searching -> AppNavBackStep.LEAVE_SEARCH
        inSublevel -> AppNavBackStep.LEAVE_SUBLEVEL
        !onStartView -> AppNavBackStep.TO_START_VIEW
        else -> AppNavBackStep.EXIT
    }

    /** Richtung einer Wischgeste: 1 = nächste Ansicht (nach links gewischt), -1 = vorherige, 0 = zu kurz. */
    fun swipeDirection(totalDx: Float, minPx: Float = SWIPE_MIN_PX): Int = when {
        totalDx <= -minPx -> 1
        totalDx >= minPx -> -1
        else -> 0
    }

    /** Index der Nachbaransicht oder null am Rand (kein Umbruch). */
    fun neighbour(current: Int, count: Int, direction: Int): Int? {
        val next = current + direction
        return if (direction == 0 || next < 0 || next >= count) null else next
    }

    /** Ziele des „Weitere Apps“-Menüs: alle Apps außer der aktuellen. */
    fun otherApps(current: AppTarget?): List<AppTarget> = AppTarget.entries.filter { it != current }
}

/** Wischen zwischen Hauptansichten. Greift nur bei waagerechter Bewegung, senkrechtes Scrollen bleibt unberührt. */
fun Modifier.appNavSwipe(enabled: Boolean = true, onPrev: () -> Unit, onNext: () -> Unit): Modifier = composed {
    // pointerInput(Unit) startet nicht neu: ohne diese Zustände bliebe es bei den Zielen der zuerst gezeigten Ansicht.
    val prev by rememberUpdatedState(onPrev)
    val next by rememberUpdatedState(onNext)
    if (!enabled) Modifier else Modifier.pointerInput(Unit) {
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onDragEnd = {
                when (AppNavLogic.swipeDirection(total)) {
                    1 -> next()
                    -1 -> prev()
                    else -> Unit
                }
                total = 0f
            },
            onDragCancel = { total = 0f },
            onHorizontalDrag = { _, dx -> total += dx },
        )
    }
}

/** Kleines Menü „Weitere Apps“: springt in die anderen Orbitly-Apps. */
@Composable
fun AppNavMoreApps(current: AppTarget?, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        TextButton(
            onClick = { open = true },
            modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
                .semantics { contentDescription = "Weitere Apps öffnen" },
        ) { Text("Weitere Apps") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            AppNavLogic.otherApps(current).forEach { target ->
                DropdownMenuItem(
                    text = { Text(target.label) },
                    onClick = {
                        open = false
                        if (!AppLaunch.open(context = ctx, target = target)) {
                            Toast.makeText(ctx, AppLaunchLogic.failureMessage(target), Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}
