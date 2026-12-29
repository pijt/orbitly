@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.orbitly

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import java.io.File

/** Eine wählbare Ton- oder Untertitelspur. */
data class TrackOption(
    val label: String,
    val type: Int,            // C.TRACK_TYPE_AUDIO oder C.TRACK_TYPE_TEXT
    val groupIndex: Int,      // Index in player.currentTracks.groups
    val trackIndex: Int,
    val selected: Boolean,
    val language: String? = null,
    val codec: String? = null,
    /** false = Format vom Gerät nicht dekodierbar; im Menü ausgegraut, nicht wählbar. */
    val supported: Boolean = true,
)

/** Gemerkte Spur (Sprache, Codec, Nummer unter gleichartigen Spuren). */
data class SavedTrack(val language: String?, val codec: String?, val ordinal: Int)

/** Gemerkte Wahl pro Datei. */
data class SavedTracks(val audio: SavedTrack?, val subtitle: SavedTrack?, val subtitlesOff: Boolean)

/** Reine Logik (ohne Android) für das Merken der Spurwahl. */
object TrackPrefsLogic {
    const val NOT_SUPPORTED_HINT = "auf diesem Gerät nicht abspielbar"
    const val MAX_ENTRIES = 300

    fun describe(options: List<TrackOption>, chosen: TrackOption): SavedTrack {
        val same = options.filter { it.language == chosen.language && it.codec == chosen.codec }
        return SavedTrack(chosen.language, chosen.codec, same.indexOfFirst {
            it.groupIndex == chosen.groupIndex && it.trackIndex == chosen.trackIndex
        }.coerceAtLeast(0))
    }

    /** Passende unterstützte Spur: gleiche Sprache+Codec (n-te), sonst gleiche Sprache (erste); sonst null. */
    fun pick(options: List<TrackOption>, saved: SavedTrack): TrackOption? {
        val ok = options.filter { it.supported }
        val exact = ok.filter { it.language == saved.language && it.codec == saved.codec }
        if (exact.isNotEmpty()) return exact[saved.ordinal.coerceIn(0, exact.size - 1)]
        if (saved.language == null) return null
        return ok.firstOrNull { it.language == saved.language }
    }

    fun encode(t: SavedTrack): String = "${t.language ?: ""}|${t.codec ?: ""}|${t.ordinal}"

    fun decode(s: String?): SavedTrack? {
        val p = s?.split('|') ?: return null
        if (p.size != 3) return null
        val n = p[2].toIntOrNull() ?: return null
        return SavedTrack(p[0].ifEmpty { null }, p[1].ifEmpty { null }, n)
    }

    /** Reihenfolge der Schlüssel (älteste zuerst); gibt neue Liste und die zu löschenden Schlüssel zurück. */
    fun touch(order: List<String>, key: String, max: Int = MAX_ENTRIES): Pair<List<String>, List<String>> {
        val l = order.filter { it != key } + key
        val drop = if (l.size > max) l.take(l.size - max) else emptyList()
        return l.drop(drop.size) to drop
    }
}

/** Zuletzt geladene externe Untertitel samt Versatz (für das Menü). */
data class ExternalSubtitle(val uri: Uri, val extension: String, val offsetMs: Long, val charset: String? = null)

/** Gefundene Untertitel-Quelle (Datei oder content://) neben einem Video. */
data class SubtitleSource(val uri: Uri, val name: String, val language: String?) {
    val extension: String get() = name.substringAfterLast('.', "srt")
}

/** Spurwahl und externe Untertitel (MX-Player-Stil). Alle Funktionen arbeiten auf dem ExoPlayer. */
object PlayerTracks {

    /** Zuletzt per loadExternalSubtitle geladene Datei (null = keine). */
    @Volatile var lastExternal: ExternalSubtitle? = null
        private set

    /** Aufbereitete Datei zu [lastExternal]; daran ist erkennbar, zu welchem Eintrag sie gehört. */
    @Volatile private var lastExternalFile: Uri? = null

    /** Externe Untertitel des laufenden Eintrags; null, wenn [lastExternal] zu einem anderen Video gehört. */
    fun externalFor(player: ExoPlayer): ExternalSubtitle? = lastExternal?.takeIf {
        player.currentMediaItem?.localConfiguration?.subtitleConfigurations?.any { c -> c.uri == lastExternalFile } == true
    }

    /** Textfarbe und Hintergrund auf die Untertitelanzeige anwenden. */
    fun applyStyle(view: PlayerView, textColor: Int, backgroundColor: Int) {
        val sv = view.subtitleView ?: return
        sv.setApplyEmbeddedStyles(false)
        sv.setApplyEmbeddedFontSizes(false)
        val edge = if ((backgroundColor ushr 24) == 0) CaptionStyleCompat.EDGE_TYPE_OUTLINE
        else CaptionStyleCompat.EDGE_TYPE_NONE
        sv.setStyle(
            CaptionStyleCompat(
                textColor, backgroundColor, android.graphics.Color.TRANSPARENT,
                edge, android.graphics.Color.BLACK, null,
            )
        )
    }

    fun audioTracks(player: ExoPlayer): List<TrackOption> = list(player, C.TRACK_TYPE_AUDIO)

    fun subtitleTracks(player: ExoPlayer): List<TrackOption> = list(player, C.TRACK_TYPE_TEXT)

    private fun list(player: ExoPlayer, type: Int): List<TrackOption> {
        val out = ArrayList<TrackOption>()
        player.currentTracks.groups.forEachIndexed { gi, g ->
            if (g.type != type) return@forEachIndexed
            for (ti in 0 until g.length) {
                val ok = g.isTrackSupported(ti)
                val f = g.getTrackFormat(ti)
                val codec = SubtitleSupport.codecLabel(f.sampleMimeType ?: f.codecs)
                val name = SubtitleSupport.trackLabel(
                    f.label, f.language, codec,
                    if (type == C.TRACK_TYPE_AUDIO) f.channelCount else -1, out.size + 1,
                )
                out.add(
                    TrackOption(
                        if (ok) name else "$name (${TrackPrefsLogic.NOT_SUPPORTED_HINT})",
                        type, gi, ti, ok && g.isTrackSelected(ti), f.language, codec, ok,
                    )
                )
            }
        }
        return out
    }

    /** Ton- oder Untertitelspur wählen. */
    fun select(player: ExoPlayer, option: TrackOption) {
        if (!option.supported) return
        val groups = player.currentTracks.groups
        val group = groups.getOrNull(option.groupIndex) ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(option.type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
            .build()
    }

    /** Untertitel ausschalten / wieder einschalten. */
    fun setSubtitlesEnabled(player: ExoPlayer, enabled: Boolean) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
            .build()
    }

    fun subtitlesEnabled(player: ExoPlayer): Boolean =
        !player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)

    /** Untertitelgröße als Anteil der Bildhöhe (Standard 0.0533). */
    fun setSubtitleSize(view: PlayerView, fraction: Float) {
        view.subtitleView?.setFractionalTextSize(fraction.coerceIn(SubtitleSupport.MIN_SIZE, SubtitleSupport.MAX_SIZE))
    }

    /**
     * Externe Untertitel laden. Datei wird gelesen, um offsetMs verschoben, als SRT in den Cache
     * geschrieben und ins aktuelle MediaItem eingefügt (Position bleibt erhalten).
     * Erneutes Aufrufen mit anderem Versatz ersetzt die Untertitel.
     * Gibt false zurück, wenn nichts lesbar/parsbar war.
     */
    fun loadExternalSubtitle(
        context: Context, player: ExoPlayer, subtitle: Uri, extension: String, offsetMs: Long = 0L,
        charsetName: String? = null,
    ): Boolean {
        val out = prepareSubtitle(context, subtitle, extension, offsetMs, charsetName) ?: return false
        return applySubtitle(player, out, subtitle, extension, offsetMs, charsetName)
    }

    /**
     * Wie [loadExternalSubtitle], aber Lesen/Parsen/Schreiben läuft im Hintergrund; [onDone] kommt auf dem
     * Hauptthread (true = geladen). Aufruf vom Hauptthread.
     */
    fun loadExternalSubtitleAsync(
        context: Context, player: ExoPlayer, subtitle: Uri, extension: String, offsetMs: Long = 0L,
        charsetName: String? = null, onDone: (Boolean) -> Unit = {},
    ) {
        val app = context.applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val out = runCatching { prepareSubtitle(app, subtitle, extension, offsetMs, charsetName) }.getOrNull()
            main.post {
                onDone(out != null && applySubtitle(player, out, subtitle, extension, offsetMs, charsetName))
            }
        }.start()
    }

    /** Blockierend (nicht auf dem Hauptthread): Datei lesen, verschieben, als SRT in den Cache schreiben. */
    private fun prepareSubtitle(
        context: Context, subtitle: Uri, extension: String, offsetMs: Long, charsetName: String?,
    ): File? {
        val raw = try {
            context.contentResolver.openInputStream(subtitle)?.use { SubtitleSupport.decode(it.readBytes(), charsetName) }
        } catch (e: Exception) { null } ?: return null
        val cues = SubtitleSupport.shift(SubtitleSupport.parse(raw, extension), offsetMs)
        if (cues.isEmpty()) return null
        return try {
            val out = File(context.cacheDir, "sub_${subtitle.toString().hashCode()}_${offsetMs}_${charsetName ?: "auto"}.srt")
            out.writeText(SubtitleSupport.toSrt(cues))
            out
        } catch (e: Exception) { null }
    }

    /** Hauptthread: vorbereitete SRT-Datei ins aktuelle MediaItem einfügen (Position bleibt). */
    private fun applySubtitle(
        player: ExoPlayer, out: File, subtitle: Uri, extension: String, offsetMs: Long, charsetName: String?,
    ): Boolean {
        val index = player.currentMediaItemIndex
        val item = player.currentMediaItem ?: return false
        val pos = player.currentPosition
        val playing = player.playWhenReady
        val conf = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(out))
            .setMimeType(SubtitleSupport.mimeFor("srt"))
            .setLabel("Extern")
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
        val newItem = item.buildUpon().setSubtitleConfigurations(listOf(conf)).build()
        player.replaceMediaItem(index, newItem)
        player.seekTo(index, pos)
        player.playWhenReady = playing
        setSubtitlesEnabled(player, true)
        lastExternalFile = Uri.fromFile(out)
        lastExternal = ExternalSubtitle(subtitle, extension, offsetMs, charsetName)
        return true
    }

    /**
     * Kandidaten neben dem Video: file:// per Ordner, content:// per MediaStore
     * (DISPLAY_NAME + RELATIVE_PATH, dann Dateien im selben Ordner). Sichtbar sind nur Einträge,
     * die die App lesen darf; sonst bleibt die Liste leer.
     */
    fun findCandidates(context: Context, video: Uri): List<SubtitleSource> {
        if (video.scheme == "file") {
            val f = video.path?.let { File(it) } ?: return emptyList()
            val names = SubtitleSupport.matchFor(f.name, f.parentFile?.list()?.toList() ?: return emptyList())
            return names.map { SubtitleSource(Uri.fromFile(File(f.parentFile, it.name)), it.name, it.language) }
        }
        if (video.scheme != "content") return emptyList()
        return try {
            val cr = context.contentResolver
            var name: String? = null
            var rel: String? = null
            var vol: String? = null
            cr.query(
                video,
                arrayOf(
                    android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                    android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                    android.provider.MediaStore.MediaColumns.VOLUME_NAME,
                ), null, null, null,
            )?.use { c ->
                if (c.moveToFirst()) { name = c.getString(0); rel = c.getString(1); vol = c.getString(2) }
            }
            val n = name ?: return emptyList()
            val r = rel ?: return emptyList()
            val files = android.provider.MediaStore.Files.getContentUri(vol ?: "external")
            val found = ArrayList<Pair<Long, String>>()
            cr.query(
                files,
                arrayOf(android.provider.MediaStore.MediaColumns._ID, android.provider.MediaStore.MediaColumns.DISPLAY_NAME),
                "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(r), null,
            )?.use { c ->
                while (c.moveToNext()) found.add(c.getLong(0) to (c.getString(1) ?: ""))
            }
            val byName = found.associate { it.second to it.first }
            SubtitleSupport.matchFor(n, found.map { it.second }).mapNotNull { m ->
                val id = byName[m.name] ?: return@mapNotNull null
                SubtitleSource(android.content.ContentUris.withAppendedId(files, id), m.name, m.language)
            }
        } catch (_: Exception) { emptyList() }
    }

    /** Wie [autoLoadSidecar], aber Suche und Lesen im Hintergrund (Hauptthread-Aufruf, [onDone] auf dem Hauptthread). */
    fun autoLoadSidecarAsync(context: Context, player: ExoPlayer, video: Uri, onDone: (Boolean) -> Unit = {}) {
        val app = context.applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            // Ein Fehler im Hintergrundthread würde sonst die ganze App beenden.
            val sub = runCatching { findCandidates(app, video).firstOrNull() }.getOrNull()
            main.post {
                if (sub == null) onDone(false)
                else loadExternalSubtitleAsync(app, player, sub.uri, sub.extension, 0L, null, onDone)
            }
        }.start()
    }

    /** Passende Untertitel neben dem Video suchen (file:// und content://) und den ersten laden. */
    fun autoLoadSidecar(context: Context, player: ExoPlayer, video: Uri): Boolean {
        val sub = findCandidates(context, video).firstOrNull() ?: return false
        return loadExternalSubtitle(context, player, sub.uri, sub.extension)
    }

    // ---- Spurwahl pro Datei merken (eigene Prefs "track_prefs") ----

    private const val TP = "track_prefs"

    /**
     * Speicher und Schlüssel-Vorsatz der Spurwahl. Im Privat-Modus liegt sie bei den privaten Positionen, damit
     * „Privaten Verlauf löschen“ ([PrivateMode.clearHistory]) sie mit entfernt.
     */
    private class ChoiceStore(val prefs: android.content.SharedPreferences, val prefix: String)

    private fun choiceStore(context: Context): ChoiceStore =
        if (PrivateMode.active) ChoiceStore(context.getSharedPreferences("player_store", Context.MODE_PRIVATE), PrivateMode.PRIVATE_POS + "tracks:")
        else ChoiceStore(context.getSharedPreferences(TP, Context.MODE_PRIVATE), "")

    /** Aktuelle Wahl für [key] (z. B. dieselbe Datei-Kennung wie für die Fortsetz-Position) speichern. */
    fun saveChoice(context: Context, player: ExoPlayer, key: String) {
        val audio = audioTracks(player).let { l -> l.firstOrNull { it.selected }?.let { TrackPrefsLogic.describe(l, it) } }
        val sub = subtitleTracks(player).let { l -> l.firstOrNull { it.selected }?.let { TrackPrefsLogic.describe(l, it) } }
        val off = !subtitlesEnabled(player)
        storeChoice(context, key, SavedTracks(audio, sub, off))
    }

    internal fun storeChoice(context: Context, key: String, choice: SavedTracks) {
        val st = choiceStore(context)
        val p = st.prefs
        val x = st.prefix
        val order = (p.getString("${x}order", "") ?: "").split('\n').filter { it.isNotEmpty() }
        val (newOrder, drop) = TrackPrefsLogic.touch(order, key)
        val e = p.edit()
        for (d in drop) e.remove("${x}a:$d").remove("${x}s:$d").remove("${x}off:$d")
        if (choice.audio != null) e.putString("${x}a:$key", TrackPrefsLogic.encode(choice.audio)) else e.remove("${x}a:$key")
        if (choice.subtitle != null) e.putString("${x}s:$key", TrackPrefsLogic.encode(choice.subtitle)) else e.remove("${x}s:$key")
        e.putBoolean("${x}off:$key", choice.subtitlesOff).putString("${x}order", newOrder.joinToString("\n")).apply()
    }

    fun loadChoice(context: Context, key: String): SavedTracks? {
        val st = choiceStore(context)
        val p = st.prefs
        val x = st.prefix
        if (!p.contains("${x}off:$key")) return null
        return SavedTracks(
            TrackPrefsLogic.decode(p.getString("${x}a:$key", null)),
            TrackPrefsLogic.decode(p.getString("${x}s:$key", null)),
            p.getBoolean("${x}off:$key", false),
        )
    }

    /** Gemerkte Wahl anwenden (nach onTracksChanged mit vorhandenen Spuren). Gibt true zurück, wenn etwas gesetzt wurde. */
    fun restoreChoice(context: Context, player: ExoPlayer, key: String): Boolean {
        val saved = loadChoice(context, key) ?: return false
        var done = false
        saved.audio?.let { s -> TrackPrefsLogic.pick(audioTracks(player), s)?.let { select(player, it); done = true } }
        if (saved.subtitlesOff) { setSubtitlesEnabled(player, false); done = true }
        else saved.subtitle?.let { s -> TrackPrefsLogic.pick(subtitleTracks(player), s)?.let { select(player, it); done = true } }
        return done
    }
}

/** Kapitelmarke (Start in ms, Titel). */
data class PlayerChapter(val startMs: Long, val title: String)

/** Reine Logik für Kapitelmarken (ohne Android, testbar). */
object ChapterLogic {
    /** Zeit, nach der "vorheriges Kapitel" zum Anfang des laufenden Kapitels springt statt zum davor. */
    const val RESTART_MS = 3_000L

    /** Sortiert nach Start, entfernt negative Starts und doppelte Startzeiten (erste gewinnt). */
    fun normalize(list: List<PlayerChapter>): List<PlayerChapter> =
        list.filter { it.startMs >= 0 }.sortedBy { it.startMs }.distinctBy { it.startMs }

    /** Index des laufenden Kapitels; -1, wenn die Position vor dem ersten Kapitel liegt oder keine Kapitel da sind. */
    fun currentIndex(chapters: List<PlayerChapter>, positionMs: Long): Int =
        chapters.indexOfLast { it.startMs <= positionMs }

    /** Start des nächsten Kapitels; null, wenn keines folgt. */
    fun nextStart(chapters: List<PlayerChapter>, positionMs: Long): Long? =
        chapters.firstOrNull { it.startMs > positionMs }?.startMs

    /** Start des vorherigen Kapitels; kurz nach einem Kapitelanfang (< [RESTART_MS]) das davor, sonst der Anfang des laufenden. */
    fun previousStart(chapters: List<PlayerChapter>, positionMs: Long): Long? {
        val i = currentIndex(chapters, positionMs)
        if (i < 0) return null
        return if (positionMs - chapters[i].startMs >= RESTART_MS || i == 0) chapters[i].startMs else chapters[i - 1].startMs
    }

    /** Relative Lage (0..1) der Kapitelstriche auf der Zeitleiste; Start 0 und Starts außerhalb der Dauer entfallen. */
    fun tickFractions(chapters: List<PlayerChapter>, durationMs: Long): List<Float> =
        if (durationMs <= 0) emptyList()
        else chapters.filter { it.startMs in 1 until durationMs }.map { it.startMs.toFloat() / durationMs }

    /** Anzeige: "2. Titel (01:23)"; leerer Titel wird zu "Kapitel N". */
    fun label(index: Int, c: PlayerChapter): String =
        "${index + 1}. ${c.title.ifBlank { "Kapitel ${index + 1}" }} (${formatPlayerTime(c.startMs)})"
}

/** Liest Kapitelmarken aus Medien-Metadaten. Media3 1.4.1 liefert nur ID3-CHAP-Frames; MKV-/MP4-Kapitel werden nicht geliefert. */
object ChapterSource {
    fun fromMetadata(md: androidx.media3.common.Metadata?): List<PlayerChapter> {
        if (md == null) return emptyList()
        val out = ArrayList<PlayerChapter>()
        for (i in 0 until md.length()) {
            val e = md.get(i)
            if (e is androidx.media3.extractor.metadata.id3.ChapterFrame) {
                var title = ""
                for (s in 0 until e.subFrameCount) {
                    val f = e.getSubFrame(s)
                    if (f is androidx.media3.extractor.metadata.id3.TextInformationFrame && f.id == "TIT2") {
                        title = f.values.firstOrNull().orEmpty()
                        break
                    }
                }
                out += PlayerChapter(e.startTimeMs.toLong(), title)
            }
        }
        return out
    }

    fun fromTracks(tracks: Tracks): List<PlayerChapter> {
        val all = ArrayList<PlayerChapter>()
        for (g in tracks.groups) for (t in 0 until g.length) all += fromMetadata(g.getTrackFormat(t).metadata)
        return ChapterLogic.normalize(all)
    }
}
