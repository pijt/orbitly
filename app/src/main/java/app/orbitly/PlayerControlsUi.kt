package app.orbitly

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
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
 * [onSeekBy] (Sprung um ±[seekStepMs]), [onRotate], [onPopup] und [onPip] gehören zur Leiste, wenn sie übergeben
 * werden; der Aufrufer zeigt dafür dann keine eigenen Knöpfe.
 *
 * Hochformat: Titel, Zeitleiste, Knopfzeilen. Querformat: nur Zeitleiste und eine Knopfzeile ([PlayerBarLogic]);
 * alles, was dort nicht steht, liegt in „Mehr“.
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
    seekStepMs: Long = 10_000L,
    onSeekBy: ((Long) -> Unit)? = null,
    onRotate: (() -> Unit)? = null,
    onPopup: (() -> Unit)? = null,
    onPip: (() -> Unit)? = null,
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

    /** Springen, das auch nach einem Fehler wirkt. */
    fun seekTo(ms: Long) {
        player.seekTo(ms)
        PlayerPlayPause.wake(player)
    }

    fun previousChapter() = seekTo(ChapterLogic.previousStart(chapters, player.currentPosition) ?: 0L)
    fun nextChapter() { ChapterLogic.nextStart(chapters, player.currentPosition)?.let { seekTo(it) } }
    fun previousTitle() { player.seekToPreviousMediaItem(); PlayerPlayPause.wake(player) }
    fun nextTitle() { player.seekToNextMediaItem(); PlayerPlayPause.wake(player) }

    fun stepLoop() {
        val next = fs.loop.next(player.currentPosition)
        val more = if (next.startMs != null && !next.active) " – noch einmal tippen setzt das Ende B" else ""
        Toast.makeText(context, AbLoopHint.text(after = next) + more, Toast.LENGTH_SHORT).show()
        fs.loop = next
    }

    fun toggleShuffle() {
        shuffle = !player.shuffleModeEnabled
        player.shuffleModeEnabled = shuffle
        onHud?.invoke(PlayerHudState(HudKind.INFO, if (shuffle) "Zufallswiedergabe ein" else "Zufallswiedergabe aus"))
    }

    fun cycleRepeat() {
        player.repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        repeat = player.repeatMode
        onHud?.invoke(PlayerHudState(HudKind.INFO, "Wiederholen: " + repeatLabel(repeat)))
    }

    val loopState = when {
        fs.loop.active -> "ein"
        fs.loop.startMs != null -> "Anfang gesetzt, Ende fehlt"
        else -> "aus"
    }
    val stepS = (seekStepMs / 1000L).toInt()
    val configuration = LocalConfiguration.current
    val flat = PlayerBarLogic.flat(configuration.screenWidthDp, configuration.screenHeightDp)

    fun setSpeed(s: Float) {
        player.setPlaybackSpeed(s)
        onHud?.invoke(PlayerHudLogic.speed(s))
    }

    // Beim Drehen des Geräts liegen die Menüs an anderer Stelle: schließen, statt unsichtbar offen zu bleiben.
    LaunchedEffect(flat) { quickMenu = false; speedMenu = false }

    // Solange etwas offen ist oder gezogen wird, darf die Leiste nicht verschwinden (sie nähme das Menü mit).
    val busy = quickMenu || speedMenu || playlistOpen || quickSettings || seeking
    val busyCallback by rememberUpdatedState(onBusyChange)
    LaunchedEffect(busy) { busyCallback?.invoke(busy) }
    DisposableEffect(Unit) { onDispose { busyCallback?.invoke(false) } }

    val speedItems: @Composable () -> Unit = {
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
                onClick = { setSpeed(s); speedMenu = false; quickMenu = false },
                modifier = Modifier.semantics { selected = s == speed },
            )
        }
    }

    // Das Menü liegt oben; mit Einhandbedienung stattdessen in der unteren Leiste (Daumen).
    // [shown] = Knöpfe, die im Querformat schon in der Zeile stehen; null = Hochformat (dort stehen alle Tasten in den Zeilen).
    val menuButton: @Composable (Set<PlayerBarItem>?) -> Unit = { shown ->
        TextButton(onClick = { menuPage = "main"; quickMenu = true }, colors = playerBarButtonColors(), modifier = Modifier.sizeIn(minWidth = btn, minHeight = btn).semantics { contentDescription = if (shown == null) "Menü öffnen" else "Mehr" }) {
            Text(if (shown == null) "Menü" else "Mehr", maxLines = 1)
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
                    "speed" -> {
                        MenuGroupHeader("Tempo")
                        speedItems()
                    }
                    "chapters" -> {
                        MenuGroupHeader("Kapitel")
                        val cur = ChapterLogic.currentIndex(chapters, position)
                        chapters.forEachIndexed { i, c ->
                            DropdownMenuItem(
                                text = { Text((if (i == cur) "\u2713 " else "") + ChapterLogic.label(i, c)) },
                                onClick = { seekTo(c.startMs); quickMenu = false },
                                modifier = Modifier.semantics { selected = i == cur },
                            )
                        }
                    }
                    else -> {
                        // Gruppiert: Navigation, Bild und Ton, Einstellungen, Info.
                        fun hidden(item: PlayerBarItem) = shown != null && item !in shown
                        if (shown != null && !title.isNullOrBlank()) {
                            Text(
                                title,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 280.dp).padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }
                        val several = player.mediaItemCount > 1
                        val seekHidden = onSeekBy != null && hidden(PlayerBarItem.SEEK_BACK)
                        val titlesHidden = several && hidden(PlayerBarItem.PREVIOUS)
                        val playlistHere = several && shown != null
                        if (chapters.isNotEmpty() || seekHidden || playlistHere) MenuGroupHeader("Navigation")
                        if (seekHidden && onSeekBy != null) {
                            DropdownMenuItem(
                                text = { Text(PlayerHudLogic.jumpDescription(seconds = stepS, forward = false)) },
                                onClick = { onSeekBy(-seekStepMs); PlayerPlayPause.wake(player) },
                            )
                            DropdownMenuItem(
                                text = { Text(PlayerHudLogic.jumpDescription(seconds = stepS, forward = true)) },
                                onClick = { onSeekBy(seekStepMs); PlayerPlayPause.wake(player) },
                            )
                        }
                        if (titlesHidden) {
                            DropdownMenuItem(
                                text = { Text("Vorheriger Titel") },
                                enabled = player.hasPreviousMediaItem(),
                                onClick = { previousTitle(); quickMenu = false },
                            )
                            DropdownMenuItem(
                                text = { Text("Nächster Titel") },
                                enabled = player.hasNextMediaItem(),
                                onClick = { nextTitle(); quickMenu = false },
                            )
                        }
                        if (playlistHere) DropdownMenuItem(
                            text = { Text("Playlist anzeigen") },
                            onClick = { playlistOpen = true; quickMenu = false },
                        )
                        if (chapters.isNotEmpty()) {
                            if (shown != null) {
                                DropdownMenuItem(
                                    text = { Text("Vorheriges Kapitel") },
                                    onClick = { previousChapter() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Nächstes Kapitel") },
                                    enabled = ChapterLogic.nextStart(chapters, position) != null,
                                    onClick = { nextChapter() },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Kapitel (${chapters.size})") },
                                onClick = { menuPage = "chapters" },
                            )
                        }
                        if (onAspectClick != null || onAudioClick != null || onSubtitleClick != null ||
                            (shown != null && (onRotate != null || onPopup != null || onPip != null))
                        ) MenuGroupHeader("Bild und Ton")
                        if (onAspectClick != null) DropdownMenuItem(
                            text = { Text("Seitenverhältnis" + (aspectLabel?.let { " ($it)" } ?: "")) },
                            onClick = { onAspectClick(); quickMenu = false },
                        )
                        if (onAudioClick != null) DropdownMenuItem(
                            text = { Text("Ton") },
                            onClick = { onAudioClick(); quickMenu = false },
                        )
                        if (onSubtitleClick != null && (shown == null || hidden(PlayerBarItem.SUBTITLE))) DropdownMenuItem(
                            text = { Text("Untertitel") },
                            onClick = { onSubtitleClick(); quickMenu = false },
                        )
                        if (shown != null) {
                            if (onRotate != null && hidden(PlayerBarItem.ROTATE)) DropdownMenuItem(
                                text = { Text("Drehen") },
                                onClick = { onRotate(); quickMenu = false },
                            )
                            if (onPopup != null) DropdownMenuItem(
                                text = { Text("Pop-up") },
                                onClick = { quickMenu = false; onPopup() },
                            )
                            if (onPip != null) DropdownMenuItem(
                                text = { Text("Bild-in-Bild") },
                                onClick = { quickMenu = false; onPip() },
                            )
                        }
                        MenuGroupHeader("Wiedergabe")
                        if (shown != null) {
                            if (hidden(PlayerBarItem.SPEED)) DropdownMenuItem(
                                text = { Text("Tempo (" + PlayerHudLogic.formatSpeed(speed) + ")") },
                                onClick = { menuPage = "speed" },
                            )
                            // Bleibt offen: der Eintrag zeigt sofort den neuen Zustand.
                            DropdownMenuItem(
                                text = { Text("Wiederholen (" + repeatLabel(repeat) + ")") },
                                onClick = { cycleRepeat() },
                            )
                            DropdownMenuItem(
                                text = { Text("Zufallswiedergabe (" + (if (shuffle) "ein" else "aus") + ")") },
                                onClick = { toggleShuffle() },
                            )
                            // Nach dem Anfang A steht der Knopf für das Ende B in der Zeile.
                            if (hidden(PlayerBarItem.AB_LOOP)) DropdownMenuItem(
                                text = { Text("A-B-Schleife ($loopState)") },
                                onClick = { stepLoop(); quickMenu = false },
                            )
                            if (hidden(PlayerBarItem.LOCK)) DropdownMenuItem(
                                text = { Text("Bedienung sperren") },
                                onClick = { quickMenu = false; onLockChange(true) },
                            )
                        }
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

    // Dieselben Knöpfe für Hoch- und Querformat.
    // Wiedergabe/Pause steht fest neben der Leiste, damit der wichtigste Knopf nie weggescrollt ist.
    val playButton: @Composable () -> Unit = {
        PlayerIconButton(if (playing) "Pause" else "Wiedergabe", { playing = PlayerPlayPause.toggle(player) }) {
            Text(if (playing) "\u23F8" else "\u25B6")
        }
    }
    val lockButton: @Composable () -> Unit = {
        PlayerIconButton("Bedienung sperren", { onLockChange(true) }) { Text("\uD83D\uDD12") }
    }
    val loopButton: @Composable () -> Unit = {
        PlayerIconButton("A-B-Schleife", { stepLoop() }, state = loopState) {
            Text(
                when {
                    fs.loop.active -> "A-B \u2713"
                    fs.loop.startMs != null -> "B?"
                    else -> "A-B"
                },
                maxLines = 1,
            )
        }
    }
    val previousButton: @Composable () -> Unit = {
        PlayerIconButton("Vorheriger Titel", { previousTitle() }, player.hasPreviousMediaItem()) { Text("\u23EE") }
    }
    val nextButton: @Composable () -> Unit = {
        PlayerIconButton("Nächster Titel", { nextTitle() }, player.hasNextMediaItem()) { Text("\u23ED") }
    }
    val speedButton: @Composable () -> Unit = {
        PlayerIconButton("Tempo " + PlayerHudLogic.formatSpeed(speed), { speedMenu = true }) {
            Text(PlayerHudLogic.formatSpeed(speed), maxLines = 1)
            DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) { speedItems() }
        }
    }
    val seekButton: @Composable (Boolean, String) -> Unit = { forward, label ->
        PlayerIconButton(PlayerHudLogic.jumpDescription(seconds = stepS, forward = forward), {
            onSeekBy?.invoke(if (forward) seekStepMs else -seekStepMs)
            PlayerPlayPause.wake(player)
        }) { Text(label, maxLines = 1) }
    }
    val rotateButton: @Composable () -> Unit = {
        PlayerIconButton("Drehen", { onRotate?.invoke() }) { Text("Drehen", maxLines = 1) }
    }

    Column(modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (flat) 0.dp else 8.dp)) {
        // Oben: Titel und Schnellmenü (nur wenn Titel oder Menü-Funktionen übergeben wurden)
        if (!flat && (title != null || onBack != null)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) PlayerIconButton("Zurück", onBack) { Text("<") }
                Text(title.orEmpty(), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
                if (!handSide.oneHand) menuButton(null)
            }
        }
        // Zeit-Blase beim Ziehen der Zeitleiste
        // (im Querformat stattdessen als Einblendung im Bild, damit die Leiste flach bleibt).
        if (seeking && !(flat && onHud != null)) {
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
                    onValueChange = {
                        if (!seeking) seekStart = position
                        seeking = true; seekValue = it
                        if (flat) onHud?.invoke(PlayerHudLogic.seek(it.toLong() - seekStart, it.toLong()))
                    },
                    onValueChangeFinished = { seekTo(seekValue.toLong()); seeking = false },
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
        CompositionLocalProvider(LocalPlayerButtonMin provides btn) {
        if (flat) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale
            val min = btn.value
            val offered = buildSet {
                // Ist der Anfang A gesetzt, muss das Ende B mit einem Tipp zu treffen sein.
                if (fs.loop.startMs != null) add(PlayerBarItem.AB_LOOP)
                if (onSeekBy != null) { add(PlayerBarItem.SEEK_BACK); add(PlayerBarItem.SEEK_FORWARD) }
                if (player.mediaItemCount > 1) { add(PlayerBarItem.PREVIOUS); add(PlayerBarItem.NEXT) }
                if (onSubtitleClick != null) add(PlayerBarItem.SUBTITLE)
                add(PlayerBarItem.SPEED)
                if (onRotate != null) add(PlayerBarItem.ROTATE)
                add(PlayerBarItem.LOCK)
            }
            val fixed = PlayerBarLogic.symbolWidth(scale, min) * (if (onBack != null) 2 else 1) + PlayerBarLogic.textWidth(4, scale, min)
            val room = maxWidth.value - fixed
            val shown = PlayerBarLogic.visible(width = room, offered = offered, fontScale = scale, min = min)
            val titleDp = if (title.isNullOrBlank()) 0f else PlayerBarLogic.titleWidth(width = room, shown = shown, fontScale = scale, min = min)
            val titleText: @Composable () -> Unit = {
                if (titleDp > 0f) Text(
                    title.orEmpty(), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(titleDp.dp).padding(horizontal = 8.dp),
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) PlayerIconButton("Zurück", onBack) { Text("<") }
                if (handSide != HandSide.RIGHT) playButton()
                if (handSide == HandSide.LEFT) menuButton(shown)
                // Die Knöpfe passen nach Schätzung; sollte die Schrift doch breiter sein, lässt sich die Zeile schieben.
                Row(
                    Modifier.weight(1f).horizontalScroll(barScroll).semantics { isTraversalGroup = true },
                    horizontalArrangement = if (handSide == HandSide.RIGHT) Arrangement.End else Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (handSide == HandSide.RIGHT) titleText()
                    PlayerBarItem.entries.filter { it in shown }.forEach { item ->
                        when (item) {
                            PlayerBarItem.AB_LOOP -> loopButton()
                            PlayerBarItem.SEEK_BACK -> seekButton(false, "-$stepS s")
                            PlayerBarItem.PREVIOUS -> previousButton()
                            PlayerBarItem.NEXT -> nextButton()
                            PlayerBarItem.SEEK_FORWARD -> seekButton(true, "+$stepS s")
                            PlayerBarItem.SUBTITLE -> PlayerIconButton("Untertitel", { onSubtitleClick?.invoke() }) { Text("Untertitel", maxLines = 1) }
                            PlayerBarItem.SPEED -> speedButton()
                            PlayerBarItem.ROTATE -> rotateButton()
                            PlayerBarItem.LOCK -> lockButton()
                        }
                    }
                    if (handSide != HandSide.RIGHT) titleText()
                }
                if (handSide != HandSide.LEFT) menuButton(shown)
                if (handSide == HandSide.RIGHT) playButton()
            }
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (handSide != HandSide.RIGHT) playButton()
        Row(
            Modifier.weight(1f).horizontalScroll(barScroll).semantics { isTraversalGroup = true },
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val menuBelow = handSide.oneHand && (title != null || onBack != null)
            if (menuBelow && handSide == HandSide.LEFT) menuButton(null)
            lockButton()
            loopButton()
            PlayerIconButton("Zufallswiedergabe", { toggleShuffle() }, state = if (shuffle) "ein" else "aus") {
                Text(if (shuffle) "\u21C4\u2713" else "\u21C4")
            }
            if (chapters.isNotEmpty()) PlayerIconButton("Vorheriges Kapitel", { previousChapter() }) { Text("\u23EA") }
            previousButton()
            nextButton()
            if (chapters.isNotEmpty()) PlayerIconButton(
                "Nächstes Kapitel", { nextChapter() }, ChapterLogic.nextStart(chapters, position) != null,
            ) { Text("\u23E9") }
            PlayerIconButton("Wiederholen", { cycleRepeat() }, state = repeatLabel(repeat)) {
                Text(when (repeat) { Player.REPEAT_MODE_ALL -> "\uD83D\uDD01"; Player.REPEAT_MODE_ONE -> "\uD83D\uDD02"; else -> "\u21BB" })
            }
            if (player.mediaItemCount > 1) PlayerIconButton("Playlist anzeigen", { playlistOpen = true }) { Text("\u2630") }
            if (onAspectClick != null) PlayerIconButton("Seitenverhältnis ändern", onAspectClick) { Text("\u25AD") }
            // Tempo nur hier: Feinschritte und Stufenliste in einem Menü
            speedButton()
            if (menuBelow && handSide == HandSide.RIGHT) menuButton(null)
        }
        if (handSide == HandSide.RIGHT) playButton()
        }
        // Hochformat: Sprung, Drehen und Fenster in einer eigenen Zeile.
        if (!flat && (onSeekBy != null || onRotate != null || onPopup != null || onPip != null)) {
            val extraScroll = rememberScrollState()
            LaunchedEffect(handSide, extraScroll.maxValue > 0) {
                if (PlayerHomeLogic.scrollToEnd(handSide)) extraScroll.scrollTo(extraScroll.maxValue) else extraScroll.scrollTo(0)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(extraScroll).semantics { isTraversalGroup = true },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onSeekBy != null) {
                    seekButton(false, "-$stepS s zurück")
                    seekButton(true, "+$stepS s vor")
                }
                if (onRotate != null) rotateButton()
                if (onPopup != null) PlayerIconButton("Pop-up", onPopup) { Text("Pop-up", maxLines = 1) }
                if (onPip != null) PlayerIconButton("Bild-in-Bild", onPip) { Text("Bild-in-Bild", maxLines = 1) }
            }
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
                                    PlayerPlayPause.wake(player)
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
