package app.orbitly

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.SliderDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import android.os.SystemClock
import android.widget.Toast
import kotlinx.coroutines.delay

fun formatPlayerTime(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000).toInt()
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

/** Kleine Gruppenüberschrift im Player-Menü. */
@Composable
private fun MenuGroupHeader(title: String) {
    Text(
        title,
        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
        color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).semantics { heading() },
    )
}

/** Weiße Schrift auf der dunklen Steuerleiste: über jedem Video lesbar, unabhängig von der Akzentfarbe. */
@Composable
internal fun playerBarButtonColors(): ButtonColors = ButtonDefaults.textButtonColors(
    contentColor = Color.White,
    disabledContentColor = Color.White.copy(alpha = 0.45f),
)

/** Mindestgröße der Symbolknöpfe (48 dp, mit Einhandbedienung 56 dp). */
private val LocalPlayerButtonMin = compositionLocalOf { 48.dp }

/** Symbolknopf mit Beschreibung für TalkBack und mindestens 48 dp Trefferfläche. */
@Composable
private fun PlayerIconButton(
    desc: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    state: String? = null,
    colors: ButtonColors = playerBarButtonColors(),
    symbol: @Composable () -> Unit,
) {
    val minSize = LocalPlayerButtonMin.current
    TextButton(
        onClick = onClick,
        enabled = enabled,
        colors = colors,
        modifier = Modifier.sizeIn(minWidth = minSize, minHeight = minSize).semantics {
            contentDescription = desc
            if (state != null) stateDescription = state
        },
    ) { symbol() }
}

/**
 * Steuerleiste wie MX Player. Arbeitet gegen ein vorhandenes Player-Objekt (ExoPlayer ist ein Player).
 * Bei [locked] wird nur noch der Entsperren-Knopf gezeigt.
 *
 * Neu (alle optional, alter Aufruf bleibt gültig): Titelzeile oben mit [title]/[onBack] und Schnellmenü;
 * Seitenverhältnis ([aspectLabel]/[onAspectClick]), Ton/Untertitel ([onAudioClick]/[onSubtitleClick]);
 * [onHud] meldet Tempo-Änderungen für die Einblendung ([PlayerHudOverlay]).
 * [onBusyChange] meldet, ob gerade ein Menü offen ist oder die Zeitleiste gezogen wird (dann nicht ausblenden).
 * Der Schlaf-Timer pausiert den Player nach Ablauf und meldet Änderungen über [onSleepChange].
 */
@Composable
fun PlayerControls(
    player: Player,
    locked: Boolean,
    onLockChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    onBack: (() -> Unit)? = null,
    aspectLabel: String? = null,
    onAspectClick: (() -> Unit)? = null,
    onAudioClick: (() -> Unit)? = null,
    onSubtitleClick: (() -> Unit)? = null,
    onHud: ((PlayerHudState) -> Unit)? = null,
    onSleepChange: ((Int?) -> Unit)? = null,
    features: PlayerFeatureState? = null,
    onInfoClick: (() -> Unit)? = null,
    onSettingsChanged: (() -> Unit)? = null,
    handSide: HandSide = HandSide.OFF,
    onBusyChange: ((Boolean) -> Unit)? = null,
) {
    val btn = PlayerHomeLogic.buttonMinDp(handSide).dp
    val ownFeatures = remember { PlayerFeatureState() }
    val fs = features ?: ownFeatures
    var position by remember { mutableStateOf(0L) }
    var duration by remember { mutableStateOf(0L) }
    var playing by remember { mutableStateOf(PlayerPlayPause.showsPause(player)) }
    var speed by remember { mutableStateOf(player.playbackParameters.speed) }
    var seeking by remember { mutableStateOf(false) }
    var seekValue by remember { mutableStateOf(0f) }
    var playlistOpen by remember { mutableStateOf(false) }
    var shuffle by remember { mutableStateOf(player.shuffleModeEnabled) }
    var repeat by remember { mutableStateOf(player.repeatMode) }
    var seekStart by remember { mutableStateOf(0L) }
    var playlistRev by remember { mutableStateOf(0) }
    var speedMenu by remember { mutableStateOf(false) }
    var quickMenu by remember { mutableStateOf(false) }
    var menuPage by remember { mutableStateOf("main") }
    var showRemaining by remember { mutableStateOf(true) }
    var chapters by remember { mutableStateOf<List<PlayerChapter>>(emptyList()) }
    var chapterTracks by remember { mutableStateOf<androidx.media3.common.Tracks?>(null) }
    var quickSettings by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            player.currentTracks.let { if (it !== chapterTracks) { chapterTracks = it; chapters = ChapterSource.fromTracks(it) } }
            duration = player.duration.takeIf { it > 0 } ?: 0L
            playing = PlayerPlayPause.showsPause(player)
            speed = player.playbackParameters.speed
            shuffle = player.shuffleModeEnabled
            repeat = player.repeatMode
            // Ohne von außen übergebenen Zustand tickt die Leiste selbst; sonst tickt der Aufrufer (H).
            if (features == null && fs.tick(player)) onSleepChange?.invoke(null)
            delay(250)
        }
    }

    fun setSpeed(s: Float) {
        player.setPlaybackSpeed(s)
        onHud?.invoke(PlayerHudLogic.speed(s))
    }

    // Solange etwas offen ist oder gezogen wird, darf die Leiste nicht verschwinden (sie nähme das Menü mit).
    val busy = quickMenu || speedMenu || playlistOpen || quickSettings || seeking
    val busyCallback by rememberUpdatedState(onBusyChange)
    LaunchedEffect(busy) { busyCallback?.invoke(busy) }
    DisposableEffect(Unit) { onDispose { busyCallback?.invoke(false) } }

    // Das Menü liegt oben; mit Einhandbedienung stattdessen in der unteren Leiste (Daumen).
    val menuButton: @Composable () -> Unit = {
        TextButton(onClick = { menuPage = "main"; quickMenu = true }, colors = playerBarButtonColors(), modifier = Modifier.sizeIn(minWidth = btn, minHeight = btn).semantics { contentDescription = "Menü öffnen" }) {
            Text("Menü")
            DropdownMenu(expanded = quickMenu, onDismissRequest = { quickMenu = false }) {
                when (menuPage) {
                    "sleep" -> {
                        MenuGroupHeader("Schlaf-Timer: Wiedergabe anhalten nach")
                        DropdownMenuItem(
                            text = { Text("Aus") },
                            onClick = {
                                fs.sleepEnd = null; onSleepChange?.invoke(null); quickMenu = false
                                onHud?.invoke(PlayerHudState(HudKind.INFO, "Schlaf-Timer aus"))
                            },
                        )
                        PlayerHudLogic.SLEEP_MINUTES.forEach { m ->
                            DropdownMenuItem(
                                text = { Text(PlayerHudLogic.sleepLabel(m)) },
                                onClick = {
                                    fs.sleepEnd = PlayerHudLogic.sleepEnd(SystemClock.elapsedRealtime(), m)
                                    onSleepChange?.invoke(m)
                                    quickMenu = false
                                },
                            )
                        }
                    }
                    "chapters" -> {
                        MenuGroupHeader("Kapitel")
                        val cur = ChapterLogic.currentIndex(chapters, position)
                        chapters.forEachIndexed { i, c ->
                            DropdownMenuItem(
                                text = { Text((if (i == cur) "\u2713 " else "") + ChapterLogic.label(i, c)) },
                                onClick = { player.seekTo(c.startMs); quickMenu = false },
                                modifier = Modifier.semantics { selected = i == cur },
                            )
                        }
                    }
                    else -> {
                        // Gruppiert: Navigation, Bild und Ton, Einstellungen, Info.
                        if (chapters.isNotEmpty()) {
                            MenuGroupHeader("Navigation")
                            DropdownMenuItem(
                                text = { Text("Kapitel (${chapters.size})") },
                                onClick = { menuPage = "chapters" },
                            )
                        }
                        if (onAspectClick != null || onAudioClick != null || onSubtitleClick != null) MenuGroupHeader("Bild und Ton")
                        if (onAspectClick != null) DropdownMenuItem(
                            text = { Text("Seitenverhältnis" + (aspectLabel?.let { " ($it)" } ?: "")) },
                            onClick = { onAspectClick(); quickMenu = false },
                        )
                        if (onAudioClick != null) DropdownMenuItem(
                            text = { Text("Ton") },
                            onClick = { onAudioClick(); quickMenu = false },
                        )
                        if (onSubtitleClick != null) DropdownMenuItem(
                            text = { Text("Untertitel") },
                            onClick = { onSubtitleClick(); quickMenu = false },
                        )
                        MenuGroupHeader("Wiedergabe")
                        DropdownMenuItem(
                            text = { Text("Schlaf-Timer (" + PlayerHudLogic.sleepRemainingLabel(fs.sleepEnd, SystemClock.elapsedRealtime()) + ")") },
                            onClick = { menuPage = "sleep" },
                        )
                        DropdownMenuItem(
                            text = { Text("Wiedergabe-Einstellungen") },
                            onClick = { quickSettings = true; quickMenu = false },
                        )
                        SettingsJumpMenuItem(SettingsSection.PLAYER) { quickMenu = false }
                        if (onInfoClick != null) {
                            MenuGroupHeader("Datei")
                            DropdownMenuItem(
                                text = { Text("Informationen") },
                                onClick = { onInfoClick(); quickMenu = false },
                            )
                        }
                    }
                }
            }
        }
    }

    if (locked) {
        Row(modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { onLockChange(false) }, colors = playerBarButtonColors(), modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 56.dp)) { Text("Entsperren") }
        }
        return
    }

    Column(modifier.fillMaxWidth().padding(8.dp)) {
        // Oben: Titel und Schnellmenü (nur wenn Titel oder Menü-Funktionen übergeben wurden)
        if (title != null || onBack != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) PlayerIconButton("Zurück", onBack) { Text("<") }
                Text(title.orEmpty(), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
                if (!handSide.oneHand) menuButton()
            }
        }
        // Zeit-Blase beim Ziehen der Zeitleiste
        if (seeking) {
            Text(
                PlayerHudLogic.seekBubble(seekStart, seekValue.toLong()),
                color = Color.White,
                modifier = Modifier.align(Alignment.CenterHorizontally)
                    .background(Color(0xAA000000), RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        // Unten: Zeit, Suchleiste, Restzeit
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(formatPlayerTime(if (seeking) seekValue.toLong() else position), color = Color.White)
            Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                Slider(
                    // Ohne bekannte Dauer (Laden, Live) würde jede Berührung an den Anfang springen.
                    enabled = duration > 0,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color(0x66FFFFFF),
                    ),
                    value = (if (seeking) seekValue else position.toFloat()),
                    onValueChange = { if (!seeking) seekStart = position; seeking = true; seekValue = it },
                    onValueChangeFinished = { player.seekTo(seekValue.toLong()); seeking = false },
                    valueRange = 0f..(if (duration > 0) duration.toFloat() else 1f),
                    modifier = Modifier.fillMaxWidth().semantics {
                        contentDescription = "Zeitleiste"
                        stateDescription = PlayerHudLogic.seekStateDescription(if (seeking) seekValue.toLong() else position, duration)
                    },
                )
                // Kapitelstriche (Näherung: Slider-Rand von 10 dp je Seite)
                val ticks = ChapterLogic.tickFractions(chapters, duration)
                if (ticks.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
                    val pad = 10.dp.toPx()
                    val w = size.width - 2 * pad
                    ticks.forEach { f ->
                        val x = pad + f * w
                        drawLine(Color.White, Offset(x, size.height * 0.3f), Offset(x, size.height * 0.7f), strokeWidth = 2.dp.toPx())
                    }
                }
            }
            Text(
                if (showRemaining) PlayerHudLogic.remaining(if (seeking) seekValue.toLong() else position, duration)
                else if (duration > 0) formatPlayerTime(duration) else "--:--",
                color = Color.White,
                modifier = Modifier
                    .clickable(onClickLabel = "Restzeit oder Gesamtzeit umschalten") { showRemaining = !showRemaining }
                    .semantics { if (duration > 0) stateDescription = if (showRemaining) "Restzeit" else "Gesamtzeit" }
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .wrapContentHeight(),
            )
        }
        // Einhand rechts: Leiste startet am rechten Ende (Daumen); links: am linken Ende.
        val barScroll = rememberScrollState()
        LaunchedEffect(handSide, barScroll.maxValue > 0) {
            if (PlayerHomeLogic.scrollToEnd(handSide)) barScroll.scrollTo(barScroll.maxValue) else barScroll.scrollTo(0)
        }
        // Wiedergabe/Pause steht fest neben der Leiste, damit der wichtigste Knopf nie weggescrollt ist.
        val playButton: @Composable () -> Unit = {
            PlayerIconButton(if (playing) "Pause" else "Wiedergabe", { playing = PlayerPlayPause.toggle(player) }) {
                Text(if (playing) "\u23F8" else "\u25B6")
            }
        }
        CompositionLocalProvider(LocalPlayerButtonMin provides btn) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (handSide != HandSide.RIGHT) playButton()
        Row(
            Modifier.weight(1f).horizontalScroll(barScroll).semantics { isTraversalGroup = true },
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val menuBelow = handSide.oneHand && (title != null || onBack != null)
            if (menuBelow && handSide == HandSide.LEFT) menuButton()
            PlayerIconButton("Bedienung sperren", { onLockChange(true) }) { Text("\uD83D\uDD12") }
            PlayerIconButton("A-B-Schleife", {
                val next = fs.loop.next(player.currentPosition)
                val more = if (next.startMs != null && !next.active) " – noch einmal tippen setzt das Ende B" else ""
                Toast.makeText(context, AbLoopHint.text(after = next) + more, Toast.LENGTH_SHORT).show()
                fs.loop = next
            }, state = when {
                fs.loop.active -> "ein"
                fs.loop.startMs != null -> "Anfang gesetzt, Ende fehlt"
                else -> "aus"
            }) {
                Text(
                    when {
                        fs.loop.active -> "A-B \u2713"
                        fs.loop.startMs != null -> "B?"
                        else -> "A-B"
                    },
                )
            }
            PlayerIconButton("Zufallswiedergabe", {
                shuffle = !player.shuffleModeEnabled
                player.shuffleModeEnabled = shuffle
                onHud?.invoke(PlayerHudState(HudKind.INFO, if (shuffle) "Zufallswiedergabe ein" else "Zufallswiedergabe aus"))
            }, state = if (shuffle) "ein" else "aus") {
                Text(if (shuffle) "\u21C4\u2713" else "\u21C4")
            }
            if (chapters.isNotEmpty()) PlayerIconButton("Vorheriges Kapitel", {
                ChapterLogic.previousStart(chapters, player.currentPosition)?.let { player.seekTo(it) } ?: player.seekTo(0L)
            }) { Text("\u23EA") }
            PlayerIconButton("Vorheriger Titel", { player.seekToPreviousMediaItem() }, player.hasPreviousMediaItem()) { Text("\u23EE") }
            PlayerIconButton("Nächster Titel", { player.seekToNextMediaItem() }, player.hasNextMediaItem()) { Text("\u23ED") }
            if (chapters.isNotEmpty()) PlayerIconButton("Nächstes Kapitel", {
                ChapterLogic.nextStart(chapters, player.currentPosition)?.let { player.seekTo(it) }
            }, ChapterLogic.nextStart(chapters, position) != null) { Text("\u23E9") }
            PlayerIconButton("Wiederholen", {
                player.repeatMode = when (player.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
                repeat = player.repeatMode
                onHud?.invoke(PlayerHudState(HudKind.INFO, "Wiederholen: " + repeatLabel(repeat)))
            }, state = repeatLabel(repeat)) {
                Text(when (repeat) { Player.REPEAT_MODE_ALL -> "\uD83D\uDD01"; Player.REPEAT_MODE_ONE -> "\uD83D\uDD02"; else -> "\u21BB" })
            }
            if (player.mediaItemCount > 1) PlayerIconButton("Playlist anzeigen", { playlistOpen = true }) { Text("\u2630") }
            if (onAspectClick != null) PlayerIconButton("Seitenverhältnis ändern", onAspectClick) { Text("\u25AD") }
            // Tempo nur hier: Feinschritte und Stufenliste in einem Menü
            PlayerIconButton("Tempo " + PlayerHudLogic.formatSpeed(speed), { speedMenu = true }) {
                Text(PlayerHudLogic.formatSpeed(speed))
                DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Langsamer (-0,05)") },
                        onClick = { setSpeed(PlayerHudLogic.fineStep(speed, false)) },
                    )
                    DropdownMenuItem(
                        text = { Text("Schneller (+0,05)") },
                        onClick = { setSpeed(PlayerHudLogic.fineStep(speed, true)) },
                    )
                    PlayerHudLogic.SPEEDS.forEach { s ->
                        DropdownMenuItem(
                            text = { Text((if (s == speed) "\u2713 " else "") + PlayerHudLogic.formatSpeed(s)) },
                            onClick = { setSpeed(s); speedMenu = false },
                            modifier = Modifier.semantics { selected = s == speed },
                        )
                    }
                }
            }
            if (menuBelow && handSide == HandSide.RIGHT) menuButton()
        }
        if (handSide == HandSide.RIGHT) playButton()
        }
        }
    }
    if (quickSettings) {
        PlayerQuickSettingsDialog(context, onChanged = { onSettingsChanged?.invoke() }, onDismiss = { quickSettings = false })
    }
    if (playlistOpen) {
        AlertDialog(
            onDismissRequest = { playlistOpen = false },
            confirmButton = { TextButton(onClick = { playlistOpen = false }) { Text("Schließen") } },
            title = { Text("Playlist") },
            text = {
                LazyColumn {
                    items(player.mediaItemCount + 0 * playlistRev) { i ->
                        val item = player.getMediaItemAt(i)
                        val label = PlayerHudLogic.playlistLabel(
                            item.mediaMetadata.title, rememberPlayerName(item.localConfiguration?.uri), i,
                        )
                        val dur = PlayerHudLogic.playlistDurationLabel(
                            item.mediaMetadata.durationMs ?: if (i == player.currentMediaItemIndex) player.duration else null,
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                (if (i == player.currentMediaItemIndex) "\u25B6 " else "") + label,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable {
                                    player.seekTo(i, 0L)
                                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                                    player.play(); playlistOpen = false
                                }.semantics { selected = i == player.currentMediaItemIndex }.padding(vertical = 12.dp),
                            )
                            if (dur.isNotEmpty()) Text(dur, modifier = Modifier.padding(horizontal = 8.dp))
                            PlayerIconButton("Aus Playlist entfernen: $label", {
                                if (PlayerHudLogic.canRemoveFromPlaylist(player.mediaItemCount)) {
                                    player.removeMediaItem(i); playlistRev++
                                }
                            }, PlayerHudLogic.canRemoveFromPlaylist(player.mediaItemCount), colors = ButtonDefaults.textButtonColors()) { Text("\u2715") }
                        }
                    }
                }
            },
        )
    }
}

/** Zustand der Wiederholung in Worten. */
private fun repeatLabel(mode: Int): String = when (mode) {
    Player.REPEAT_MODE_ALL -> "alle"
    Player.REPEAT_MODE_ONE -> "ein Titel"
    else -> "aus"
}

/** Schnellzugriff auf Wiedergabe-Einstellungen: schreibt in dieselben Einstellungen wie die App-Einstellungen. */
@Composable
fun PlayerQuickSettingsDialog(context: android.content.Context, onChanged: () -> Unit, onDismiss: () -> Unit) {
    val store = remember { PlayerStore(context) }
    var resume by remember { mutableStateOf(store.resumeEnabled) }
    var bg by remember { mutableStateOf(store.backgroundAudio) }
    var end by remember { mutableStateOf(PlayerSettings.endBehavior(context)) }
    var step by remember { mutableStateOf(PlayerSettings.seekStepSeconds(context)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
        title = { Text("Wiedergabe-Einstellungen") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SwitchRow("An letzter Position fortsetzen", resume) { resume = it; store.resumeEnabled = it; onChanged() }
                SwitchRow("Hintergrund-Wiedergabe", bg) { bg = it; store.backgroundAudio = it; onChanged() }
                TextButton(onClick = {
                    end = PlayerHudLogic.cycle(EndBehavior.entries, end); PlayerSettings.setEndBehavior(context, end); onChanged()
                }) { Text("Am Ende: " + PlayerSettingsLogic.endBehaviorLabel(end)) }
                TextButton(onClick = {
                    step = PlayerHudLogic.cycle(PlayerSettingsLogic.SEEK_STEPS_S, step); PlayerSettings.setSeekStepSeconds(context, step); onChanged()
                }) { Text("Sprungweite: $step s") }
            }
        },
    )
}

/** Kurzer Hinweis beim Setzen von A bzw. B der A-B-Schleife (rein, testbar). */
object AbLoopHint {
    fun text(after: AbLoop): String = when {
        after.startMs == null -> "Schleife aus"
        after.endMs != null -> "B gesetzt: " + FloatingPlayerLogic.formatTime(ms = after.endMs)
        else -> "A gesetzt: " + FloatingPlayerLogic.formatTime(ms = after.startMs)
    }
}
