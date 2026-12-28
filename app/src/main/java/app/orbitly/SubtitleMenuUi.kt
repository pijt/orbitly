@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.orbitly

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/** Gespeicherte Untertitel-Darstellung (Farbe, Hintergrund). Größe liefert/speichert der Aufrufer. */
object SubtitleStyleStore {
    private const val PREFS = "subtitle_style"

    fun textColor(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt("sub_color", PlayerSettings.subtitleColor(context))

    fun background(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt("sub_background", SubtitleSupport.BACKGROUNDS[0].argb)

    fun save(context: Context, color: Int, background: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("sub_color", color).putInt("sub_background", background).apply()
    }

    /** Beim Start des Players aufrufen, damit die gespeicherte Darstellung gilt. */
    fun applyTo(context: Context, view: PlayerView) =
        PlayerTracks.applyStyle(view, textColor(context), background(context))
}

private fun displayName(context: Context, uri: Uri): String {
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0) ?: ""
        }
    } catch (_: Exception) { }
    return uri.lastPathSegment ?: ""
}

/**
 * Untertitel- und Tonspur-Menü (MX-Player-Stil) als Dialog. Nur anzeigen, solange es offen sein soll;
 * [onDismiss] schließt es.
 *
 * @param playerView  für Größe/Farbe/Hintergrund; null = Darstellung nicht änderbar
 * @param initialSize Start-Größe (Anteil der Bildhöhe), [onSizeChange] zum Speichern
 * @param onOffsetChange Rückmeldung des neuen Versatzes (ms), z. B. für eine Anzeige
 * @param showAudio   Tonspur-Abschnitt anzeigen
 * @param audioFirst  Tonspuren oben zeigen (Aufruf über „Ton“)
 * @param trackKey    Schlüssel zum Merken von Ton-/Untertitelwahl pro Datei; null = URI des Videos
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitleMenu(
    player: ExoPlayer,
    playerView: PlayerView?,
    onDismiss: () -> Unit = {},
    initialSize: Float = SubtitleSupport.DEFAULT_SIZE,
    onSizeChange: (Float) -> Unit = {},
    onOffsetChange: (Long) -> Unit = {},
    showAudio: Boolean = true,
    trackKey: String? = null,
    audioFirst: Boolean = false,
) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var size by remember { mutableFloatStateOf(initialSize) }
    var offset by remember { mutableLongStateOf(PlayerTracks.externalFor(player)?.offsetMs ?: 0L) }
    var color by remember { mutableStateOf(SubtitleStyleStore.textColor(context)) }
    var bg by remember { mutableStateOf(SubtitleStyleStore.background(context)) }
    var external by remember { mutableStateOf(PlayerTracks.externalFor(player)) }
    var stepMs by remember { mutableLongStateOf(SubtitleSupport.OFFSET_STEP_MS) }
    var charset by remember { mutableStateOf(PlayerTracks.externalFor(player)?.charset) }
    val video = player.currentMediaItem?.localConfiguration?.uri
    val candidates by produceState(emptyList<SubtitleSource>(), video) {
        value = if (video == null) emptyList()
        else withContext(Dispatchers.IO) { PlayerTracks.findCandidates(context, video) }
    }
    fun saveTracks() {
        val k = trackKey ?: video?.toString() ?: return
        PlayerTracks.saveChoice(context, player, k)
    }
    var busy by remember { mutableStateOf(false) }

    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) { tick++ }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val ext = displayName(context, uri).substringAfterLast('.', "srt")
            busy = true
            PlayerTracks.loadExternalSubtitleAsync(context, player, uri, ext, 0L, null) { ok ->
                busy = false
                if (ok) {
                    offset = 0L; onOffsetChange(0L); charset = null
                    external = PlayerTracks.externalFor(player)
                    saveTracks()
                } else {
                    Toast.makeText(context, READ_FAILED, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun changeOffset(steps: Int) {
        val ext = external ?: return
        offset = SubtitleSupport.stepOffset(offset, steps, stepMs)
        val wanted = offset
        PlayerTracks.loadExternalSubtitleAsync(context, player, ext.uri, ext.extension, wanted, charset) { ok ->
            if (!ok) Toast.makeText(context, READ_FAILED, Toast.LENGTH_LONG).show()
            external = PlayerTracks.externalFor(player)
        }
        onOffsetChange(offset)
    }

    fun changeCharset(name: String?) {
        charset = name
        val ext = external ?: return
        PlayerTracks.loadExternalSubtitleAsync(context, player, ext.uri, ext.extension, offset, name) { ok ->
            if (!ok) Toast.makeText(context, READ_FAILED, Toast.LENGTH_LONG).show()
            external = PlayerTracks.externalFor(player)
        }
    }

    fun loadCandidate(c: SubtitleSource) {
        PlayerTracks.loadExternalSubtitleAsync(context, player, c.uri, c.extension, 0L, charset) { ok ->
            if (ok) {
                offset = 0L; onOffsetChange(0L); external = PlayerTracks.externalFor(player); saveTracks()
            } else {
                Toast.makeText(context, READ_FAILED, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun changeStyle(c: Int, b: Int) {
        color = c; bg = b
        SubtitleStyleStore.save(context, c, b)
        playerView?.let { PlayerTracks.applyStyle(it, c, b) }
    }

    fun changeSize(steps: Int) {
        size = SubtitleSupport.stepSize(size, steps)
        playerView?.let { PlayerTracks.setSubtitleSize(it, size) }
        onSizeChange(size)
    }

    val audioSection: @Composable () -> Unit = {
        Heading("Tonspur", large = true)
        val audio = remember(tick) { PlayerTracks.audioTracks(player) }
        if (audio.isEmpty()) Text("Diese Datei hat keine Tonspur.", style = MaterialTheme.typography.bodyMedium)
        audio.forEach { o ->
            Item(o.label, selected = o.selected, enabled = o.supported) {
                PlayerTracks.select(player, o); saveTracks(); tick++
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
            // „Schließen“ steht fest unter der Liste und bleibt auch im Querformat erreichbar.
            Column(Modifier.padding(16.dp)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showAudio && audioFirst) audioSection()
                Heading("Untertitel", large = true)
                val subs = remember(tick) { PlayerTracks.subtitleTracks(player) }
                val enabled = remember(tick, bg, color, offset, external) { PlayerTracks.subtitlesEnabled(player) }
                Item("Aus", selected = !enabled) { PlayerTracks.setSubtitlesEnabled(player, false); saveTracks(); tick++ }
                subs.forEach { o ->
                    Item(o.label, selected = enabled && o.selected, enabled = o.supported) {
                        PlayerTracks.select(player, o); saveTracks(); tick++
                    }
                }
                if (subs.isEmpty()) Text(
                    "Dieses Video bringt keine Untertitel mit. Du kannst eine Untertitel-Datei laden.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(if (busy) "Lade Untertitel …" else "Untertitel-Datei laden …")
                }

                if (candidates.isNotEmpty()) {
                    Heading("Gefundene Dateien")
                    candidates.forEach { c ->
                        Item(
                            listOfNotNull(c.name, SubtitleSupport.languageName(c.language)).joinToString(" · "),
                            selected = external?.uri == c.uri,
                        ) { loadCandidate(c) }
                    }
                }
                Heading("Zeichensatz")
                Text("Nur ändern, wenn Umlaute in geladenen Dateien falsch aussehen.", style = MaterialTheme.typography.bodySmall)
                SubtitleSupport.CHARSETS.forEach { cs ->
                    Item(cs.label, selected = charset == cs.name) { changeCharset(cs.name) }
                }

                Stepper("Größe", "${Math.round(size * 1000f) / 10f} %".replace('.', ','), { changeSize(-1) }, { changeSize(1) })
                Stepper(
                    "Versatz", SubtitleSupport.formatOffset(offset),
                    { changeOffset(-1) }, { changeOffset(1) }, enabled = external != null,
                )

                Text(
                    if (external != null) "+ zeigt die Untertitel später, − früher."
                    else "Der Versatz lässt sich nur bei geladenen Untertitel-Dateien ändern.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Schrittweite für den Versatz", style = MaterialTheme.typography.labelLarge)
                FlowRow {
                    SubtitleSupport.OFFSET_STEPS_MS.forEach { ms ->
                        TextButton(onClick = { stepMs = ms }, modifier = Modifier.heightIn(min = 48.dp).semantics { selected = stepMs == ms }) { Text(if (stepMs == ms) "✓ $ms ms" else "$ms ms") }
                    }
                }

                Heading("Farbe")
                Swatches(SubtitleSupport.TEXT_COLORS, color) { changeStyle(it, bg) }
                Heading("Hintergrund")
                Swatches(SubtitleSupport.BACKGROUNDS, bg) { changeStyle(color, it) }

                if (showAudio && !audioFirst) audioSection()
            }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text("Schließen") }
            }
        }
    }
}

private const val READ_FAILED =
    "Die Untertitel konnten nicht gelesen werden. Unterstützt werden SRT, VTT, ASS, SSA, SUB und SMI."

@Composable
private fun Heading(text: String, large: Boolean = false) {
    Text(
        text,
        style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = if (large) 8.dp else 0.dp).semantics { heading() },
    )
}

@Composable
private fun Item(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (selected) "✓" else "", modifier = Modifier.widthIn(min = 24.dp))
        Text(
            label, style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        )
    }
}

@Composable
private fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        TextButton(
            onClick = onMinus, enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$label verringern" },
        ) { Text("−") }
        Text(value, style = MaterialTheme.typography.bodyLarge)
        TextButton(
            onClick = onPlus, enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$label erhöhen" },
        ) { Text("+") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(options: List<SubtitleSupport.NamedColor>, selected: Int, onPick: (Int) -> Unit) {
    // Bricht um: sechs Farben passen auf schmalen Displays nicht in eine Zeile.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o ->
            val isSel = o.argb == selected
            Box(
                Modifier.size(48.dp)
                    .selectable(selected = isSel, role = Role.RadioButton) { onPick(o.argb) }
                    .padding(8.dp).clip(CircleShape)
                    .semantics { contentDescription = o.name }
                    .background(Color.Gray)
                    .padding(2.dp).clip(CircleShape)
                    .background(if ((o.argb ushr 24) == 0) Color.DarkGray else Color(o.argb)),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    isSel -> Text("✓", color = if ((o.argb and 0xFFFFFF) == 0) Color.White else Color.Black)
                    o.argb == 0x99000000.toInt() -> Text("½", color = Color.White)
                    (o.argb ushr 24) == 0 -> Text("∅", color = Color.White)
                }
            }
        }
    }
}
