package app.orbitly

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Einstellungen des Flow-Menüs: Belegung, Reihenfolge, Layout, Beschriftung, Vorschau, Zurücksetzen. */
@Composable
fun FlowMenuEditorPanel() {
    val context = LocalContext.current
    val initial = remember { FlowMenuModel.load(context); FlowMenuModel.actions() }
    var actions by remember { mutableStateOf(initial) }
    var labels by remember { mutableStateOf(FlowMenuModel.showLabels()) }
    var mode by remember { mutableStateOf(FlowMenuModel.layoutMode()) }
    var sizeDp by remember { mutableStateOf(FlowMenuModel.sizeDp()) }
    var radiusDp by remember { mutableStateOf(FlowMenuModel.radiusDp()) }
    var addOpen by remember { mutableStateOf(false) }
    var modeOpen by remember { mutableStateOf(false) }
    var askEntries by remember { mutableStateOf(false) }
    var askAll by remember { mutableStateOf(false) }
    val a11yOn = settingsResumeValue { isAccessibilityEnabled(context) }

    fun save(list: List<GestureAction>) {
        actions = list
        FlowMenuModel.setActions(context, list)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsHeading("Flow-Menü")
        SettingsHint("Das Menü, das sich rund um den Button öffnet. Welche Geste es öffnet, legst du unter „Gesten“ fest.")
        Text("Einträge: ${actions.size} von ${FlowMenuModel.MAX_ENTRIES}")
        if (!a11yOn && actions.any { it.needsAccessibility }) {
            SettingsNeedsAccessibility(
                "Diese Einträge wirken erst mit eingeschalteter Bedienungshilfe: " +
                    actions.filter { it.needsAccessibility }.joinToString(", ") { it.label } + ".",
            )
        }
        if (actions.isEmpty()) SettingsHint("Das Menü ist leer. Füge unten einen Eintrag hinzu.")
        FlowMenuModel.editorHints.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        actions.forEachIndexed { i, action ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}. ${action.label}", Modifier.weight(1f))
                IconButton(
                    onClick = { save(FlowMenuModel.move(actions, i, -1)) },
                    enabled = i > 0,
                    modifier = Modifier.semantics { contentDescription = "${action.label} nach oben schieben" },
                ) { Text("\u25B2") }
                IconButton(
                    onClick = { save(FlowMenuModel.move(actions, i, 1)) },
                    enabled = i < actions.size - 1,
                    modifier = Modifier.semantics { contentDescription = "${action.label} nach unten schieben" },
                ) { Text("\u25BC") }
                IconButton(
                    onClick = { save(FlowMenuModel.remove(actions, i)) },
                    modifier = Modifier.semantics { contentDescription = "${action.label} entfernen" },
                ) { Text("\u2715") }
            }
        }
        OutlinedButton(onClick = { askEntries = true }) { Text("Einträge zurücksetzen") }
        val free = FlowMenuModel.available(actions)
        Box {
            OutlinedButton(
                onClick = { addOpen = true },
                enabled = actions.size < FlowMenuModel.MAX_ENTRIES && free.isNotEmpty(),
            ) { Text("Eintrag hinzufügen") }
            DropdownMenu(expanded = addOpen, onDismissRequest = { addOpen = false }) {
                free.forEach { a ->
                    DropdownMenuItem(
                        text = { Text(a.label) },
                        onClick = {
                            addOpen = false
                            save(FlowMenuModel.add(actions, a))
                        },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Anordnung", Modifier.weight(1f))
            Box {
                OutlinedButton(onClick = { modeOpen = true }) { Text(mode.label) }
                DropdownMenu(expanded = modeOpen, onDismissRequest = { modeOpen = false }) {
                    FlowLayoutMode.entries.forEach { m ->
                        DropdownMenuItem(
                            text = { Text(m.label) },
                            onClick = {
                                modeOpen = false
                                mode = m
                                FlowMenuModel.setLayoutMode(context, m)
                            },
                        )
                    }
                }
            }
        }
        SwitchRow("Beschriftung anzeigen", labels, hint = "Aus: Die Kugeln zeigen nur ein Kürzel aus zwei Buchstaben.") {
            labels = it
            FlowMenuModel.setShowLabels(context, it)
        }
        SettingsSlider(
            title = "Größe der Kugeln",
            valueText = SettingsBitsLogic.percentOf(sizeDp, FlowMenuModel.DEFAULT_SIZE_DP),
            value = sizeDp.toFloat(),
            range = FlowMenuModel.SIZE_RANGE_DP.first.toFloat()..FlowMenuModel.SIZE_RANGE_DP.last.toFloat(),
            onChange = { sizeDp = it.toInt(); FlowMenuModel.setSizeDp(context, sizeDp) },
        )
        SettingsSlider(
            title = "Abstand zum Button",
            valueText = SettingsBitsLogic.percentOf(radiusDp, FlowMenuModel.DEFAULT_RADIUS_DP),
            value = radiusDp.toFloat(),
            range = FlowMenuModel.RADIUS_RANGE_DP.first.toFloat()..FlowMenuModel.RADIUS_RANGE_DP.last.toFloat(),
            onChange = { radiusDp = it.toInt(); FlowMenuModel.setRadiusDp(context, radiusDp) },
        )
        SettingsHeading("Vorschau")
        FlowMenuPreview(actions, labels, mode, sizeDp, radiusDp)
        OutlinedButton(onClick = { askAll = true }) { Text("Ganzes Flow-Menü zurücksetzen") }
    }
    if (askEntries) {
        SettingsConfirm(
            title = "Einträge zurücksetzen?",
            text = "Deine Auswahl und Reihenfolge der Einträge wird durch die Voreinstellung ersetzt. Anordnung und Größe bleiben.",
            confirm = "Zurücksetzen",
            onConfirm = {
                FlowMenuModel.resetEntries(context)
                actions = FlowMenuModel.actions()
            },
            onDismiss = { askEntries = false },
        )
    }
    if (askAll) {
        SettingsConfirm(
            title = "Ganzes Flow-Menü zurücksetzen?",
            text = "Einträge, Reihenfolge, Anordnung, Beschriftung, Größe und Abstand werden durch die Voreinstellung ersetzt.",
            confirm = "Zurücksetzen",
            onConfirm = {
                FlowMenuModel.reset(context)
                actions = FlowMenuModel.actions()
                labels = FlowMenuModel.showLabels()
                mode = FlowMenuModel.layoutMode()
                sizeDp = FlowMenuModel.sizeDp()
                radiusDp = FlowMenuModel.radiusDp()
            },
            onDismiss = { askAll = false },
        )
    }
}

@Composable
private fun FlowMenuPreview(actions: List<GestureAction>, labels: Boolean, mode: FlowLayoutMode, sizeDp: Int, radiusDp: Int) {
    val density = LocalDensity.current
    val boxDp = 260
    val itemDp = (sizeDp * 44 / FlowMenuModel.DEFAULT_SIZE_DP).coerceAtLeast(28)
    val px = with(density) { boxDp.dp.roundToPx() }
    val item = with(density) { itemDp.dp.roundToPx() }
    // Button unten rechts, Fächer zeigt zur Mitte wie im echten Menü.
    val points = FlowMenuGeometry.layout(
        count = actions.size,
        anchorX = px - item / 2,
        anchorY = px - item / 2,
        radius = with(density) { (radiusDp * 100 / FlowMenuModel.DEFAULT_RADIUS_DP).dp.roundToPx() },
        screenW = px,
        screenH = px,
        margin = item / 2,
        mode = mode,
    )
    Box(
        Modifier
            .fillMaxWidth()
            .height(boxDp.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(Modifier.size(boxDp.dp)) {
            Box(
                Modifier
                    .offset { androidx.compose.ui.unit.IntOffset(px - item, px - item) }
                    .size(itemDp.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outline),
            )
            actions.forEachIndexed { i, a ->
                Box(
                    Modifier
                        .offset { androidx.compose.ui.unit.IntOffset(points[i].x - item / 2, points[i].y - item / 2) }
                        .size(itemDp.dp)
                        .clip(CircleShape)
                        .background(Color(0xE6000000 or (AppSettings.accent.argb and 0xFFFFFF)))
                        .semantics { contentDescription = a.label },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        FlowMenuModel.bubbleText(a, labels),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
    }
}
