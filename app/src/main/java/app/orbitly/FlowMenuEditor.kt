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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

    fun save(list: List<GestureAction>) {
        actions = list
        FlowMenuModel.setActions(context, list)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Einträge: ${actions.size} von ${FlowMenuModel.MAX_ENTRIES}",
            style = MaterialTheme.typography.titleSmall,
        )
        FlowMenuModel.editorHints.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        actions.forEachIndexed { i, action ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}. ${action.label}", Modifier.weight(1f))
                TextButton(
                    onClick = { save(FlowMenuModel.move(actions, i, -1)) },
                    enabled = i > 0,
                    modifier = Modifier.semantics { contentDescription = "${action.label} nach oben schieben" },
                ) { Text("\u25B2") }
                TextButton(
                    onClick = { save(FlowMenuModel.move(actions, i, 1)) },
                    enabled = i < actions.size - 1,
                    modifier = Modifier.semantics { contentDescription = "${action.label} nach unten schieben" },
                ) { Text("\u25BC") }
                TextButton(
                    onClick = { save(FlowMenuModel.remove(actions, i)) },
                    modifier = Modifier.semantics { contentDescription = "${action.label} entfernen" },
                ) { Text("\u2715") }
            }
        }
        OutlinedButton(onClick = {
            FlowMenuModel.resetEntries(context)
            actions = FlowMenuModel.actions()
        }) { Text("Einträge zurücksetzen") }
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
            Text("Layout", Modifier.weight(1f))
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
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Beschriftung anzeigen", Modifier.weight(1f))
            Switch(checked = labels, onCheckedChange = {
                labels = it
                FlowMenuModel.setShowLabels(context, it)
            })
        }
        Text("Größe der Kugeln: $sizeDp dp")
        Slider(
            value = sizeDp.toFloat(),
            onValueChange = { sizeDp = it.toInt(); FlowMenuModel.setSizeDp(context, sizeDp) },
            valueRange = FlowMenuModel.SIZE_RANGE_DP.first.toFloat()..FlowMenuModel.SIZE_RANGE_DP.last.toFloat(),
        )
        Text("Radius (Abstand zum Button): $radiusDp dp")
        Slider(
            value = radiusDp.toFloat(),
            onValueChange = { radiusDp = it.toInt(); FlowMenuModel.setRadiusDp(context, radiusDp) },
            valueRange = FlowMenuModel.RADIUS_RANGE_DP.first.toFloat()..FlowMenuModel.RADIUS_RANGE_DP.last.toFloat(),
        )
        Text("Vorschau", style = MaterialTheme.typography.titleSmall)
        FlowMenuPreview(actions, labels, mode, sizeDp, radiusDp)
        OutlinedButton(onClick = {
            FlowMenuModel.reset(context)
            actions = FlowMenuModel.actions()
            labels = FlowMenuModel.showLabels()
            mode = FlowMenuModel.layoutMode()
            sizeDp = FlowMenuModel.sizeDp()
            radiusDp = FlowMenuModel.radiusDp()
        }) { Text("Auf Standard zurücksetzen") }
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
            .background(Color(0x22000000)),
    ) {
        Box(Modifier.size(boxDp.dp)) {
            Box(
                Modifier
                    .offset { androidx.compose.ui.unit.IntOffset(px - item, px - item) }
                    .size(itemDp.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF555555)),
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
