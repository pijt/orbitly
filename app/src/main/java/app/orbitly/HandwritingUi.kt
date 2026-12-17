package app.orbitly

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Handschrift-Gesten: Schalter, Zuordnung je Zeichen, Zeichenfläche zum Testen und Aufnehmen eigener Zeichen. */
@Composable
fun HandwritingSection() {
    val context = LocalContext.current
    Text("Handschrift", style = MaterialTheme.typography.titleSmall)
    Text(
        "Mit Handschrift zeichnest du ein Zeichen (z. B. Kreis, Haken, C, L, Z, V) vom Flow-Button aus. " +
            "Nur Zeichen mit einer Aktion werden erkannt; gerade Striche bleiben normale Wischgesten. " +
            "Beginne sofort mit dem Zeichnen, sonst zählt es als Halten.",
        style = MaterialTheme.typography.bodySmall,
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Handschrift-Gesten verwenden", Modifier.weight(1f))
        Switch(
            checked = AppSettings.handwritingEnabled,
            onCheckedChange = { AppSettings.setHandwritingEnabled(context, it) },
        )
    }
    val glyphs = AppSettings.handwritingGlyphs()
    HandwritingLogic.accessibilityWarning(glyphs, AppSettings::handwritingAction, isAccessibilityEnabled(context))?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    glyphs.forEach { g ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (g.builtin) g.name else g.name + " (eigenes)", Modifier.weight(1f))
            ActionPickerButton(AppSettings.handwritingAction(g.key)) { AppSettings.setHandwritingAction(context, g.key, it) }
            if (!g.builtin) TextButton(onClick = { AppSettings.deleteUserGlyph(context, g.key) }) { Text("Löschen") }
        }
    }

    Text("Testen und eigenes Zeichen aufnehmen", style = MaterialTheme.typography.titleSmall)
    var last by remember { mutableStateOf<List<HwPoint>?>(null) }
    var name by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    HandwritingPad { pts ->
        last = pts
        val r = if (HandwritingRecognizer.isStraight(pts)) null else HandwritingRecognizer.recognize(pts, glyphs)
        msg = when {
            HandwritingRecognizer.isStraight(pts) -> "Gerade Spur: zählt als normales Wischen."
            r == null -> "Nicht erkannt."
            else -> "Erkannt: ${r.glyph.name} (Ähnlichkeit ${(r.score * 100).toInt()} %)" +
                if (AppSettings.handwritingAction(r.glyph.key) == GestureAction.NONE) ", aber ohne Aktion – würde nicht auslösen." else "."
        }
    }
    msg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text("Name des eigenen Zeichens") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(
        enabled = last != null && name.isNotBlank(),
        onClick = {
            val ok = AppSettings.addUserGlyph(context, name, last ?: return@OutlinedButton)
            msg = if (ok) "Gespeichert. Ordne dem Zeichen oben eine Aktion zu." else "Spur unbrauchbar, bitte neu zeichnen."
            if (ok) { name = ""; last = null }
        },
    ) { Text("Letzte Spur als Zeichen speichern") }
}

/** Zeichenfläche: eine Spur mit dem Finger ziehen; beim Loslassen kommt die Spur in [onStroke]. */
@Composable
fun HandwritingPad(onStroke: (List<HwPoint>) -> Unit) {
    val points = remember { mutableStateListOf<Offset>() }
    val color = MaterialTheme.colorScheme.primary
    val frame = MaterialTheme.colorScheme.outline
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(200.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, frame)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { o -> points.clear(); points.add(o) },
                    onDragEnd = { if (points.size >= 2) onStroke(points.map { HwPoint(it.x, it.y) }) },
                    onDrag = { change, _ ->
                        change.consume()
                        points.add(change.position)
                    },
                )
            },
    ) {
        if (points.size >= 2) {
            val path = Path().apply {
                moveTo(points[0].x, points[0].y)
                for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
            }
            drawPath(path, color, style = Stroke(width = 6f))
        }
    }
}
