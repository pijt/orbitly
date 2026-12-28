package app.orbitly

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reine Logik: Wann blendet sich die Steuerleiste von selbst aus? */
object PlayerAutoHide {
    const val DEFAULT_MS = 4000

    /**
     * Wartezeit in ms; null = Leiste bleibt stehen (Pause, Ende, offenes Menü, Finger auf der Leiste, TalkBack).
     * [recommendedMs] ist die in Android eingestellte „Zeit zum Reagieren“.
     */
    fun delayMs(active: Boolean, busy: Boolean, touchExploration: Boolean, recommendedMs: Int): Long? =
        if (!active || busy || touchExploration) null else maxOf(DEFAULT_MS, recommendedMs).toLong()
}

/** Wiedergabe/Pause, das auch nach einem Fehler und am Ende der Datei etwas bewirkt. */
object PlayerPlayPause {
    /** true = der Knopf zeigt „Pause“ (spielt oder lädt gerade, um zu spielen). */
    fun showsPause(playWhenReady: Boolean, state: Int, suppressed: Boolean): Boolean =
        playWhenReady && !suppressed && state != Player.STATE_IDLE && state != Player.STATE_ENDED

    fun showsPause(player: Player): Boolean = showsPause(
        playWhenReady = player.playWhenReady,
        state = player.playbackState,
        suppressed = player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE,
    )

    /** Schaltet um; liefert true, wenn danach gespielt werden soll. */
    fun toggle(player: Player): Boolean {
        if (showsPause(player)) {
            player.pause()
            return false
        }
        when (player.playbackState) {
            Player.STATE_IDLE -> player.prepare()
            Player.STATE_ENDED -> player.seekToDefaultPosition()
            else -> Unit
        }
        player.play()
        return true
    }
}

/** Reine Logik: Was kann man bei einem Wiedergabefehler tun? Ergänzt [PlayerErrorLogic.message]. */
object PlayerErrorAdvice {
    fun advice(code: Int): String = when (code) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "Sobald die Verbindung steht, kannst du es erneut versuchen."
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
            "Vielleicht wurde sie verschoben, umbenannt oder gelöscht."
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
            "Öffne sie noch einmal aus der App, in der sie liegt."
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
            "Der Link ist vielleicht abgelaufen. Öffne ihn noch einmal."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ->
            "Lade oder kopiere sie noch einmal."
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ->
            "Trenne Kopfhörer oder Lautsprecher kurz und versuche es erneut."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ->
            "Eine andere App oder eine umgewandelte Fassung, zum Beispiel MP4, kann helfen."
        else ->
            if (PlayerErrorLogic.isDecoderError(code)) "Eine andere App oder eine umgewandelte Fassung, zum Beispiel MP4, kann helfen."
            else "Versuche es noch einmal."
    }

    /** Vollständiger Dialogtext: Datei, was passiert ist, was man tun kann. */
    fun dialogText(name: String?, code: Int, softwareOffered: Boolean): String = listOfNotNull(
        name?.takeIf { it.isNotBlank() },
        PlayerErrorLogic.message(code) + " " + advice(code),
        if (softwareOffered) "„Mit Software-Dekoder“ versucht es auf einem anderen Weg." else null,
    ).joinToString("\n\n")
}

/** Reine Logik: Hinweis, wenn Bild oder Ton fehlen, obwohl der Player keinen Fehler meldet. */
object PlayerTrackNotice {
    fun text(hasVideo: Boolean, videoOk: Boolean, hasAudio: Boolean, audioOk: Boolean): String? {
        val noPicture = hasVideo && !videoOk
        val noSound = hasAudio && !audioOk
        return when {
            noPicture && noSound -> "Dieses Gerät kann weder Bild noch Ton dieser Datei abspielen."
            noPicture && hasAudio -> "Dieses Gerät kann das Bild dieser Datei nicht anzeigen. Du hörst nur den Ton."
            noPicture -> "Dieses Gerät kann das Bild dieser Datei nicht anzeigen."
            noSound -> "Dieses Gerät kann den Ton dieser Datei nicht abspielen."
            else -> null
        }
    }
}

/** Lesbarer Name einer Mediendatei statt der internen Kennung einer content://-Adresse. */
object PlayerNames {
    /** Fragt den Anbieter der Datei; nicht auf dem Hauptthread für ganze Listen aufrufen. */
    fun load(context: Context, uri: Uri): String {
        val name = if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
        } else null
        return PlayerHomeLogic.displayTitle(name, uri.toString())
    }
}

/** Name zu [uri]; leer, solange er noch geladen wird. */
@Composable
fun rememberPlayerName(uri: Uri?): String {
    val context = LocalContext.current
    val name by produceState(initialValue = "", uri) {
        value = ""
        if (uri != null) value = withContext(Dispatchers.IO) { PlayerNames.load(context, uri) }
    }
    return name
}
