package app.orbitly

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Reine Logik der Gesten-Vorschau (testbar, ohne Compose). */
object GesturePreviewLogic {
    /** Text zur Vorschau: erkannte Geste und die zugeordnete Aktion. */
    fun resultText(gesture: Gesture?, actions: Map<Gesture, GestureAction>): String {
        val g = gesture ?: Gesture.TAP
        val a = actions[g] ?: GestureAction.NONE
        val name = if (gesture == null) "Tippen (Weg unter dem Mindestweg)" else g.label
        return if (a == GestureAction.NONE) "$name: keine Aktion" else "$name: ${a.label}"
    }

    /** Winkel (Grad, 0 = rechts, gegen den Uhrzeigersinn) der Sektorgrenzen für die Anzeige. */
    fun sectorBoundaryAngles(eightDirections: Boolean): List<Double> {
        val n = if (eightDirections) 8 else 4
        val step = 360.0 / n
        val first = step / 2
        return (0 until n).map { first + it * step }
    }
}

/**
 * Vorschau im Gesten-Editor: Mit dem Finger auf der Fläche wischen zeigt Mindestweg (Kreis),
 * Richtungssektoren und die erkannte Geste samt Aktion. Entscheidet mit derselben Logik wie der Button.
 */
@Composable
fun GesturePreviewBox(modifier: Modifier = Modifier) {
    val slop = LocalViewConfiguration.current.touchSlop
    var delta by remember { mutableStateOf<Offset?>(null) }
    val eight = AppSettings.flowEightDirections
    val sens = AppSettings.swipeSensitivity
    val actions = Gesture.entries.associateWith { AppSettings.actionFor(it) }
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    Column(modifier) {
        SettingsHeading("Ausprobieren: auf der Fläche wischen")
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(180.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .semantics { contentDescription = "Testfläche für Wischgesten" }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val start = down.position
                        delta = Offset.Zero
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            delta = ch.position - start
                            ch.consume()
                            if (!ch.pressed) break
                        }
                    }
                },
        ) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = min(size.width, size.height) / 2f - 4f
            val thr = GestureTuning.effectiveSwipePx(slop.toInt(), sens)
            GesturePreviewLogic.sectorBoundaryAngles(eight).forEach { deg ->
                val rad = Math.toRadians(deg)
                drawLine(outline, c, Offset(c.x + r * cos(rad).toFloat(), c.y - r * sin(rad).toFloat()), strokeWidth = 1f)
            }
            drawCircle(outline, radius = thr.coerceAtMost(r), center = c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
            drawCircle(primary, radius = 6f, center = c)
            delta?.let { d ->
                val end = Offset(c.x + d.x, c.y + d.y)
                drawLine(primary, c, end, strokeWidth = 4f)
                drawCircle(primary, radius = 10f, center = end)
            }
        }
        val d = delta
        val text = if (d == null) {
            "Wische über den Kreis hinaus, dann zählt es als Wischen. Kürzer zählt als Tippen. Hier wird nichts ausgelöst."
        } else {
            GesturePreviewLogic.resultText(
                GestureTuning.classifyRelease(d.x, d.y, slop.toInt(), sens, eight),
                actions,
            )
        }
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

/** Schalter „Tick beim Erkennen eines Wischens“. Gilt nur, wenn die Vibration des Flow-Buttons an ist. */
@Composable
fun GestureHapticSwitch() {
    val context = LocalContext.current
    SwitchRow(
        "Vibrieren beim Wischen",
        AppSettings.swipeHaptic,
        hint = "Kurzes Vibrieren, sobald ein Wischen erkannt ist. Wirkt nur, wenn unter „Flow-Button“ die Vibration eingeschaltet ist.",
    ) { AppSettings.setSwipeHaptic(context, it) }
}
