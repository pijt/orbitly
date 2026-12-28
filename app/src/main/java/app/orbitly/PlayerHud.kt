package app.orbitly

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import kotlin.math.abs
import kotlin.math.roundToInt

/** Art der Einblendung (HUD) im Player. */
enum class HudKind { BRIGHTNESS, VOLUME, SEEK, SPEED, INFO }

/** Inhalt einer Einblendung; [fraction] 0..1 für einen Balken, sonst null. */
data class PlayerHudState(val kind: HudKind, val text: String, val fraction: Float? = null)

/** Reine Logik für HUD-Texte, Tempo-Stufen und Schlaf-Timer (ohne Android, testbar). */
object PlayerHudLogic {
    /** Einzige Tempo-Stufenliste (0,25–8x); PlayerGestureMath.SPEEDS verweist darauf. */
    val SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f, 4f, 6f, 8f)
    const val MIN_SPEED = 0.25f
    const val MAX_SPEED = 8f
    val SLEEP_MINUTES = listOf(10, 15, 30, 45, 60, 90, 120)

    fun percent(fraction: Float): Int = (fraction.coerceIn(0f, 1f) * 100f).roundToInt()

    fun brightness(fraction: Float) =
        PlayerHudState(HudKind.BRIGHTNESS, "Helligkeit ${percent(fraction)} %", fraction.coerceIn(0f, 1f))

    /** [level] 0..[max]; [boostPercent] > 100 zeigt eine Verstärkung über 100 %. */
    fun volume(level: Int, max: Int, boostPercent: Int = 100): PlayerHudState {
        val f = if (max > 0) (level.toFloat() / max).coerceIn(0f, 1f) else 0f
        val shown = if (boostPercent > 100) boostPercent else percent(f)
        return PlayerHudState(HudKind.VOLUME, "Lautstärke $shown %", f)
    }

    /** "+00:10 (01:23)": Sprungweite mit Vorzeichen und Zielposition. */
    fun seek(deltaMs: Long, targetMs: Long): PlayerHudState {
        val sign = if (deltaMs < 0) "-" else "+"
        return PlayerHudState(HudKind.SEEK, "$sign${formatPlayerTime(abs(deltaMs))} (${formatPlayerTime(targetMs)})")
    }

    fun speed(speed: Float) = PlayerHudState(HudKind.SPEED, "Tempo ${formatSpeed(speed)}")

    fun formatSpeed(speed: Float): String {
        val r = (speed * 100).roundToInt()
        val s = if (r % 100 == 0) (r / 100).toString()
        else if (r % 10 == 0) "%d.%d".format(r / 100, (r % 100) / 10)
        else "%d.%02d".format(r / 100, r % 100)
        return s + "x"
    }

    /** Nächst höhere/niedrigere Tempo-Stufe; bleibt an den Enden stehen. */
    fun stepSpeed(current: Float, up: Boolean): Float =
        if (up) SPEEDS.firstOrNull { it > current + 0.001f } ?: SPEEDS.last()
        else SPEEDS.lastOrNull { it < current - 0.001f } ?: SPEEDS.first()

    /** Feiner Schritt ±0,05, auf 0,05 gerundet und auf 0,25..8 begrenzt. */
    fun fineStep(current: Float, up: Boolean): Float {
        val steps = (current / 0.05f).roundToInt() + if (up) 1 else -1
        return (steps * 5 / 100f).coerceIn(MIN_SPEED, MAX_SPEED)
    }

    /** Anzeigename in der Playlist: Titel, sonst Dateiname, sonst "Titel N". */
    fun playlistLabel(title: CharSequence?, lastSegment: String?, index: Int): String =
        title?.toString()?.takeIf { it.isNotBlank() }
            ?: lastSegment?.takeIf { it.isNotBlank() }
            ?: "Titel ${index + 1}"

    /** "-01:23"; ohne bekannte Dauer "--:--". */
    fun remaining(positionMs: Long, durationMs: Long): String =
        if (durationMs <= 0) "--:--" else "-" + formatPlayerTime((durationMs - positionMs).coerceAtLeast(0))

    /** Dauer in der Playlist; leer, wenn unbekannt (null, <= 0 oder Media3-TIME_UNSET). */
    fun playlistDurationLabel(durationMs: Long?): String =
        if (durationMs == null || durationMs <= 0 || durationMs == Long.MIN_VALUE + 1) "" else formatPlayerTime(durationMs)

    /** Entfernen ist nur erlaubt, solange danach noch ein Titel übrig bleibt. */
    fun canRemoveFromPlaylist(count: Int): Boolean = count > 1

    /** Blase beim Ziehen der Zeitleiste: Zielzeit mit Abstand zur Startposition. */
    fun seekBubble(startMs: Long, targetMs: Long): String =
        seek(targetMs - startMs, targetMs.coerceAtLeast(0)).text

    /** Zustandsbeschreibung der Zeitleiste für TalkBack. */
    fun seekStateDescription(positionMs: Long, durationMs: Long): String =
        if (durationMs <= 0) formatPlayerTime(positionMs)
        else "${formatPlayerTime(positionMs)} von ${formatPlayerTime(durationMs)}"

    /** Sprechbare Beschreibung der Sprung-Knöpfe für TalkBack, z. B. „10 Sekunden zurück springen“. */
    fun jumpDescription(seconds: Int, forward: Boolean): String =
        seconds.toString() + (if (seconds == 1) " Sekunde " else " Sekunden ") + (if (forward) "vor springen" else "zurück springen")

    /** Ehrliche Beschriftung der Dekoder-Wahl (was die Einstellung wirklich bewirkt). */
    fun decoderLabel(mode: DecoderMode): String = when (mode) {
        DecoderMode.HW -> "Hardware (Standard)"
        DecoderMode.HW_PLUS -> "Hardware, Software-Dekoder zuerst"
        DecoderMode.SW -> "Nur Software-Dekoder"
    }

    fun decoderHint(mode: DecoderMode): String = when (mode) {
        DecoderMode.HW -> "Nutzt den Hardware-Dekoder des Geräts."
        DecoderMode.HW_PLUS -> "Probiert Software-Dekoder vor dem Hardware-Dekoder. Zusätzliche Formate wie DTS oder AC3 sind damit nicht enthalten."
        DecoderMode.SW -> "Erzwingt Software-Dekoder, kann langsamer sein. DTS und AC3 fehlen weiterhin ohne Erweiterung."
    }

    /** Zeilen für den Info-Dialog (Bezeichnung, Wert); leere Werte entfallen. */
    fun infoLines(
        videoMime: String?, width: Int, height: Int, frameRate: Float, videoBitrate: Int,
        audioMime: String?, channels: Int, sampleRate: Int, audioBitrate: Int,
        durationMs: Long,
    ): List<Pair<String, String>> {
        fun codec(m: String?) = m?.substringAfter('/')?.uppercase()?.takeIf { it.isNotBlank() }
        fun kbit(b: Int) = if (b > 0) "${b / 1000} kbit/s" else null
        val out = ArrayList<Pair<String, String>>()
        if (durationMs > 0) out += "Dauer" to formatPlayerTime(durationMs)
        codec(videoMime)?.let { out += "Video-Codec" to it }
        if (width > 0 && height > 0) out += "Auflösung" to "$width × $height"
        if (frameRate > 0f) out += "Bildrate" to "%.2f fps".format(java.util.Locale.GERMANY, frameRate)
        kbit(videoBitrate)?.let { out += "Video-Bitrate" to it }
        codec(audioMime)?.let { out += "Audio-Codec" to it }
        if (channels > 0) out += "Kanäle" to channels.toString()
        if (sampleRate > 0) out += "Abtastrate" to "$sampleRate Hz"
        kbit(audioBitrate)?.let { out += "Audio-Bitrate" to it }
        return out
    }

    /** Nächster Wert in einer Liste (springt am Ende nach vorn); unbekannter Wert -> erster. */
    fun <T> cycle(list: List<T>, current: T): T = list[(list.indexOf(current) + 1) % list.size]

    fun sleepLabel(minutes: Int): String =
        if (minutes % 60 == 0) "${minutes / 60} h" else "$minutes min"

    /** Endzeit des Schlaf-Timers, [now] und Ergebnis in derselben Zeitbasis (ms). */
    fun sleepEnd(now: Long, minutes: Int): Long = now + minutes * 60_000L

    fun sleepExpired(endAt: Long?, now: Long): Boolean = endAt != null && now >= endAt

    fun sleepRemainingLabel(endAt: Long?, now: Long): String {
        if (endAt == null) return "Aus"
        val sec = ((endAt - now).coerceAtLeast(0) + 999) / 1000
        return "%d:%02d".format(sec / 60, sec % 60)
    }
}

/**
 * Gemeinsamer Zustand für Schlaf-Timer und A-B-Schleife (Kontrakt mit Paket H).
 * Läuft über [tick] auch bei ausgeblendeter Steuerleiste weiter. Zeitbasis: SystemClock.elapsedRealtime().
 */
class PlayerFeatureState {
    var sleepEnd by mutableStateOf<Long?>(null)
    var loop by mutableStateOf(AbLoop())

    /** Prüft Schlaf-Timer (pausiert bei Ablauf) und A-B-Schleife. Liefert true, wenn der Timer gerade ablief. */
    fun tick(player: Player, now: Long = SystemClock.elapsedRealtime()): Boolean {
        loop.seekTarget(player.currentPosition)?.let { player.seekTo(it) }
        if (PlayerHudLogic.sleepExpired(sleepEnd, now)) {
            player.pause()
            sleepEnd = null
            return true
        }
        return false
    }
}

/** Mittige Einblendung für Helligkeit, Lautstärke, Suchen und Tempo. */
@Composable
fun PlayerHudOverlay(state: PlayerHudState?, modifier: Modifier = Modifier) {
    if (state == null) return
    Column(
        modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .background(Color(0xAA000000), RoundedCornerShape(12.dp))
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(state.text, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 280.dp))
        state.fraction?.let {
            LinearProgressIndicator(progress = { it }, color = Color.White, trackColor = Color(0x66FFFFFF), modifier = Modifier.padding(top = 8.dp).width(140.dp))
        }
    }
}

/** Reine Logik: Tempo beim langen Drücken per Wischen links/rechts (0,2x bis 8x, stufenlos). */
object FastSpeedMath {
    const val MIN = 0.2f
    const val MAX = 8f
    /** Markierungen auf der Leiste. */
    val TICKS = listOf(0.5f, 1f, 2f, 4f)

    private val range = kotlin.math.ln(MAX / MIN)

    /** Tempo nach [dx] Pixeln Wischen ab [start]; die ganze Breite [width] überstreicht den gesamten Bereich. Rechts = schneller. */
    fun afterSwipe(start: Float, dx: Float, width: Float): Float {
        if (width <= 0f) return start.coerceIn(MIN, MAX)
        val v = start.coerceIn(MIN, MAX) * kotlin.math.exp(dx / width * range)
        return round(v)
    }

    /** Auf 0,05 genau (unter 1x) bzw. 0,1 genau, begrenzt auf [MIN]..[MAX]. */
    fun round(v: Float): Float {
        val step = if (v < 1f) 0.05f else 0.1f
        return ((v / step).roundToInt() * step).coerceIn(MIN, MAX)
    }

    /** Position 0..1 auf der Leiste (logarithmisch). */
    fun fraction(speed: Float): Float =
        (kotlin.math.ln(speed.coerceIn(MIN, MAX) / MIN) / range).coerceIn(0f, 1f)
}

/** Leiste oben beim langen Drücken: Bereich 0,2x..8x, Markierungen, aktueller Wert und "Tempo". */
@Composable
fun FastSpeedBar(speed: Float, modifier: Modifier = Modifier) {
    val accent = Color(0xFF3D8BFF)
    Column(
        modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .background(Color(0xCC1E1612), RoundedCornerShape(28.dp))
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("0,2x", color = Color.White)
            androidx.compose.foundation.Canvas(
                // Auf schmalen Displays oder bei großer Schrift gibt die Leiste nach, nicht die Beschriftung.
                Modifier.weight(1f, fill = false).padding(horizontal = 12.dp).width(220.dp).height(24.dp)
            ) {
                val cy = size.height / 2
                drawLine(Color(0x66FFFFFF), Offset(0f, cy), Offset(size.width, cy), strokeWidth = 3.dp.toPx())
                FastSpeedMath.TICKS.forEach { tk ->
                    drawCircle(Color.White, 2.5.dp.toPx(), Offset(size.width * FastSpeedMath.fraction(tk), cy))
                }
                drawCircle(accent, 7.dp.toPx(), Offset(size.width * FastSpeedMath.fraction(speed), cy))
            }
            Text("8x", color = accent)
        }
        Text("Tempo ${PlayerHudLogic.formatSpeed(speed)}", color = Color.White, modifier = Modifier.padding(top = 4.dp))
    }
}
