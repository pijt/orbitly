package app.orbitly

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Handschrift-Gesten: Schalter, Zuordnung je Zeichen, Zeichenfläche zum Testen und Aufnehmen eigener Zeichen. */
@Composable
fun HandwritingSection() {
    val context = LocalContext.current
    SettingsHeading("Handschrift")
    SettingsHint(
        "Du zeichnest vom Button aus ein Zeichen, zum Beispiel einen Kreis oder ein L, und löst damit eine Aktion aus. " +
            "Zeichne sofort los, sonst zählt es als Halten. Gerade Striche bleiben normale Wischgesten.",
    )
    SwitchRow(
        "Zeichen am Button erkennen",
        AppSettings.handwritingEnabled,
        hint = "Erkannt werden nur Zeichen, denen du unten eine Aktion gegeben hast.",
    ) { AppSettings.setHandwritingEnabled(context, it) }
    val a11yOn = settingsResumeValue { isAccessibilityEnabled(context) }
    val glyphs = AppSettings.handwritingGlyphs()
    HandwritingLogic.accessibilityWarning(glyphs, AppSettings::handwritingAction, a11yOn)?.let {
        SettingsNeedsAccessibility(it)
    }
    val anyAssigned = glyphs.any { AppSettings.handwritingAction(it.key) != GestureAction.NONE }
    if (AppSettings.handwritingEnabled && !anyAssigned) {
        SettingsHint("Noch hat kein Zeichen eine Aktion. Tippe auf ein Zeichen und wähle eine aus.")
    } else if (!AppSettings.handwritingEnabled && anyAssigned) {
        SettingsHint("Die Erkennung ist ausgeschaltet. Die Aktionen wirken erst, wenn du sie oben einschaltest.")
    }
    var askDelete by remember { mutableStateOf<HwGlyph?>(null) }
    glyphs.forEach { g ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SettingsActionRow(
                title = if (g.builtin) g.name else g.name + " (eigenes)",
                description = null,
                current = AppSettings.handwritingAction(g.key),
                modifier = Modifier.weight(1f),
            ) { AppSettings.setHandwritingAction(context, g.key, it) }
            if (!g.builtin) {
                TextButton(
                    onClick = { askDelete = g },
                    modifier = Modifier.semantics { contentDescription = "Zeichen ${g.name} löschen" },
                ) { Text("Löschen") }
            }
        }
    }

    askDelete?.let { g ->
        SettingsConfirm(
            title = "Zeichen „${g.name}“ löschen?",
            text = "Das Zeichen und seine Aktion werden entfernt. Das lässt sich nicht rückgängig machen.",
            confirm = "Löschen",
            onConfirm = { AppSettings.deleteUserGlyph(context, g.key) },
            onDismiss = { askDelete = null },
        )
    }

    SettingsHeading("Ausprobieren und eigenes Zeichen aufnehmen")
    SettingsHint("Zeichne mit dem Finger in das Feld. Für ein eigenes Zeichen gib danach einen Namen ein und speichere es.")
    var last by remember { mutableStateOf<List<HwPoint>?>(null) }
    var name by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    HandwritingPad { pts ->
        last = pts
        val r = if (HandwritingRecognizer.isStraight(pts)) null else HandwritingRecognizer.recognize(pts, glyphs)
        msg = when {
            HandwritingRecognizer.isStraight(pts) -> "Das ist ein gerader Strich, er zählt als normales Wischen."
            r == null -> "Kein bekanntes Zeichen. Zeichne es noch einmal oder speichere es als eigenes Zeichen."
            else -> "Erkannt: ${r.glyph.name} (Ähnlichkeit ${(r.score * 100).toInt()} %)" +
                if (AppSettings.handwritingAction(r.glyph.key) == GestureAction.NONE) ". Es hat noch keine Aktion und löst deshalb nichts aus." else "."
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
            msg = if (ok) "Gespeichert. Ordne dem Zeichen oben eine Aktion zu." else "Das hat nicht geklappt. Zeichne das Zeichen größer und versuche es noch einmal."
            if (ok) { name = ""; last = null }
        },
    ) { Text("Als eigenes Zeichen speichern") }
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
            .semantics { contentDescription = "Zeichenfläche" }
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
